package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.PaycheckScheduleDto
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.withDerived
import kotlinx.datetime.toKotlinLocalDate
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/*
 * Savings goals' shared pieces: wire constants, the goal/entry columns and row mapping, and the per-goal
 * reads and checks every savings write starts from (ownership, lock, open ledger, account).
 */

internal const val DAY_OF_MONTH = "day_of_month"
internal const val PAYCHECK = "paycheck"
/** Statuses whose money is still set aside (shared `GoalStatus.holdsMoney`; a test keeps them equal), as a SQL list. */
internal const val HOLDS_MONEY_SQL = "('active', 'reached')"

/**
 * An account a goal can save in, on `accounts` aliased [a]: a shown checking or savings account. The same rule
 * as the shared `Account.canHoldGoal` (and `SavingsGoal.isPaused`), so the job pauses exactly the goals the apps
 * show as paused.
 */
internal fun canHoldGoalSql(a: String) = "$a.shown AND $a.type = 'depository'"

/** Sum of a goal's entries that aren't removed, as `saved_cents`. */
internal const val SAVED_SQL =
    "(SELECT coalesce(sum(e.amount_cents), 0) FROM savings_entries e WHERE e.goal_id = g.id AND e.removed_at IS NULL)"

private val GOAL_COLUMNS =
    """g.id, g.name, g.position, g.goal_cents, g.account_id, g.contribution_cents, g.schedule, g.schedule_day,
       g.status, g.schedule_start, g.scheduled_through, g.paycheck_payer, g.paycheck_payer_name, g.paycheck_every,
       g.paychecks_counted, g.paycheck_last_on, g.paycheck_cadence_days, g.increase_kind, g.increase_value,
       g.increase_every_months, g.next_increase_on, g.increase_anchor, g.kept, g.auto_save, g.paused, $SAVED_SQL AS saved_cents,
       EXISTS (SELECT 1 FROM accounts a WHERE a.id = g.account_id AND ${canHoldGoalSql("a")}) AS account_can_hold"""

/** Row-to-DTO mapping only; call [goalViews], never this, so every goal read goes through one seam. */
private fun ResultSet.goalDto() = SavingsGoalDto(
    id = uuid("id").toString(),
    name = getString("name"),
    position = getInt("position"),
    goalCents = getLong("goal_cents"),
    accountId = uuidOrNull("account_id")?.toString(),
    contributionCents = getLong("contribution_cents"),
    schedule = getString("schedule"),
    scheduleDay = getInt("schedule_day"),
    status = GoalStatus.fromWire(getString("status")).wire,
    savedCents = getLong("saved_cents"),
    kept = getBoolean("kept"),
    autoSave = getBoolean("auto_save"),
    paused = getBoolean("paused"),
    scheduleStart = date("schedule_start").toString(),
    scheduledThrough = getObject("scheduled_through", LocalDate::class.java)?.toString(),
    paycheck = getString("paycheck_payer")?.let { payer ->
        PaycheckScheduleDto(
            payer = payer,
            payerName = getString("paycheck_payer_name"),
            every = getInt("paycheck_every"),
            counted = getInt("paychecks_counted"),
            lastOn = getObject("paycheck_last_on", LocalDate::class.java)?.toString(),
            cadenceDays = getObject("paycheck_cadence_days") as Int?,
        )
    },
    autoIncrease = getString("increase_kind")?.let { kind ->
        AutoIncreaseDto(
            kind, getLong("increase_value"), getInt("increase_every_months"), date("next_increase_on").toString(), date("increase_anchor").toString(),
        )
    },
)

internal const val ENTRY_COLUMNS = "id, goal_id, kind, amount_cents, on_date, transaction_id, note, created_at, from_paycheck"

internal fun ResultSet.entryDto() = SavingsEntryDto(
    id = uuid("id").toString(),
    goalId = uuid("goal_id").toString(),
    kind = EntryKind.fromWire(getString("kind")).wire,
    amountCents = getLong("amount_cents"),
    onDate = date("on_date").toString(),
    transactionId = uuidOrNull("transaction_id")?.toString(),
    note = getString("note"),
    createdAt = getTimestamp("created_at").toInstant().toString(),
    fromPaycheck = getBoolean("from_paycheck"),
)

