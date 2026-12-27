package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import java.time.Instant
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Where data changes hand off to the push-notification evaluator (design/push-notifications, build N1b). Every call
 * comes after the change has committed and must never throw back into it. [None] when push is off; otherwise
 * [com.qualityspend.service.notify.NotificationPipeline] (build N1b) evaluates and sends.
 */
interface NotificationHooks {
    /** A person's first device got a push token (no device of theirs had one): the E1, E2 and E3 baselines. */
    suspend fun firstDeviceRegistered(personId: UUID) {}

    /** A Plaid item moved from connected to needs re-auth ([SyncService.markStatus]): the E2 evaluator. */
    suspend fun reauthStarted(itemId: UUID) {}

    /**
     * Spending changed for [ownerId]'s data (a sync, a person's single or bulk edit, Run all rules, apply-to-past): the
     * E1 evaluator, over the [touched] category-months only. [actor]: the signed-in person whose request made the change
     * (null for a sync). [historyReady] false: the change is an item's back-dated history arriving, so it's baselined.
     */
    suspend fun spendingChanged(ownerId: UUID, touched: Set<SpendingKey>, actor: UUID?, historyReady: Boolean = true) {}

    /** A person joined a family (their notification rows were reset in the join): the E1, E3 and E4 baselines. */
    suspend fun joinedFamily(personId: UUID) {}

    /** A PATCH turned events on or the warning on / lower: that event's baseline, so the change itself sends nothing. */
    suspend fun settingsEnabled(personId: UUID, events: Set<String>) {}

    /**
     * Balance alert episodes that started ([BalanceAlertEpisodes.recompute], after its transaction committed: a sync or
     * an account PATCH): the E5 / E6 evaluator writes one log row per recipient, `silent` for [AlertEpisode.silent].
     */
    suspend fun balanceAlertsStarted(started: List<AlertEpisode>) {}

    object None : NotificationHooks

    /** Calls each of [all] in turn; one failing doesn't stop the rest. */
    class All(private val all: List<NotificationHooks>) : NotificationHooks {
        private suspend fun each(block: suspend NotificationHooks.() -> Unit) = all.forEach { h ->
            runCatching { h.block() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                org.slf4j.LoggerFactory.getLogger(NotificationHooks::class.java).error("Notification hook failed", it)
            }
        }
        override suspend fun firstDeviceRegistered(personId: UUID) = each { firstDeviceRegistered(personId) }
        override suspend fun reauthStarted(itemId: UUID) = each { reauthStarted(itemId) }
        override suspend fun spendingChanged(ownerId: UUID, touched: Set<SpendingKey>, actor: UUID?, historyReady: Boolean) =
            each { spendingChanged(ownerId, touched, actor, historyReady) }
        override suspend fun joinedFamily(personId: UUID) = each { joinedFamily(personId) }
        override suspend fun settingsEnabled(personId: UUID, events: Set<String>) = each { settingsEnabled(personId, events) }
        override suspend fun balanceAlertsStarted(started: List<AlertEpisode>) = each { balanceAlertsStarted(started) }
    }
}

/** A category's spending in one month: what a change touched, for the E1 evaluator. */
data class SpendingKey(val categoryId: UUID, val month: YearMonth)

/**
 * The category-months transactions [ids] count toward: their own category, and each split line's. Called before and
 * after a change (the union is what it touched). Uncategorized never counts, so it isn't returned.
 */
internal fun Tx.spendingKeys(ids: Collection<UUID>): Set<SpendingKey> = if (ids.isEmpty()) emptySet() else query(
    """SELECT t.category_id, t.date FROM transactions t WHERE t.id = ANY(?) AND t.category_id IS NOT NULL
       UNION ALL
       SELECT s.category_id, t.date FROM splits s JOIN transactions t ON t.id = s.transaction_id WHERE t.id = ANY(?)""",
    uuids(ids), uuids(ids),
) { SpendingKey(it.uuid("category_id"), YearMonth.from(it.date("date"))) }.toSet()

/** [spendingKeys] by Plaid transaction id, for a sync. */
internal fun Tx.spendingKeysByPlaid(userId: UUID, plaidIds: Collection<String>): Set<SpendingKey> {
    if (plaidIds.isEmpty()) return emptySet()
    val ids = query("SELECT id FROM transactions WHERE user_id = ? AND plaid_txn_id = ANY(?)", userId, texts(plaidIds.distinct())) { it.uuid("id") }
    return spendingKeys(ids)
}

/** The `notification_log.period` of each event, written the same way by Kotlin and by SQL (V29's backfill). */
object NotificationPeriods {
    /**
     * An episode's start (E2 `reauth_since`, E5 `credit_alert_since`, E6 `low_balance_since`), whole seconds, as
     * `Instant.toString()` prints it ("2026-12-16T09:30:00Z").
     */
    fun episode(since: Instant): String = since.truncatedTo(ChronoUnit.SECONDS).toString()

    /** E2: [episode] of `reauth_since`. */
    fun reauth(reauthSince: Instant): String = episode(reauthSince)
}
