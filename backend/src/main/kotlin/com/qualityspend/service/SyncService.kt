package com.qualityspend.service

import com.qualityspend.shared.model.CategorySource
import com.qualityspend.ApiException
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidTransaction
import com.qualityspend.plaid.plaidDollarsToCents
import com.qualityspend.shared.api.SyncResultDto
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Pulls new, changed and removed transactions from Plaid's /transactions/sync and stores them.
 * Runs when a webhook says there's something new, when someone taps "Sync now", and right after linking.
 */
class SyncService(
    private val db: Db,
    private val plaid: PlaidApi,
    private val cipher: TokenCipher,
    private val categorizer: Categorizer,
    /** Sets aside savings contributions after each sync (its own transactions, after this one commits). */
    private val savings: SavingsJob,
    private val recurring: RecurringTagger = RecurringTagger(),
    /** Bank logos: checked after every sync, once its lock is released (this is also the backfill for old items). */
    private val institutions: InstitutionService? = null,
    /** Push notifications: told when an item breaks (connected to needs re-auth) and what spending a sync touched, after commit. */
    private val notifications: NotificationHooks = NotificationHooks.None,
) {
    private val log = LoggerFactory.getLogger(SyncService::class.java)
    /** The clock savings dates use (injected in tests). */
    internal val clock get() = savings.clock
    private val locks = ConcurrentHashMap<UUID, Mutex>()

    /**
     * Syncs one Plaid item. Two syncs of the same item never apply at the same time:
     *  - within this process, a per-item [Mutex] queues them (the second waits, then fetches from the new cursor);
     *  - across processes (a webhook on one instance, "Sync now" on another), the apply transaction takes a
     *    per-item Postgres advisory lock ([lockItem]) and re-reads the cursor. If another sync committed since
     *    this one fetched, its pages are stale: it discards them and fetches again from the stored cursor.
     * So the second caller waits rather than skips, and nothing it fetched is applied twice.
     * Plaid calls happen outside any DB transaction; every page of one sync is applied in one transaction.
     */
    /** Whether the Plaid item still exists (a queued Cloud Task can outlive a removed bank). */
    suspend fun exists(itemId: UUID): Boolean = db.tx { one("SELECT 1 FROM plaid_items WHERE id = ?", itemId) { true } } ?: false

    suspend fun sync(itemId: UUID): SyncResultDto {
        val result = locks.computeIfAbsent(itemId) { Mutex() }.withLock {
            repeat(MAX_STALE_RETRIES) {
                syncOnce(itemId)?.let { return@withLock it }
                log.info("Item {} was synced elsewhere meanwhile; fetching again from the new cursor", itemId)
            }
            throw IllegalStateException("Sync of item $itemId kept racing another sync; gave up after $MAX_STALE_RETRIES tries")
        }
        // After the sync committed and its lock is released: the bank's logo, if missing or due (never throws).
        institutions?.let { inst ->
            val institutionId = runCatching {
                db.tx { one("SELECT institution_id FROM plaid_items WHERE id = ?", itemId) { it.getString("institution_id") } }
            }.getOrNull()
            inst.ensure(institutionId)
        }
        return result
    }

    /** One fetch-and-apply pass; null when another sync committed first and the fetched pages were dropped. */
    private suspend fun syncOnce(itemId: UUID): SyncResultDto? {
        data class Item(val userId: UUID, val token: String, val cursor: String?, val backfill: Boolean)
        val item = db.tx {
            one("SELECT user_id, access_token_enc, sync_cursor, dates_backfilled FROM plaid_items WHERE id = ?", itemId) {
                Item(it.uuid("user_id"), cipher.decrypt(it.getBytes("access_token_enc")), it.getString("sync_cursor"), !it.getBoolean("dates_backfilled"))
            }
        } ?: throw notFound("Connection")

        // Collect every page first; if Plaid's data changes mid-way, start over from the saved cursor.
        val added = mutableListOf<PlaidTransaction>()
        val modified = mutableListOf<PlaidTransaction>()
        val removed = mutableListOf<String>()
        var historyComplete = false
        // Linked before V25: read the whole history again once (from no cursor) to give stored rows their purchase date
        // and the bank's order. Rows already stored only get those; nothing the person did to them changes.
        var cursor = if (item.backfill) null else item.cursor
        var restarts = 0
        while (true) {
            val page = try {
                plaid.syncTransactions(item.token, cursor)
            } catch (e: PlaidException) {
                when (e.errorCode) {
                    "TRANSACTIONS_SYNC_MUTATION_DURING_PAGINATION" -> {
                        if (++restarts > 3) throw e
                        added.clear(); modified.clear(); removed.clear(); cursor = if (item.backfill) null else item.cursor
                        continue
                    }
                    "ITEM_LOGIN_REQUIRED" -> {
                        markStatus(itemId, ItemStatus.LoginRequired)
                        throw ApiException(HttpStatusCode.Conflict, "needs_reauth", "The bank needs you to sign in again")
                    }
                    else -> throw e
                }
            }
            added += page.added
            modified += page.modified
            removed += page.removed.map { it.transactionId }
            cursor = page.nextCursor
            if (!page.hasMore) {
                historyComplete = page.historyComplete
                break
            }
        }

        // Every sync refreshes balances (Plaid's cached ones; free with Transactions) and picks up
        // accounts that show up after linking (e.g. a second card on the same login).
        val accounts = plaid.getAccounts(item.token).accounts
        // When Plaid last pulled from the bank: what "updated" means to a person. Best effort; a sync never fails on it.
        val bankCheckedAt = runCatching { plaid.getItem(item.token).status?.transactions?.lastSuccessfulUpdate }
            .onFailure { log.warn("Item {}: /item/get failed: {}", itemId, it.message) }
            .getOrNull()?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
        // Balance alerts are decided right where balances are written, under the same lock (balance-alerts plan §2.2).
        val started = db.tx {
            lockItem(itemId)
            upsertAccounts(item.userId, itemId, accounts)
            val ids = query("SELECT id FROM accounts WHERE item_id = ? AND user_id = ?", itemId, item.userId) { it.uuid("id") }
            BalanceAlertEpisodes.recompute(this, ids, AlertMode.Sync, clock.instant())
        }
        // After that commit: the evaluator writes the log rows and sends (never throws back into the sync).
        if (started.isNotEmpty()) {
            runCatching { notifications.balanceAlertsStarted(started) }
                .onFailure { log.error("Balance alert notification hook failed for item {}", itemId, it) }
        }

        // Every page of this sync is applied in this one transaction, under the item's lock.
        var newCount = 0
        val touched = HashSet<SpendingKey>()
        var historyReady = true
        val applied = db.tx {
            lockItem(itemId)
            val stored = one("SELECT sync_cursor FROM plaid_items WHERE id = ?", itemId) { it.getString("sync_cursor") }
            if (stored != item.cursor) return@tx false // another sync got here first: these pages are stale
            // E1: the category-months this sync touches, before (rows it changes or removes, pending rows that post)...
            historyReady = one("SELECT history_ready FROM plaid_items WHERE id = ?", itemId) { it.getBoolean(1) } ?: true
            touched += spendingKeysByPlaid(item.userId, modified.map { it.transactionId } + removed + added.mapNotNull { it.pendingTransactionId })

            val accounts = accountIds(item.userId)
            // The bank lists a day's charges in the order Plaid sends them (checked against the real card, 2026-12-12):
            // number them in that order, each sync after the last; lists put the lowest number on top within a day.
            val base = one("SELECT nextval('transactions_bank_order') AS n") { it.getLong("n") }!!
            one("SELECT setval('transactions_bank_order', ?)", base + added.size) { }
            val order = added.withIndex().associate { (i, t) -> t.transactionId to base + i }
            val ctx = ApplyContext(item.userId, loadRules(item.userId), categorizer.starterIds(this, item.userId), accounts, order, item.backfill)
            // Order matters: a posted charge (in "added") inherits from its pending version before
            // the pending version is deleted (in "removed").
            newCount = added.count { applyAdded(ctx, it) }
            modified.forEach { applyModified(ctx, it) }
            if (removed.isNotEmpty()) {
                val removedIds = texts(removed.distinct())
                // A removed purchase that was paid from savings gives the goal its money back first.
                val gone = query("SELECT id FROM transactions WHERE plaid_txn_id = ANY(?) AND user_id = ?", removedIds, item.userId) { r -> r.uuid("id") }
                val today = userToday(item.userId, savings.clock)
                releasePaid(gone, today)
                // A removed deposit a goal counted as a paycheck stops counting (a re-sent one counts once).
                releasePaychecks(gone, today)
                update("DELETE FROM transactions WHERE plaid_txn_id = ANY(?) AND user_id = ?", removedIds, item.userId)
            }
            // ... and after (rows it stored or changed).
            touched += spendingKeysByPlaid(item.userId, added.map { it.transactionId } + modified.map { it.transactionId })
            update(
                """UPDATE plaid_items SET sync_cursor = ?, last_synced_at = now(),
                       history_ready = history_ready OR ?, dates_backfilled = true,
                       bank_checked_at = COALESCE(?::timestamptz, bank_checked_at)
                   WHERE id = ?""",
                cursor, added.isNotEmpty() || historyComplete, bankCheckedAt, itemId,
            )
            // A sync that worked means the login works: Connected, unless Plaid warned it will stop (only re-auth clears
            // that). Plaid's status settles it even when its webhook never comes (a bank with nothing to sync).
            markStatus(this, itemId, ItemStatus.Connected, keepPendingDisconnect = true)
            // New charges can complete a series (the third monthly Netflix), and hand labels teach it new
            // merchants: label what's recurring now. One query over the person's history; cheap.
            recurring.tag(this, item.userId)
            true
        }
        if (!applied) return null
        // After the sync has committed: a savings problem must never undo a sync (runForUser never throws).
        savings.runForUser(item.userId)
        // No actor: the bank's data changed, not a person's choice. Back-dated history (not ready yet) is baselined.
        if (touched.isNotEmpty()) {
            runCatching { notifications.spendingChanged(item.userId, touched, actor = null, historyReady = historyReady) }
                .onFailure { log.error("Spending notification hook failed for item {}", itemId, it) }
        }
        log.info("Synced item {}: +{} ~{} -{}", itemId, newCount, modified.size, removed.size)
        // Only rows that are new: a retried page, or the one-time re-read of the history, reports what really arrived.
        return SyncResultDto(newCount, modified.size, removed.size)
    }

    /** The item's sync lock ([lockItemSync]). */
    private fun Tx.lockItem(itemId: UUID) = lockItemSync(itemId)

    /**
     * The only writer of `plaid_items.status` (webhooks, sync, re-auth complete). Its own transaction; a move from
     * connected to needs re-auth tells [notifications] after commit. Returns the status before (null: no such item).
     */
    suspend fun markStatus(itemId: UUID, status: ItemStatus): ItemStatus? {
        val before = db.tx { markStatus(this, itemId, status) }
        if (before == ItemStatus.Connected && status != ItemStatus.Connected) {
            runCatching { notifications.reauthStarted(itemId) }.onFailure { log.error("Re-auth notification hook failed for item {}", itemId, it) }
        }
        return before
    }

    /**
     * [markStatus] inside [tx] (no hook: callers in a transaction only ever mark Connected). In the same UPDATE,
     * `reauth_since` (the re-auth episode's start, events.md §2.2) is set, to whole seconds, only when it's null and
     * cleared only on Connected. [keepPendingDisconnect]: leave a `pending_disconnect` item as it is (a sync working
     * doesn't fix a login that's about to expire). Returns the status before (null: no such item).
     */
    fun markStatus(tx: Tx, itemId: UUID, status: ItemStatus, keepPendingDisconnect: Boolean = false): ItemStatus? = tx.one(
        """UPDATE plaid_items p
           SET status = n.status,
               reauth_since = CASE WHEN n.status = '${ItemStatus.Connected.db}' THEN NULL
                                   ELSE COALESCE(p.reauth_since, date_trunc('second', now())) END
           FROM (SELECT id, status AS before,
                        CASE WHEN ? AND status = '${ItemStatus.PendingDisconnect.db}' THEN status ELSE ? END AS status
                 FROM plaid_items WHERE id = ? FOR UPDATE) n
           WHERE p.id = n.id
           RETURNING n.before""",
        keepPendingDisconnect, status.db, itemId,
    ) { ItemStatus.parse(it.getString("before")) }

    private data class AccountInfo(val id: UUID, val name: String, val mask: String?, val pendingReversed: Boolean = false) {
        /** Plaid's amount in our cents, a pending one flipped when this card reports pending charges reversed (V23). */
        fun cents(t: PlaidTransaction): Long = plaidDollarsToCents(t.amount).let { if (t.pending && pendingReversed) -it else it }
    }

    private class ApplyContext(
        val userId: UUID,
        val rules: List<Rule>,
        val starters: Map<String, UUID>,
        val accounts: Map<String, AccountInfo>,
        /** Each added charge's place in the bank's list (lower = nearer the top within a day). */
        val bankOrder: Map<String, Long> = emptyMap(),
        /** The one-time re-read of the history: stored rows only get their dates and order. */
        val backfill: Boolean = false,
    )

    private fun Tx.accountIds(userId: UUID): Map<String, AccountInfo> =
        query("SELECT id, plaid_account_id, name, mask, pending_reversed FROM accounts WHERE user_id = ?", userId) {
            it.getString("plaid_account_id") to AccountInfo(it.uuid("id"), it.getString("name"), it.getString("mask"), it.getBoolean("pending_reversed"))
        }.toMap()

    /** True when it stored a new row. */
    private fun Tx.applyAdded(ctx: ApplyContext, t: PlaidTransaction): Boolean {
        val account = ctx.accounts[t.accountId] ?: return false
        if (exists("SELECT 1 FROM transactions WHERE plaid_txn_id = ?", t.transactionId)) {
            if (ctx.backfill) {
                update(
                    "UPDATE transactions SET date = ?, posted_date = ?, bank_order = ? WHERE plaid_txn_id = ? AND user_id = ?",
                    t.shownDate(), t.postedDate(), ctx.bankOrder[t.transactionId] ?: 0L, t.transactionId, ctx.userId,
                )
            } else {
                applyModified(ctx, t) // already stored (a retried sync); treat as an update
            }
            return false
        }
        val amount = account.cents(t)
        val merchant = merchantOf(t)
        val pfc = t.personalFinanceCategory
        val excluded = StarterCategories.map(pfc?.primary, pfc?.detailed) == StarterCategories.Mapping.Excluded

        // A pending charge that just posted: carry over everything the person already did to it.
        data class Prior(val id: UUID, val categoryId: UUID?, val source: CategorySource, val ruleId: UUID?, val needsReview: Boolean, val note: String?, val amount: Long, val excluded: Boolean, val recurringTagged: Boolean)
        val prior = t.pendingTransactionId?.let { pendingId ->
            one(
                """SELECT id, category_id, category_source, rule_id, needs_review, note, amount_cents, excluded, recurring_tagged
                   FROM transactions WHERE plaid_txn_id = ? AND user_id = ?""",
                pendingId, ctx.userId,
            ) {
                Prior(
                    it.uuid("id"), it.uuidOrNull("category_id"), CategorySource.parse(it.getString("category_source")), it.uuidOrNull("rule_id"),
                    it.getBoolean("needs_review"), it.getString("note"), it.getLong("amount_cents"), it.getBoolean("excluded"),
                    it.getBoolean("recurring_tagged"),
                )
            }
        }

        val decision = if (prior != null && prior.source == CategorySource.Manual) null else ctx.decide(t, account)
        val categoryId = decision?.categoryId ?: prior?.categoryId
        val source = decision?.source ?: prior!!.source
        val ruleId = decision?.ruleId ?: prior?.ruleId
        val amountChanged = prior != null && prior.amount != amount
        // A rule that sets the category is trusted: no review needed (a changed amount still asks).
        val ruleFiled = decision?.source == CategorySource.Rule
        val needsReview = when {
            prior != null -> (prior.needsReview && !ruleFiled) || amountChanged
            else -> !excluded && !ruleFiled
        }

        val newId = one(
            """INSERT INTO transactions (user_id, account_id, plaid_txn_id, pending_txn_id, date, posted_date, bank_order, merchant,
                   amount_cents, pending, plaid_category_primary, plaid_category_detailed, category_id, category_source, rule_id,
                   excluded, needs_review, reviewed_at, note, recurring_tagged, pending_amount_cents)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN NULL ELSE now() END, ?, ?, ?)
               RETURNING id""",
            ctx.userId, account.id, t.transactionId, t.pendingTransactionId, t.shownDate(), t.postedDate(),
            ctx.bankOrder[t.transactionId] ?: 0L, merchant, amount,
            t.pending, pfc?.primary, pfc?.detailed, categoryId, source.wire, ruleId,
            prior?.excluded ?: excluded, needsReview, needsReview, prior?.note, prior?.recurringTagged ?: false,
            // Breadcrumb (V20): the pending amount this posted row replaced, as Plaid sent it (unflipped), to compare
            // how a bank reports the two.
            prior?.amount?.let { if (account.pendingReversed) -it else it },
        ) { it.uuid("id") }!!

        if (prior != null) {
            update("UPDATE transaction_labels SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            // Split lines only still add up if the amount didn't change between pending and posted.
            if (!amountChanged) update("UPDATE splits SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            // "Paid from savings" carries over too; a charge that posted for less takes only that from the goal.
            update("UPDATE savings_entries SET transaction_id = ? WHERE transaction_id = ?", newId, prior.id)
            if (amount < prior.amount) fitPaidToAmount(newId, amount, userToday(ctx.userId, savings.clock))
            update("DELETE FROM transactions WHERE id = ?", prior.id)
        }
        decision?.labelIds?.let { ids -> addTransactionLabels(ids.map { newId to it }) }
        return true
    }

    private fun Tx.applyModified(ctx: ApplyContext, t: PlaidTransaction) {
        val account = ctx.accounts[t.accountId] ?: return
        data class Existing(val id: UUID, val source: CategorySource)
        val existing = one(
            "SELECT id, category_source FROM transactions WHERE plaid_txn_id = ? AND user_id = ?",
            t.transactionId, ctx.userId,
        ) { Existing(it.uuid("id"), CategorySource.parse(it.getString("category_source"))) }
        if (existing == null) {
            applyAdded(ctx, t)
            return
        }
        val pfc = t.personalFinanceCategory
        val amount = account.cents(t)
        update(
            """UPDATE transactions SET account_id = ?, date = ?, posted_date = ?, merchant = ?, amount_cents = ?, pending = ?,
                   plaid_category_primary = ?, plaid_category_detailed = ?, updated_at = now() WHERE id = ?""",
            account.id, t.shownDate(), t.postedDate(), merchantOf(t), amount, t.pending, pfc?.primary, pfc?.detailed, existing.id,
        )
        // Paid from savings: the goal never gives more than the purchase now costs.
        fitPaidToAmount(existing.id, amount, userToday(ctx.userId, savings.clock))
        if (existing.source != CategorySource.Manual) {
            val d = ctx.decide(t, account)
            // One statement: re-decide the category and, when a rule filed it, take it out of Needs review.
            val ruleFiled = d.source == CategorySource.Rule
            update(
                """UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?,
                       reviewed_at = CASE WHEN ? AND needs_review THEN coalesce(reviewed_at, now()) ELSE reviewed_at END,
                       needs_review = CASE WHEN ? THEN false ELSE needs_review END
                   WHERE id = ?""",
                d.categoryId, d.source.wire, d.ruleId, ruleFiled, ruleFiled, existing.id,
            )
            addTransactionLabels(d.labelIds.map { existing.id to it })
        }
        // If the amount changed and the split no longer adds up, drop it and ask for a fresh look.
        val splitTotal = one("SELECT sum(amount_cents) AS s FROM splits WHERE transaction_id = ?", existing.id) {
            it.getLong("s").takeUnless { _ -> it.wasNull() }
        }
        if (splitTotal != null && splitTotal != amount) {
            update("DELETE FROM splits WHERE transaction_id = ?", existing.id)
            update("UPDATE transactions SET needs_review = true, reviewed_at = NULL WHERE id = ?", existing.id)
        }
    }

    private fun ApplyContext.decide(t: PlaidTransaction, account: AccountInfo): Categorizer.Decision {
        val pfc = t.personalFinanceCategory
        return categorizer.decide(
            rules,
            RuleFacts(merchantOf(t), account.cents(t), account.name, account.mask, pfc?.primary, pfc?.detailed),
            starters,
        )
    }

    companion object {
        /** How many times a sync re-fetches after losing the race to another sync of the same item. */
        private const val MAX_STALE_RETRIES = 5

        fun merchantOf(t: PlaidTransaction): String = t.merchantName?.takeIf { it.isNotBlank() } ?: t.name
    }
}

/**
 * Runs syncs in the background. Locally that's a coroutine ([InProcessSyncScheduler]); in Google Cloud it's a Cloud Task
 * ([com.qualityspend.cloud.CloudTasksSyncScheduler]). Suspends until the sync is handed off, never until it finishes.
 */
interface SyncScheduler {
    suspend fun schedule(itemId: UUID)

    /** Stops background work; called when the server stops. */
    fun close() {}
}

class InProcessSyncScheduler(private val sync: SyncService) : SyncScheduler {
    private val log = LoggerFactory.getLogger(InProcessSyncScheduler::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Cancels queued and running background syncs (on server stop). A cancelled sync's transaction rolls back. */
    override fun close() {
        scope.cancel("Server stopping")
    }

    override suspend fun schedule(itemId: UUID) {
        scope.launch {
            runCatching { sync.sync(itemId) }.onFailure { log.warn("Background sync of item {} failed: {}", itemId, it.message) }
        }
    }
}

/** The day the app shows and counts it on, as the bank's list does: the purchase, else the day Plaid gives. */
internal fun PlaidTransaction.shownDate(): LocalDate = LocalDate.parse(authorizedDate ?: date)

/** The day it posted; null while pending. */
internal fun PlaidTransaction.postedDate(): LocalDate? = if (pending) null else LocalDate.parse(date)
