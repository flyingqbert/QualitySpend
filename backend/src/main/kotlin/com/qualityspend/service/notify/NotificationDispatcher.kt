package com.qualityspend.service.notify

import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.uuid
import com.qualityspend.service.ItemStatus
import com.qualityspend.service.NotificationPeriods
import com.qualityspend.db.longOrNull
import com.qualityspend.service.NotificationService.Companion.EVENT_BUDGET_WARN
import com.qualityspend.service.NotificationService.Companion.EVENT_CREDIT_LIMIT
import com.qualityspend.service.balanceAlertEligible
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.service.NotificationService.Companion.EVENT_OVER_BUDGET
import com.qualityspend.service.UpcomingPlanner
import com.qualityspend.service.UpcomingService
import com.qualityspend.service.VISIBLE_TRANSACTIONS
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.NotificationText
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.shared.model.UpcomingStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinYearMonth
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration

/** Delivery's clocks (delivery.md §3.3, §3.4); tests shorten them. */
data class PushTimings(
    /** Each sender call. */
    val perCall: Duration = 5.seconds,
    /** One batch, inline or in the tick; past it the batch stays claimed and the tick reclaims it. */
    val batchBudget: Duration = 10.seconds,
    /** A tick makes no new claim after this long. */
    val claimWindow: Duration = 40.seconds,
    /** A claim older than this is a crashed sender's, and the tick reclaims it. */
    val staleClaim: Duration = 2.minutes,
    /** Wait after attempt 1, 2 failed transiently. */
    val backoff: List<Duration> = listOf(1.minutes, 5.minutes),
    /** At most this many devices at once. */
    val parallelSends: Int = 4,
) {
    companion object {
        const val MAX_ATTEMPTS = 3
    }
}

/**
 * Turns a claimed batch into notifications (delivery.md §3.3): re-checks each row against current data (events.md §4.3;
 * rows no longer true are `dropped`), builds the text with shared [NotificationCopy] and the data map with
 * [PushPayload], sends to each of the person's devices, and records the outcome. Every finishing write is fenced by the
 * claim token, so a sender whose claim was taken over changes nothing.
 */
