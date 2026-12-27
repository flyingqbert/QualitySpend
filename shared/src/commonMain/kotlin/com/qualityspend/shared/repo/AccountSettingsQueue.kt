package com.qualityspend.shared.repo

import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Money
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The account settings sheet's three saved values the queue owns (design/balance-alerts/custom-amounts.md §3.4). */
internal data class AccountSettingValues(val creditAlertLeftCents: Long?, val lowBalanceCents: Long?, val manualLimitCents: Long?) {
    fun alert(kind: BalanceAlertKind): Long? = if (kind == BalanceAlertKind.NearLimit) creditAlertLeftCents else lowBalanceCents
    fun withAlert(kind: BalanceAlertKind, cents: Long?) =
        if (kind == BalanceAlertKind.NearLimit) copy(creditAlertLeftCents = cents) else copy(lowBalanceCents = cents)

    companion object {
        fun of(a: Account) = AccountSettingValues(a.creditAlertLeftCents, a.lowBalanceCents, a.manualCreditLimit?.cents)
    }
}

internal fun Account.withSettings(v: AccountSettingValues): Account = copy(
    creditAlertLeftCents = v.creditAlertLeftCents,
    lowBalanceCents = v.lowBalanceCents,
    manualCreditLimit = v.manualLimitCents?.let(::Money),
)

/** One save, with its intent at enqueue time (§3.4). */
internal sealed interface AccountSettingSave {
    /** Which value it changes: queued saves of the same field collapse to the newest. */
    val field: Any

    /** The switch turned on, with its pre-fill. */
    data class AlertOn(val kind: BalanceAlertKind, val cents: Long) : AccountSettingSave { override val field get() = kind }

    /** A typed amount: never turns the alert on. */
    data class AlertAmount(val kind: BalanceAlertKind, val cents: Long) : AccountSettingSave { override val field get() = kind }

    /** The switch turned off. */
    data class AlertOff(val kind: BalanceAlertKind) : AccountSettingSave { override val field get() = kind }

    /** A typed-in credit limit; null removes it. */
    data class Limit(val cents: Long?) : AccountSettingSave { override val field get() = Limit::class }

    /** This save's field in [v]. */
    fun read(v: AccountSettingValues): Long? = when (this) {
        is AlertOn -> v.alert(kind)
        is AlertAmount -> v.alert(kind)
        is AlertOff -> v.alert(kind)
        is Limit -> v.manualLimitCents
    }

    /** [v] with this save applied. An amount on an alert that's off changes nothing. */
    fun applyTo(v: AccountSettingValues): AccountSettingValues = when (this) {
        is AlertOn -> v.withAlert(kind, cents)
        is AlertAmount -> if (v.alert(kind) == null) v else v.withAlert(kind, cents)
        is AlertOff -> v.withAlert(kind, null)
        is Limit -> v.copy(manualLimitCents = cents)
    }

    /** The PATCH body: one field (or its clear). */
    fun update(): AccountUpdate = when (this) {
        is AlertOn -> alertUpdate(kind, cents)
        is AlertAmount -> alertUpdate(kind, cents)
        is AlertOff -> if (kind == BalanceAlertKind.NearLimit) AccountUpdate(clearCreditAlert = true) else AccountUpdate(clearLowBalance = true)
        is Limit -> AccountUpdate(creditLimitCents = cents, clearCreditLimit = cents == null)
    }

    private fun alertUpdate(kind: BalanceAlertKind, cents: Long) =
        if (kind == BalanceAlertKind.NearLimit) AccountUpdate(creditAlertLeftCents = cents) else AccountUpdate(lowBalanceCents = cents)
}

/**
 * One serialized save queue per account for the settings sheet's switch, alert amount and credit limit (§3.4). It lives
 * in the repository, so it outlives the sheet: a close-time save joins it.
 *
 * - One PATCH in flight per account; the rest wait in order.
 * - A save that changes nothing (over the confirmed values with everything queued applied) is dropped, so keyboard
 *   Done then blur with the same text sends once, and an amount after an off never turns the alert back on.
 * - Queued (not yet sent) saves of one field collapse to the newest, in the older one's place; a typed amount behind a
 *   queued switch-on becomes that switch-on's amount. A save that collapses to no change is dropped.
 * - An amount is also dropped at send time when the server-confirmed alert is off (its switch-on failed).
 * - The last **server-confirmed** values are kept; what's shown is always them plus the saves still queued, so a
 *   failure rolls back to that and never undoes a newer save.
 *
 * [send] makes the PATCH; [show] puts values on screen (only these three fields: other fields of the response may be
 * older than another save's); [current] says whether a [generation] (sign-out, joining a family) is still the cache's.
 */
