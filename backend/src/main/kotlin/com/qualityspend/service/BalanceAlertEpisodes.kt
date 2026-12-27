package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.service.NotificationService.Companion.EVENT_CREDIT_LIMIT
import com.qualityspend.service.NotificationService.Companion.EVENT_LOW_BALANCE
import com.qualityspend.shared.model.BalanceAlertMath
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Who's calling [BalanceAlertEpisodes.recompute] (design/balance-alerts/plan.md §2.2). */
enum class AlertMode {
    /** A sync wrote balances: starts send (silent on an account's first look); ends use the re-arm margin. */
    Sync,
    /** A PATCH changed a level, the manual limit, or showed the account again: starts are silent; ends use the plain level. */
    Edit,
    /** Turning E5 / E6 on, a first device, joining a family: nothing changes; the open episodes come back, silent. */
    Baseline,
}

/** An episode that started (or, in [AlertMode.Baseline], is open): the evaluator writes one log row per recipient. */
data class AlertEpisode(
    val accountId: UUID,
    /** The family's data owner the account belongs to. */
    val ownerId: UUID,
    /** [EVENT_CREDIT_LIMIT] or [EVENT_LOW_BALANCE]. */
    val event: String,
    /** The episode's start, whole seconds: the log's period ([NotificationPeriods.episode]). */
    val since: Instant,
    /** Never sent: a first look, an edit, or a baseline. */
    val silent: Boolean,
)

/**
 * The only writer of `accounts.credit_alert_since` / `low_balance_since` (plan §2.2). Decisions are Kotlin, with shared
 * [BalanceAlertMath] (the same math as the account row); SQL only reads rows and writes `since` by id, conditionally,
 * so a re-run or a second instance starts an episode once.
 */
object BalanceAlertEpisodes {
    private class Row(
        val id: UUID,
        val ownerId: UUID,
        val inputs: BalanceAlertMath.Inputs,
        val creditSince: Instant?,
        val lowSince: Instant?,
        val checkedAt: Instant?,
        val eligible: Boolean,
    )

    /**
     * Re-decides [accountIds]' episodes in [tx], under each account's item sync lock (taken here too, in item order;
     * callers that already hold it, as sync does, just count it again). [now] is truncated to whole seconds before
     * it's written. Returns the episodes that started (sync / edit) or are open (baseline).
     */
    fun recompute(tx: Tx, accountIds: Collection<UUID>, mode: AlertMode, now: Instant): List<AlertEpisode> = with(tx) {
        if (accountIds.isEmpty()) return emptyList()
        val items = query("SELECT DISTINCT item_id FROM accounts WHERE id = ANY(?)", uuids(accountIds.distinct())) { it.uuid("item_id") }
        items.sorted().forEach { lockItemSync(it) }
        val rows = query(
            """SELECT a.id, a.user_id, a.type, a.subtype, a.balance_current, a.balance_available, a.credit_limit,
                      a.credit_limit_manual, a.credit_alert_percent, a.low_balance_cents, a.credit_alert_since,
                      a.low_balance_since, a.alerts_checked_at, ${balanceAlertEligible("a", "i")} AS alert_eligible
               FROM accounts a JOIN plaid_items i ON i.id = a.item_id WHERE a.id = ANY(?) ORDER BY a.id""",
            uuids(accountIds.distinct()),
        ) {
            Row(
                id = it.uuid("id"),
                ownerId = it.uuid("user_id"),
                inputs = BalanceAlertMath.Inputs(
                    type = it.getString("type"),
                    subtype = it.getString("subtype"),
                    currentCents = it.longOrNull("balance_current"),
                    availableCents = it.longOrNull("balance_available"),
                    plaidLimitCents = it.longOrNull("credit_limit"),
                    manualLimitCents = it.longOrNull("credit_limit_manual"),
                    creditAlertPercent = it.longOrNull("credit_alert_percent")?.toInt(),
                    lowBalanceCents = it.longOrNull("low_balance_cents"),
                ),
                creditSince = it.instantOrNull("credit_alert_since"),
                lowSince = it.instantOrNull("low_balance_since"),
                checkedAt = it.instantOrNull("alerts_checked_at"),
                eligible = it.getBoolean("alert_eligible"),
            )
        }
        val since = now.truncatedTo(ChronoUnit.SECONDS)
        val out = ArrayList<AlertEpisode>()
        for (r in rows) {
            if (mode == AlertMode.Baseline) {
                if (!r.eligible) continue
                if (r.creditSince != null && r.inputs.creditAlertPercent != null) {
                    out += AlertEpisode(r.id, r.ownerId, EVENT_CREDIT_LIMIT, r.creditSince, silent = true)
                }
                if (r.lowSince != null && r.inputs.lowBalanceCents != null) {
                    out += AlertEpisode(r.id, r.ownerId, EVENT_LOW_BALANCE, r.lowSince, silent = true)
                }
                continue
            }
            // A first look (alerts_checked_at null: shipping V34, a first link, a relinked bank's new ids) starts silently.
            val silent = mode == AlertMode.Edit || r.checkedAt == null
            val credit = decide(mode, r.eligible, r.inputs.creditAlertPercent != null, r.creditSince, BalanceAlertMath.credit(r.inputs))
            val low = decide(mode, r.eligible, r.inputs.lowBalanceCents != null, r.lowSince, BalanceAlertMath.low(r.inputs))
            if (apply(r.id, "credit_alert_since", credit, since)) out += AlertEpisode(r.id, r.ownerId, EVENT_CREDIT_LIMIT, since, silent)
            if (apply(r.id, "low_balance_since", low, since)) out += AlertEpisode(r.id, r.ownerId, EVENT_LOW_BALANCE, since, silent)
            // Looked at: the next sync's starts send. Only once there's a balance to look at, so a first sync that
            // reports none doesn't use up the silent baseline.
            if (r.eligible && r.inputs.currentCents != null) {
                update("UPDATE accounts SET alerts_checked_at = ? WHERE id = ?", now, r.id)
            }
        }
        out
    }

    private enum class Change { Start, End, Keep }

    /**
     * One event of one account (plan §2.1, §2.5): Off always ends; an account that isn't eligible (hidden, missing, a
     * broken bank, not USD) keeps its episode; no data keeps it in a sync but ends it in an edit (the person just took
     * away what it's measured against); otherwise past starts one, and the end is the re-arm margin (sync) or simply
     * not past (edit).
     */
    private fun decide(mode: AlertMode, eligible: Boolean, levelOn: Boolean, since: Instant?, reading: BalanceAlertMath.Reading?): Change {
        val open = since != null
        return when {
            !levelOn -> if (open) Change.End else Change.Keep
            !eligible -> Change.Keep
            reading == null -> if (mode == AlertMode.Edit && open) Change.End else Change.Keep
            !open -> if (reading.past) Change.Start else Change.Keep
            mode == AlertMode.Sync -> if (reading.rearmed) Change.End else Change.Keep
            else -> if (!reading.past) Change.End else Change.Keep
        }
    }

    /** Writes [change] to [column]; true when this call started an episode. */
    private fun Tx.apply(id: UUID, column: String, change: Change, since: Instant): Boolean = when (change) {
        Change.Start -> one("UPDATE accounts SET $column = ? WHERE id = ? AND $column IS NULL RETURNING id", since, id) { true } == true
        Change.End -> { update("UPDATE accounts SET $column = NULL WHERE id = ? AND $column IS NOT NULL", id); false }
        Change.Keep -> false
    }
}