/** "Today" for [zone] by [clock] (injected so tests can pin the date). */
internal fun Clock.today(zone: ZoneId): LocalDate = instant().atZone(zone).toLocalDate()

/** "Today" in [userId]'s stored time zone (UTC until a client has sent one). */
internal fun Tx.userToday(userId: UUID, clock: Clock): LocalDate {
    val zone = one("SELECT time_zone FROM users WHERE id = ?", userId) { it.getString("time_zone") }
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
    return clock.today(zone)
}

/**
 * The single assembly point for goals as the apps see them: every goal read (list, one goal, the goal returned
 * after a write) goes through here. Server-computed derived fields belong here and nowhere else, so web, iOS and
 * Android all get the same values: `derived` as of [today] (the user's), from the shared goal math
 * ([withDerived]); null [today] only for internal reads that never reach a client. [where] filters `savings_goals g`.
 */
private fun Tx.goalViews(today: LocalDate?, where: String, vararg params: Any?): List<SavingsGoalDto> =
    query("SELECT $GOAL_COLUMNS FROM savings_goals g WHERE $where ORDER BY g.position, g.name", *params) { rs ->
        val dto = rs.goalDto()
        if (today == null) dto else dto.withDerived(today.toKotlinLocalDate(), rs.getBoolean("account_can_hold"))
    }

/** All of [userId]'s goals, in list order, derived as of [today] (null: internal use, no derived values). */
internal fun Tx.goalsOf(userId: UUID, today: LocalDate?): List<SavingsGoalDto> = goalViews(today, "g.user_id = ?", userId)

/** One goal as the apps see it, derived as of [today] (no ownership check: callers have done it). */
internal fun Tx.loadGoal(id: UUID, today: LocalDate?): SavingsGoalDto = goalViews(today, "g.id = ?", id).singleOrNull() ?: throw notFound("Goal")

/** The fields a write needs from a goal it has locked ([lockGoal]). */
internal data class LockedGoal(
    val status: GoalStatus,
    val accountId: UUID?,
    val savedCents: Long,
    val contributionCents: Long,
    val autoSave: Boolean,
    val paused: Boolean,
    val schedule: String,
    val payer: String?,
    val every: Int,
    val increaseEveryMonths: Int?,
)

/** 404 unless the goal is [userId]'s; locks it for this transaction. */
internal fun Tx.lockGoal(userId: UUID, id: UUID): LockedGoal =
    one(
        """SELECT g.status, g.account_id, g.schedule, g.paycheck_payer, g.paycheck_every, g.increase_every_months, g.contribution_cents,
                  g.auto_save, g.paused, $SAVED_SQL AS saved_cents
           FROM savings_goals g WHERE g.id = ? AND g.user_id = ? FOR UPDATE OF g""",
        id, userId,
    ) {
        LockedGoal(
            GoalStatus.fromWire(it.getString("status")), it.uuidOrNull("account_id"), it.getLong("saved_cents"),
            it.getLong("contribution_cents"), it.getBoolean("auto_save"), it.getBoolean("paused"), it.getString("schedule"), it.getString("paycheck_payer"), it.getInt("paycheck_every"), it.getObject("increase_every_months") as Int?,
        )
    } ?: throw notFound("Goal")

/** A completed (or paid) goal's ledger is closed: reopen it first. */
internal fun requireOpen(g: LockedGoal): LockedGoal {
    if (!g.status.holdsMoney) throw conflict("This goal is complete. Reopen it to change its history.", "goal_closed")
    return g
}

/** The money sits in one of the person's shown checking or savings accounts. [missing]: the error for an unknown one. */
internal fun Tx.requireGoalAccount(userId: UUID, accountId: UUID, missing: () -> Exception = { badRequest("Unknown account in accountId") }) {
    val ok = one("SELECT type, shown FROM accounts WHERE id = ? AND user_id = ?", accountId, userId) {
        it.getString("type") == "depository" && it.getBoolean("shown")
    } ?: throw missing()
    if (!ok) throw badRequest("Pick a checking or savings account.")
}