internal class AccountSettingsQueue(
    private val send: suspend (accountId: String, AccountUpdate) -> ApiResult<Account>,
    private val show: (accountId: String, AccountSettingValues) -> Unit,
    private val current: (generation: Int) -> Boolean,
) {
    private class Pending(val save: AccountSettingSave, val waiters: MutableList<CompletableDeferred<ApiResult<Unit>>>)

    private class Entry(var confirmed: AccountSettingValues, val generation: Int) {
        val queue = ArrayList<Pending>()
        var inFlight: Pending? = null
        val turn = Mutex()
        /** [version] when this account last showed values. */
        var touched = 0L
        val idle get() = inFlight == null && queue.isEmpty()
        fun shown(): AccountSettingValues = (listOfNotNull(inFlight) + queue).fold(confirmed) { v, p -> p.save.applyTo(v) }
    }

    private val book = Mutex()
    private val entries = HashMap<String, Entry>()
    private var version = 0L

    /** Take before fetching; pass to [commit] with the fetched data. */
    suspend fun stamp(): Long = book.withLock { version }

    /**
     * Commits a refresh fetched after [since]: [block] gets the accounts whose on-screen values must stay (a save is
     * queued or in flight, or one showed values after the fetch started) and what they are.
     */
    suspend fun <T> commit(since: Long, block: (keep: Map<String, AccountSettingValues>) -> T): T = book.withLock {
        block(entries.filterValues { current(it.generation) && (!it.idle || it.touched > since) }.mapValues { it.value.shown() })
    }

    /**
     * Queues [save] for [accountId], whose values on screen are [onScreen] (they become the confirmed ones when nothing
     * is queued). Returns when it settled: Err only when this save was sent and failed (rolled back); a dropped or
     * replaced save returns Ok (the newer one reports).
     */
    suspend fun save(accountId: String, generation: Int, onScreen: AccountSettingValues, save: AccountSettingSave): ApiResult<Unit> {
        val mine = CompletableDeferred<ApiResult<Unit>>()
        val entry = book.withLock {
            val e = entries[accountId]?.takeIf { it.generation == generation && current(it.generation) }
                ?: Entry(onScreen, generation).also { entries[accountId] = it }
            if (e.idle) e.confirmed = onScreen
            val before = e.shown()
            if (save.applyTo(before) == before) return ApiResult.Ok(Unit)
            val i = e.queue.indexOfFirst { it.save.field == save.field }
            if (i < 0) {
                e.queue += Pending(save, mutableListOf(mine))
            } else {
                val old = e.queue[i]
                val merged = if (old.save is AccountSettingSave.AlertOn && save is AccountSettingSave.AlertAmount) old.save.copy(cents = save.cents) else save
                val prior = (listOfNotNull(e.inFlight) + e.queue.take(i)).fold(e.confirmed) { v, p -> p.save.applyTo(v) }
                // Replaced: the newer save reports for both.
                old.waiters.forEach { it.complete(ApiResult.Ok(Unit)) }
                if (merged.applyTo(prior) == prior) {
                    e.queue.removeAt(i)
                    mine.complete(ApiResult.Ok(Unit))
                } else {
                    e.queue[i] = Pending(merged, mutableListOf(mine))
                }
            }
            showing(accountId, e)
            e
        }
        // Each save takes one turn; a turn sends the head of the queue (whoever queued it), so by the end of this
        // caller's turn its own save has been sent. Looping covers a turn that found the queue empty.
        while (!mine.isCompleted) entry.turn.withLock { sendHead(accountId, entry) }
        return mine.await()
    }

    private suspend fun sendHead(accountId: String, e: Entry) {
        val (p, skip) = book.withLock {
            val head = e.queue.removeFirstOrNull() ?: return
            e.inFlight = head
            // An amount whose alert is off on the server by now (its switch-on failed): nothing to send.
            val off = head.save is AccountSettingSave.AlertAmount && e.confirmed.alert(head.save.kind) == null
            head to (off || !current(e.generation))
        }
        val r = if (skip) null else send(accountId, p.save.update())
        book.withLock {
            e.inFlight = null
            val result: ApiResult<Unit> = when (r) {
                null -> ApiResult.Ok(Unit)
                is ApiResult.Ok -> {
                    e.confirmed = AccountSettingValues.of(r.value)
                    ApiResult.Ok(Unit)
                }
                // A newer save of the same field is still queued and will change it: it reports for both (its value is
                // what's shown). One that changes nothing on the confirmed values (an amount after a failed on) doesn't.
                is ApiResult.Err -> if (p.save.read(e.shown()) != p.save.read(e.confirmed)) ApiResult.Ok(Unit) else r
            }
            // Confirmed values plus whatever is still queued: a rollback never undoes a newer save.
            showing(accountId, e)
            p.waiters.forEach { it.complete(result) }
        }
    }

    private fun showing(accountId: String, e: Entry) {
        e.touched = ++version
        if (current(e.generation)) show(accountId, e.shown())
    }
}
