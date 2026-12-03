package com.qualityspend.service

import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Sets the scheduled contributions aside: for every active goal whose account exists and is shown,
 * each scheduled date that has come (in the person's time zone) gets one `scheduled` entry, keyed by
 * month so re-runs never count twice; a paycheck goal's every Nth new posted paycheck does, keyed by that
 * deposit's id. Due auto increases raise the contribution first. A contribution that would pass the goal is cut to what's left,
 * and the goal becomes Reached. The only place money is set aside automatically: after every sync
 * ([runForUser]) and hourly ([SavingsTicker] → [runAll]). Each goal runs in its own transaction, so one
 * bad goal never holds up or rolls back another.
 */
open class SavingsJob(private val db: Db, internal val clock: Clock = Clock.systemUTC()) {
    private val log = LoggerFactory.getLogger(SavingsJob::class.java)

    /** Goals the job may act on: active with Auto save on, in an account that can hold a goal (else paused). */
    private val dueSql =
        """SELECT g.id FROM savings_goals g JOIN accounts a ON a.id = g.account_id
           WHERE g.status = 'active' AND g.auto_save AND NOT g.paused AND ${canHoldGoalSql("a")}"""

    /** Every person's goals (the hourly run). Returns how many entries were added. */
    suspend fun runAll(): Int = runEach(db.tx { query("$dueSql ORDER BY g.id") { it.uuid("id") } })

    /** One person's goals (after their sync). Never throws: a savings problem must not fail a sync. */
    suspend fun runForUser(userId: UUID): Int =
        runCatching { runEach(db.tx { query("$dueSql AND g.user_id = ? ORDER BY g.id", userId) { it.uuid("id") } }) }
            .onFailure { rethrowCancellation(it); log.warn("Savings run for user {} failed: {}", userId, it.message) }
            .getOrDefault(0)

    private suspend fun runEach(ids: List<UUID>): Int = ids.sumOf { id ->
        runCatching { db.tx { runGoal(this, id) } }
            .onFailure { rethrowCancellation(it); log.warn("Savings run for goal {} failed: {}", id, it.message) }
            .getOrDefault(0)
    }

    /**
     * One goal's due contributions, in [tx]: the monthly ones, or the paychecks posted since the last run, and any
     * auto increases that fell due. Skips a goal another transaction is changing right now (the next run picks it
     * up), and writes only when something changed.
     */
    open fun runGoal(tx: Tx, goalId: UUID): Int {
        val g = tx.one(
            """SELECT g.goal_cents, g.contribution_cents, g.schedule, g.schedule_day, g.schedule_start, g.scheduled_through, g.account_id,
                      g.paycheck_payer, g.paycheck_every, g.paychecks_counted, g.increase_kind, g.increase_value, g.increase_every_months,
                      g.next_increase_on, g.increase_anchor, u.time_zone
               FROM savings_goals g JOIN users u ON u.id = g.user_id JOIN accounts a ON a.id = g.account_id
               WHERE g.id = ? AND g.status = 'active' AND g.auto_save AND NOT g.paused AND ${canHoldGoalSql("a")}
               FOR UPDATE OF g SKIP LOCKED""",
            goalId,
        ) { JobGoal(it) } ?: return 0
        val zone = g.zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        val todayJ = clock.today(zone)
        val today = todayJ.toKotlinLocalDate()
        val goal = Money(g.goal)
        val start = g.start.toKotlinLocalDate()
        var saved = Money(tx.savedCents(goalId))
        var contribution = Money(g.contribution)
        var increase = g.increase
        /** Raises the contribution by the increases due on or before [date] (shared rule: none before the schedule start). */
        fun increaseUpTo(date: kotlinx.datetime.LocalDate) {
            val inc = increase ?: return
            val (amount, next) = GoalMath.applyIncreases(contribution, inc, start, date)
            contribution = amount
            increase = inc.copy(nextOn = next)
        }
        fun setAside(date: kotlinx.datetime.LocalDate, key: String, fromPaycheck: Boolean): Boolean {
            increaseUpTo(date)
            val amount = GoalMath.cappedContribution(contribution, saved, goal)
            if (amount.isZero) return false
            val inserted = tx.update(
                """INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, period_key, from_paycheck) VALUES (?, 'scheduled', ?, ?, ?, ?)
                   ON CONFLICT (goal_id, period_key) DO NOTHING""",
                goalId, amount.cents, date.toJavaLocalDate(), key, fromPaycheck,
            )
            if (inserted > 0) saved += amount
            return inserted > 0
        }
        var added = 0
        var through = g.through?.toKotlinLocalDate()
        if (g.payer == null) {
            while (saved < goal && added < 240) {
                val next = GoalMath.nextScheduledDate(g.day, start, through)
                if (next > today) break
                if (setAside(next, GoalMath.periodKey(next), fromPaycheck = false)) added++
                through = next
            }
        } else {
            added += tx.countPaychecks(goalId, g, todayJ, { saved < goal }) { date, key -> setAside(date, key, fromPaycheck = true) }
        }
        val reached = saved >= goal
        // A reached goal stops increasing (and saving); the rest catch up to today.
        if (!reached) increaseUpTo(today)
        val throughChanged = through != g.through?.toKotlinLocalDate()
        val contributionChanged = contribution.cents != g.contribution || increase?.nextOn != g.increase?.nextOn
        if (throughChanged || reached || contributionChanged) {
            tx.update(
                """UPDATE savings_goals SET scheduled_through = ?, status = ?, contribution_cents = ?, next_increase_on = ?, updated_at = now()
                   WHERE id = ?""",
                through?.toJavaLocalDate(), if (reached) GoalStatus.Reached.wire else GoalStatus.Active.wire, contribution.cents,
                increase?.nextOn?.toJavaLocalDate(), goalId,
            )
        }
        if (added > 0) log.info("Set aside {} scheduled contribution(s) for goal {}", added, goalId)
        if (contributionChanged) log.info("Raised the contribution of goal {} to {}", goalId, contribution.cents)
        return added
    }
}

/** The hourly run (in-process for now; Cloud Scheduler later). Hourly, so every time zone's "the 1st" is met promptly. */
class SavingsTicker(
    private val job: SavingsJob,
    private val every: Duration = 1.hours,
    private val firstDelay: Duration = 1.minutes,
) {
    private val log = LoggerFactory.getLogger(SavingsTicker::class.java)

    /** Runs until [scope] is cancelled (the Application's scope: stops with the server). */
    fun start(scope: CoroutineScope) = scope.launch {
        delay(firstDelay)
        while (isActive) {
            runCatching { job.runAll() }.onFailure { rethrowCancellation(it); log.warn("Savings run failed: {}", it.message) }
            delay(every)
        }
    }
}

/** runCatching also catches cancellation: let a stopping server's cancellation through instead of logging it as a failure. */
private fun rethrowCancellation(t: Throwable) {
    if (t is CancellationException) throw t
}
