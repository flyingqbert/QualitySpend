package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.shared.model.AutoIncrease
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import kotlinx.datetime.toKotlinLocalDate
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/*
 * Savings goals that save on paychecks: the deposits the picker and the job read, the job's paycheck counting, and
 * what happens when the bank removes a counted deposit.
 */

/**
 * [accountId]'s posted deposits (money in, positive) from the last [PaycheckDetector.LOOKBACK_DAYS] days. Reads
 * `transactions` directly, not [VISIBLE_TRANSACTIONS]: callers have already checked the account can hold a goal (shown).
 */
internal fun Tx.deposits(accountId: UUID, today: LocalDate): List<PaycheckDetector.Deposit> =
    query(
        """SELECT t.id, t.merchant, t.date, -t.amount_cents AS amount FROM transactions t
           WHERE t.account_id = ? AND t.amount_cents < 0 AND NOT t.pending AND t.date >= ?""",
        accountId, today.minusDays(PaycheckDetector.LOOKBACK_DAYS),
    ) { PaycheckDetector.Deposit(it.uuid("id"), it.getString("merchant"), it.date("date"), it.getLong("amount")) }

/** The payer [key] in [accountId]'s recent deposits (name, cadence, deposits newest first), or null when it has none. */
internal fun Tx.payer(accountId: UUID, key: String, today: LocalDate): PaycheckDetector.Payer? =
    PaycheckDetector.payers(deposits(accountId, today).filter { PaycheckDetector.payerKey(it.merchant) == key }).firstOrNull()

/** One goal as the savings job reads it. */
internal class JobGoal(rs: ResultSet) {
    val goal = rs.getLong("goal_cents")
    val contribution = rs.getLong("contribution_cents")
    val day = rs.getInt("schedule_day")
    val start: LocalDate = rs.date("schedule_start")
    val through: LocalDate? = rs.getObject("scheduled_through", LocalDate::class.java)
    val accountId: UUID = rs.uuid("account_id")
    val payer: String? = if (rs.getString("schedule") == PAYCHECK) rs.getString("paycheck_payer") else null
    val every = rs.getInt("paycheck_every")
    val counted = rs.getInt("paychecks_counted")
    val zone: String? = rs.getString("time_zone")
    val increase: AutoIncrease? = rs.getString("increase_kind")?.let { kind ->
        AutoIncrease(
            IncreasePlan(IncreaseKind.parse(kind)!!, rs.getLong("increase_value"), rs.getInt("increase_every_months")),
            rs.date("next_increase_on").toKotlinLocalDate(),
            rs.date("increase_anchor").toKotlinLocalDate(),
        )
    }
}

/**
 * The payer's posted deposits since the schedule started that goal [goalId] hasn't counted yet, oldest first: each is
 * counted once (pending deposits wait until they post: their id changes then), and every [JobGoal.every]th one,
 * starting with the first, sets the contribution aside under that deposit's id. Every matching deposit counts, so a
 * bonus from the same payer shifts the rhythm. Stops once [saving] turns false. Returns how many set money aside.
 */
internal fun Tx.countPaychecks(
    goalId: UUID, g: JobGoal, today: LocalDate, saving: () -> Boolean,
    setAside: (kotlinx.datetime.LocalDate, String) -> Boolean,
): Int {
    // Only as far back as the picker looks (and never before the schedule start), so the scan stays small.
    val from = maxOf(g.start, today.minusDays(PaycheckDetector.LOOKBACK_DAYS))
    val deposits = query(
        """SELECT t.id, t.merchant, t.date FROM transactions t
           WHERE t.account_id = ? AND t.amount_cents < 0 AND NOT t.pending AND t.date >= ?
             AND NOT EXISTS (SELECT 1 FROM savings_paychecks p WHERE p.goal_id = ? AND p.transaction_id = t.id)
           ORDER BY t.date, t.created_at, t.id""",
        g.accountId, from, goalId,
    ) { Triple(it.uuid("id"), it.getString("merchant"), it.date("date")) }
        .filter { PaycheckDetector.payerKey(it.second) == g.payer }
    if (deposits.isEmpty()) return 0
    var counted = g.counted
    var added = 0
    for ((id, _, date) in deposits) {
        if (!saving()) break
        if (update("INSERT INTO savings_paychecks (goal_id, transaction_id, on_date) VALUES (?, ?, ?) ON CONFLICT DO NOTHING", goalId, id, date) == 0) continue
        val saves = com.qualityspend.shared.model.GoalMath.paycheckSaves(counted, g.every)
        counted++
        if (saves && setAside(date.toKotlinLocalDate(), id.toString())) added++
    }
    // The payer's latest deposit and cadence move with each new paycheck (the apps' expected next one).
    val payer = payer(g.accountId, g.payer!!, today)
    update(
        """UPDATE savings_goals SET paychecks_counted = ?, paycheck_last_on = coalesce(?::date, paycheck_last_on),
           paycheck_cadence_days = coalesce(?::int, paycheck_cadence_days) WHERE id = ?""",
        counted, payer?.deposits?.firstOrNull()?.date, payer?.cadenceDays, goalId,
    )
    return added
}

/**
 * The bank removed these transactions: a counted paycheck among them stops counting. Its contribution is soft-removed
 * (history keeps it; restoring it is refused with `paycheck_removed`), its savings_paychecks row goes, and the goal's
 * paychecks_counted steps back by one per removed paycheck, so the rhythm carries on as if it never came, and a deposit
 * the bank re-sends under a new id counts (and saves) once. The goal re-settles (a reached goal below its target saves
 * again from today). Call before deleting the transactions.
 */
internal fun Tx.releasePaychecks(transactionIds: Collection<UUID>, today: LocalDate) {
    if (transactionIds.isEmpty()) return
    val ids = uuids(transactionIds)
    val counts = query(
        "SELECT goal_id, count(*) AS n FROM savings_paychecks WHERE transaction_id = ANY(?) GROUP BY goal_id", ids,
    ) { it.uuid("goal_id") to it.getInt("n") }.toMap()
    if (counts.isEmpty()) return
    lockGoals(counts.keys)
    update(
        """UPDATE savings_entries e SET removed_at = now()
           FROM savings_paychecks p
           WHERE p.transaction_id = ANY(?) AND e.goal_id = p.goal_id AND e.from_paycheck AND e.period_key = p.transaction_id::text
             AND e.removed_at IS NULL""",
        ids,
    )
    update("DELETE FROM savings_paychecks WHERE transaction_id = ANY(?)", ids)
    counts.keys.sorted().forEach { goalId ->
        update("UPDATE savings_goals SET paychecks_counted = greatest(paychecks_counted - ?, 0) WHERE id = ?", counts.getValue(goalId), goalId)
        settleStatus(goalId, today)
    }
}