class NotificationDispatcher(
    private val db: Db,
    private val clock: Clock,
    private val sender: PushSender,
    private val evaluator: NotificationEvaluator,
    private val upcoming: UpcomingService,
    private val timings: PushTimings = PushTimings(),
) {
    private val log = LoggerFactory.getLogger(NotificationDispatcher::class.java)

    private data class Row(val event: String, val refId: String, val period: String, val attempts: Int)

    /** What one batch becomes: the rows still true, the notification, and (E4) when its text was built. */
    private data class Built(
        val keep: List<Row>,
        val type: PushType,
        val channel: String,
        val text: NotificationText,
        val actionKind: PushActionKind? = null,
        val categoryId: String? = null,
        val categoryIds: List<String> = emptyList(),
        val categoryName: String? = null,
        val month: String? = null,
        val itemId: String? = null,
        val seriesId: String? = null,
        val transactionId: String? = null,
        val accountId: String? = null,
        val highPriority: Boolean = true,
        val ttl: Duration,
        val digestBuiltAt: Instant? = null,
    )

    /** Sends [claim]'s rows. Never throws for a send that failed (that's the rows' business). */
    suspend fun dispatch(claim: Claim) {
        val rows = db.tx {
            query(
                "SELECT event, ref_id, period, attempts FROM notification_log WHERE batch_id = ? AND claim_token = ? AND status = ?",
                claim.batchId, claim.token, LogStatus.PENDING,
            ) { Row(it.getString("event"), it.getString("ref_id"), it.getString("period"), it.getInt("attempts")) }
        }
        if (rows.isEmpty()) return
        val person = db.tx { loadPerson(claim.personId) }
        val built = person?.let { build(it, claim.family, rows) }
        val keep = built?.keep.orEmpty().toSet()
        val dropped = rows.filter { it !in keep }
        if (dropped.isNotEmpty()) {
            db.tx {
                dropped.forEach { r ->
                    update(
                        """UPDATE notification_log SET status = ?, claim_token = NULL
                           WHERE person_id = ? AND event = ? AND ref_id = ? AND period = ? AND claim_token = ? AND status = ?""",
                        LogStatus.DROPPED, claim.personId, r.event, r.refId, r.period, claim.token, LogStatus.PENDING,
                    )
                }
            }
        }
        if (built == null || built.keep.isEmpty()) return

        val devices = db.tx { pushDevices(claim.personId) }
        val sentAt = clock.instant()
        val outcomes = coroutineScope {
            val gate = Semaphore(timings.parallelSends)
            devices.map { d ->
                async {
                    gate.withPermit {
                        val message = PushMessage(payload(built, claim, d, sentAt), built.highPriority, built.ttl)
                        val outcome = withTimeoutOrNull(timings.perCall) { runCatching { sender.send(d, message) }.getOrNull() }
                        d to (outcome ?: SendOutcome.Transient("timeout"))
                    }
                }
            }.awaitAll()
        }
        finish(claim, built, outcomes, attempts = rows.maxOf { it.attempts })
    }

    private fun payload(b: Built, claim: Claim, device: PushDevice, sentAt: Instant) = PushPayload(
        type = b.type, nid = claim.batchId.toString(), to = device.id.toString(), channel = b.channel,
        title = b.text.title, body = b.text.body, publicTitle = b.text.publicTitle, publicBody = b.text.publicBody,
        lines = b.text.lines, action = b.text.action, actionKind = b.actionKind,
        categoryId = b.categoryId, categoryIds = b.categoryIds, categoryName = b.categoryName, month = b.month,
        itemId = b.itemId, seriesId = b.seriesId, transactionId = b.transactionId, accountId = b.accountId, sentAt = sentAt.toEpochMilli(),
    )

    private suspend fun finish(claim: Claim, built: Built, outcomes: List<Pair<PushDevice, SendOutcome>>, attempts: Int) {
        val accepted = outcomes.count { it.second == SendOutcome.Accepted }
        val dead = outcomes.filter { it.second == SendOutcome.TokenDead }.map { it.first }
        val bad = outcomes.map { it.second }.filterIsInstance<SendOutcome.BadPayload>().firstOrNull()
        val transient = outcomes.map { it.second }.filterIsInstance<SendOutcome.Transient>()
        val now = clock.instant()
        db.tx {
            dead.forEach { update("UPDATE devices SET push_token = NULL WHERE id = ? AND push_token = ?", it.id, it.token) }
        }
        if (dead.isNotEmpty()) log.info("Cleared {} dead push token(s) for batch {}", dead.size, claim.batchId)
        if (bad != null) log.error("FCM rejected our payload for batch {} ({}): {}", claim.batchId, built.type.wire, bad.detail)
        when {
            accepted > 0 || (bad == null && transient.isEmpty()) -> db.tx { markSent(claim, accepted, now, built.digestBuiltAt) }
            bad != null -> db.tx { fence(claim, "status = '${LogStatus.FAILED}', last_error = 'bad_payload'") }
            attempts >= PushTimings.MAX_ATTEMPTS -> {
                val code = transient.first().code
                if (db.tx { fence(claim, "status = '${LogStatus.FAILED}', last_error = ?", code) } > 0) {
                    log.error("Notification batch {} failed after {} attempts: {}", claim.batchId, attempts, code)
                }
            }
            else -> {
                val wait = timings.backoff.getOrElse(attempts - 1) { timings.backoff.last() }
                val retryAfter = transient.mapNotNull { it.retryAfter }.maxOrNull()
                val after = now.plusMillis(maxOf(wait, retryAfter ?: Duration.ZERO).inWholeMilliseconds)
                val code = transient.first().code
                db.tx { fence(claim, "send_after = ?, last_error = ?", after, code) }
                log.warn("Notification batch {} attempt {} failed ({}); retrying at {}", claim.batchId, attempts, code, after)
            }
        }
    }

    /** A finishing write: only while [claim] still holds the batch and it's still pending. */
    private fun Tx.fence(claim: Claim, set: String, vararg params: Any?): Int = update(
        "UPDATE notification_log SET $set, claim_token = NULL WHERE batch_id = ? AND claim_token = ? AND status = '${LogStatus.PENDING}'",
        *params, claim.batchId, claim.token,
    )

    /** `sent`, fenced; a digest also moves the person's "new since" to when its text was built, in the same statement. */
    private fun Tx.markSent(claim: Claim, delivered: Int, now: Instant, digestBuiltAt: Instant?) {
        update(
            """WITH s AS (
                   UPDATE notification_log SET status = '${LogStatus.SENT}', sent_at = ?, delivered_to = ?, claim_token = NULL
                   WHERE batch_id = ? AND claim_token = ? AND status = '${LogStatus.PENDING}' RETURNING person_id
               )
               UPDATE notification_settings SET last_digest_at = ?::timestamptz
               WHERE ?::timestamptz IS NOT NULL AND person_id IN (SELECT person_id FROM s)""",
            now, delivered, claim.batchId, claim.token, digestBuiltAt, digestBuiltAt,
        )
    }

    // ---------- re-check and build (events.md §4.3: text is always rebuilt from current data)

    private suspend fun build(p: Person, family: EventFamily, rows: List<Row>): Built? = when (family) {
        EventFamily.Budget -> budget(p, rows)
        EventFamily.Reauth -> reauth(p, rows.single())
        EventFamily.Upcoming -> upcoming(p, rows)
        EventFamily.Digest -> digest(p, rows.single())
        EventFamily.CreditLimit, EventFamily.LowBalance -> balance(p, rows.single())
    }

    private suspend fun budget(p: Person, rows: List<Row>): Built? {
        val now = clock.instant()
        val month = p.month(now)
        val lines = evaluator.lines(p.ownerId, month, p.zone)
        val silenced = db.tx { with(evaluator) { silenced(p.id, month) } }
        val valid = rows.mapNotNull { r ->
            val line = lines[runCatching { UUID.fromString(r.refId) }.getOrNull()] ?: return@mapNotNull null
            val ok = r.period == month.toString() && line.categoryId !in silenced && when (r.event) {
                EVENT_OVER_BUDGET -> p.overBudget && line.over
                EVENT_BUDGET_WARN -> p.warnPercent != null && !line.over && line.percent >= p.warnPercent
                else -> false
            }
            if (ok) r to line else null
        }.sortedBy { (_, line) -> lines.keys.indexOf(line.categoryId) }
        if (valid.isEmpty()) return null
        // Until the end of the person's month, at most a day: an alert about a closed month is noise.
        val monthEnd = ZonedDateTime.of(month.plusMonths(1).atDay(1), java.time.LocalTime.MIDNIGHT, p.zone).toInstant()
        val ttl = minOf(24.hours, java.time.Duration.between(now, monthEnd).toKotlinDuration()).coerceAtLeast(1.minutes)
        val kMonth = month.toKotlinYearMonth()
        if (valid.size == 1) {
            val (r, line) = valid.single()
            val over = r.event == EVENT_OVER_BUDGET
            return Built(
                keep = listOf(r),
                type = if (over) PushType.OverBudget else PushType.BudgetWarn,
                channel = CHANNEL_BUDGET,
                text = if (over) {
                    NotificationCopy.overBudget(line.name, line.spentCents, line.limitCents, kMonth)
                } else {
                    NotificationCopy.budgetWarn(line.name, line.percent, line.remainingCents, kMonth, p.today(now).toKotlinLocalDate())
                },
                actionKind = PushActionKind.Mute,
                categoryId = line.categoryId.toString(),
                categoryName = line.name,
                month = month.toString(),
                ttl = ttl,
            )
        }
        return Built(
            keep = valid.map { it.first },
            type = PushType.OverBudgetMany,
            channel = CHANNEL_BUDGET,
            text = NotificationCopy.budgetMany(valid.map { it.second.name }, anyWarn = valid.any { it.first.event == EVENT_BUDGET_WARN }),
            actionKind = PushActionKind.MuteAll,
            categoryIds = valid.map { it.second.categoryId.toString() },
            month = month.toString(),
            ttl = ttl,
        )
    }

    private suspend fun reauth(p: Person, r: Row): Built? = db.tx {
        data class Item(val owner: UUID, val status: ItemStatus, val since: Instant?, val institution: String?)
        val itemId = runCatching { UUID.fromString(r.refId) }.getOrNull() ?: return@tx null
        val item = one("SELECT user_id, status, reauth_since, institution_name FROM plaid_items WHERE id = ?", itemId) {
            Item(it.uuid("user_id"), ItemStatus.parse(it.getString("status")), it.instantOrNull("reauth_since"), it.getString("institution_name"))
        } ?: return@tx null
        val ok = p.isOwner && p.reauth && item.owner == p.id && item.status != ItemStatus.Connected &&
            item.since != null && NotificationPeriods.reauth(item.since) == r.period
        if (!ok) return@tx null
        val institution = item.institution?.takeIf { it.isNotBlank() } ?: "Your bank"
        // Two connections at the same bank: say which one ("card ending in 4417"), never "••4417".
        val twins = item.institution != null && (one(
            "SELECT count(*) FROM plaid_items WHERE user_id = ? AND institution_name = ?", item.owner, item.institution,
        ) { it.getInt(1) } ?: 0) > 1
        val which = if (!twins) null else one(
            "SELECT mask, type FROM accounts WHERE item_id = ? AND mask IS NOT NULL ORDER BY name, id LIMIT 1", itemId,
        ) { NotificationCopy.endingIn(it.getString("mask"), card = it.getString("type") == "credit") }
        val soon = item.status == ItemStatus.PendingDisconnect
        Built(
            keep = listOf(r),
            type = PushType.Reauth,
            channel = if (soon) "bank_soon" else "bank_stopped",
            text = NotificationCopy.reauth(institution, which, soon),
            actionKind = PushActionKind.Fix,
            itemId = itemId.toString(),
            ttl = 72.hours,
        )
    }

    /**
     * E5 / E6 re-check (balance-alerts plan §2.4): dropped when the account is gone, another family's, hidden, missing,
     * on a broken bank or not USD, its level is Off, the person turned the event off, or its episode ended or restarted
     * (`since` ≠ the row's period). The text is rebuilt from the current level; E5 says "at its limit" when it's at or
     * past 100% now. Balances are read only to decide that; none goes in the notification.
     */
    private suspend fun balance(p: Person, r: Row): Built? = db.tx {
        val accountId = runCatching { UUID.fromString(r.refId) }.getOrNull() ?: return@tx null
        val credit = r.event == EVENT_CREDIT_LIMIT
        if (!(if (credit) p.creditLimit else p.lowBalance)) return@tx null
        data class Acc(
            val owner: UUID, val name: String, val institution: String?, val inputs: BalanceAlertMath.Inputs,
            val mask: String?, val since: Instant?, val eligible: Boolean,
        )
        val a = one(
            """SELECT a.user_id, a.name, a.mask, a.type, a.subtype, a.balance_current, a.balance_available, a.credit_limit,
                      a.credit_limit_manual, a.credit_alert_percent, a.low_balance_cents, a.credit_alert_since, a.low_balance_since,
                      i.institution_name, ${balanceAlertEligible("a", "i")} AS alert_eligible
               FROM accounts a JOIN plaid_items i ON i.id = a.item_id WHERE a.id = ?""",
            accountId,
        ) {
            Acc(
                owner = it.uuid("user_id"),
                name = it.getString("name"),
                institution = it.getString("institution_name"),
                inputs = BalanceAlertMath.Inputs(
                    type = it.getString("type"), subtype = it.getString("subtype"),
                    currentCents = it.longOrNull("balance_current"), availableCents = it.longOrNull("balance_available"),
                    plaidLimitCents = it.longOrNull("credit_limit"), manualLimitCents = it.longOrNull("credit_limit_manual"),
                    creditAlertPercent = it.longOrNull("credit_alert_percent")?.toInt(), lowBalanceCents = it.longOrNull("low_balance_cents"),
                ),
                mask = it.getString("mask"),
                since = it.instantOrNull(if (credit) "credit_alert_since" else "low_balance_since"),
                eligible = it.getBoolean("alert_eligible"),
            )
        } ?: return@tx null
        val i = a.inputs
        val level = if (credit) i.creditAlertPercent?.toLong() else i.lowBalanceCents
        val ok = a.owner == p.ownerId && a.eligible && level != null && a.since != null && NotificationPeriods.episode(a.since) == r.period
        if (!ok) return@tx null
        val name = NotificationCopy.accountName(a.institution, i.type, i.subtype, a.mask, a.name)
        val text = if (credit) {
            val limit = i.effectiveLimitCents
            val used = BalanceAlertMath.creditUsedCents(i.currentCents, i.availableCents, i.plaidLimitCents, i.manualLimitCents)
            val atLimit = limit != null && limit > 0 && used != null && BalanceAlertMath.creditAtLimit(used, limit)
            NotificationCopy.nearLimit(name, i.creditAlertPercent!!, atLimit)
        } else {
            NotificationCopy.lowBalance(name, i.lowBalanceCents!!, p.isOwner)
        }
        Built(
            keep = listOf(r),
            type = if (credit) PushType.CreditLimit else PushType.LowBalance,
            channel = if (credit) CHANNEL_CREDIT_LIMIT else CHANNEL_LOW_BALANCE,
            text = text,
            accountId = accountId.toString(),
            ttl = 24.hours,
        )
    }

    private suspend fun upcoming(p: Person, rows: List<Row>): Built? {
        val now = clock.instant()
        val today = p.today(now)
        val (planned, muted) = db.tx {
            upcoming.planned(this, p.ownerId, today).toMap() to query(
                "SELECT merchant_key FROM notification_muted_series WHERE person_id = ? AND owner_id = ?", p.id, p.ownerId,
            ) { it.getString("merchant_key") }.toSet()
        }
        val valid: List<Pair<Row, UpcomingPlanner.Item>> = rows.mapNotNull { r ->
            val item = planned[r.refId] ?: return@mapNotNull null
            val earliest = item.earliest
            val ok = p.upcoming && r.refId !in muted && item.status == UpcomingStatus.Upcoming &&
                item.lastChargedOn.toString() == r.period && earliest != null && !today.isAfter(earliest)
            if (ok) r to item else null
        }.sortedWith(compareBy({ it.second.earliest }, { it.second.merchant.lowercase() }))
        if (valid.isEmpty()) return null
        val entries = valid.map { (_, i) ->
            NotificationCopy.UpcomingEntry(
                i.merchant, i.usualCents, i.amountVaries, i.dateKind, i.expectedOn?.toKotlinLocalDate(),
                i.earliest?.toKotlinLocalDate(), i.latest?.toKotlinLocalDate(),
            )
        }
        // Until the end of the soonest charge's first possible day, local time.
        val end = ZonedDateTime.of(valid.minOf { it.second.earliest!! }.plusDays(1), java.time.LocalTime.MIDNIGHT, p.zone).toInstant()
        val ttl = java.time.Duration.between(now, end).toKotlinDuration().coerceAtLeast(1.minutes)
        val one = valid.size == 1
        return Built(
            keep = valid.map { it.first },
            type = if (one) PushType.Upcoming else PushType.UpcomingMany,
            channel = "upcoming",
            text = NotificationCopy.upcoming(entries, today.toKotlinLocalDate()),
            seriesId = if (one) valid.single().second.id else null,
            ttl = ttl,
        )
    }

    private suspend fun digest(p: Person, r: Row): Built? = db.tx {
        if (!p.digest) return@tx null
        val builtAt = one("SELECT now() AS t") { it.instantOrNull("t") }!!
        val count = with(evaluator) { reviewCount(p.ownerId) }
        if (count == 0) return@tx null
        data class Newest(val id: UUID, val entry: NotificationCopy.ReviewEntry)
        val newest = query(
            """SELECT t.id, t.merchant, t.amount_cents FROM $VISIBLE_TRANSACTIONS t WHERE t.user_id = ? AND t.needs_review
               ORDER BY t.date DESC, t.bank_order ASC, t.id DESC LIMIT 2""",
            p.ownerId,
        ) { Newest(it.uuid("id"), NotificationCopy.ReviewEntry(it.getString("merchant"), it.getLong("amount_cents"))) }
        Built(
            keep = listOf(r),
            type = PushType.ReviewDigest,
            channel = "review",
            text = NotificationCopy.reviewDigest(count, newest.map { it.entry }),
            transactionId = newest.first().id.toString(),
            highPriority = false,
            ttl = 12.hours,
            digestBuiltAt = builtAt,
        )
    }

    companion object {
        private const val CHANNEL_BUDGET = "over_budget"
        private const val CHANNEL_CREDIT_LIMIT = "credit_limit"
        private const val CHANNEL_LOW_BALANCE = "low_balance"
    }
}
