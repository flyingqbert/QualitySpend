package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.PaycheckCandidateDto
import com.qualityspend.shared.api.PaycheckDepositDto
import com.qualityspend.shared.api.PaycheckScheduleDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.model.AutoIncrease
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.ScheduleSide
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.toUuidOr400
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.postgresql.util.PSQLException
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

internal const val DAY_OF_MONTH = "day_of_month"
internal const val PAYCHECK = "paycheck"
/** [AutoIncreaseDto.kind] on an update that turns the auto increase off. */
private const val INCREASE_OFF = "off"

/** Statuses whose money is still set aside (shared `GoalStatus.holdsMoney`; a test keeps them equal), as a SQL list. */
internal const val HOLDS_MONEY_SQL = "('active', 'reached')"

/**
 * An account a goal can save in, on `accounts` aliased [a]: a shown checking or savings account. The same rule
 * as the shared `Account.canHoldGoal` (and `SavingsGoal.isPaused`), so the job pauses exactly the goals the apps
 * show as paused.
 */
internal fun canHoldGoalSql(a: String) = "$a.shown AND $a.type = 'depository'"

/** Sum of a goal's entries that aren't removed, as `saved_cents`. */
private const val SAVED_SQL =
    "(SELECT coalesce(sum(e.amount_cents), 0) FROM savings_entries e WHERE e.goal_id = g.id AND e.removed_at IS NULL)"

private const val GOAL_COLUMNS =
    """g.id, g.name, g.position, g.goal_cents, g.account_id, g.contribution_cents, g.schedule, g.schedule_day,
       g.status, g.schedule_start, g.scheduled_through, g.paycheck_payer, g.paycheck_payer_name, g.paycheck_every,
       g.paychecks_counted, g.paycheck_last_on, g.paycheck_cadence_days, g.increase_kind, g.increase_value,
       g.increase_every_months, g.next_increase_on, g.increase_anchor, g.kept, g.auto_save, g.paused, $SAVED_SQL AS saved_cents"""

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

private const val ENTRY_COLUMNS = "id, goal_id, kind, amount_cents, on_date, transaction_id, note, created_at, from_paycheck"

private fun ResultSet.entryDto() = SavingsEntryDto(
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

/**
 * Savings goals and their ledgers. Money is set aside on paper only. A goal's saved amount is the sum
 * of its entries that aren't removed; monthly contributions come only from [SavingsJob].
 */
class SavingsService(private val db: Db, private val job: SavingsJob, private val clock: Clock = Clock.systemUTC()) {

    suspend fun list(userId: UUID): List<SavingsGoalDto> = db.tx {
        query("SELECT $GOAL_COLUMNS FROM savings_goals g WHERE g.user_id = ? ORDER BY g.position, g.name", userId) { it.goalDto() }
    }


    suspend fun create(userId: UUID, zone: ZoneId, req: CreateGoalRequest): SavingsGoalDto {
        val name = cleanName(req.name)
        checkAmount(req.goalCents, "Goal amount")
        if (req.autoSave) checkAmount(req.contributionCents, "The amount to set aside")
        checkSchedule(req.schedule, req.scheduleDay)
        if (req.schedule == PAYCHECK) {
            if (req.paycheckPayer.isNullOrBlank()) throw badRequest("Pick a paycheck.")
            checkEvery(req.paycheckEvery)
        }
        val plan = req.autoIncrease?.takeIf { it.kind != INCREASE_OFF }?.let(::checkPlan)
        if (!req.autoSave) requireNothingAutomatic(req.schedule, plan)
        val accountId = req.accountId.toUuidOr400("accountId")
        val today = clock.today(zone)
        return db.tx {
            requireGoalAccount(userId, accountId)
            val payer = if (req.schedule == PAYCHECK) requirePayer(accountId, req.paycheckPayer!!, today) else null
            val first = plan?.let { GoalMath.startIncrease(it, today.toKotlinLocalDate()) }
            val id = uniqueName {
                one(
                    """INSERT INTO savings_goals (user_id, name, position, goal_cents, account_id, contribution_cents, schedule, schedule_day, schedule_start,
                           paycheck_payer, paycheck_payer_name, paycheck_every, paycheck_last_on, paycheck_cadence_days,
                           increase_kind, increase_value, increase_every_months, next_increase_on, increase_anchor, auto_save)
                       VALUES (?, ?, (SELECT coalesce(max(position) + 1, 0) FROM savings_goals WHERE user_id = ?), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                       RETURNING id""",
                    userId, name, userId, req.goalCents, accountId, if (req.autoSave) req.contributionCents else 0L, req.schedule, req.scheduleDay, today,
                    payer?.key, payer?.name, if (payer != null) req.paycheckEvery else 1, payer?.deposits?.firstOrNull()?.date, payer?.cadenceDays,
                    plan?.kind?.wire, plan?.value, plan?.everyMonths, first?.nextOn?.toJavaLocalDate(), first?.anchor?.toJavaLocalDate(), req.autoSave,
                ) { it.uuid("id") }!!
            }
            // A goal made on its scheduled day sets that day's amount aside straight away.
            job.runGoal(this, id)
            goal(id)
        }
    }

    suspend fun update(userId: UUID, id: UUID, zone: ZoneId, req: UpdateGoalRequest): SavingsGoalDto {
        val name = req.name?.let(::cleanName)
        req.goalCents?.let { checkAmount(it, "Goal amount") }
        req.contributionCents?.let { checkAmount(it, "The amount to set aside") }
        req.schedule?.let { checkSchedule(it, req.scheduleDay ?: 1) }
        req.scheduleDay?.let { checkSchedule(DAY_OF_MONTH, it) }
        req.paycheckEvery?.let(::checkEvery)
        if (req.paycheckPayer?.isBlank() == true) throw badRequest("Pick a paycheck.")
        val plan = req.autoIncrease?.takeIf { it.kind != INCREASE_OFF }?.let(::checkPlan)
        val status = req.status?.let { s ->
            GoalStatus.entries.firstOrNull { it.wire == s }?.takeIf { it != GoalStatus.Reached }
                ?: throw badRequest("status must be active, completed or paid")
        }
        val accountId = req.accountId?.toUuidOr400("accountId")
        val today = clock.today(zone)
        return db.tx {
            val current = lockGoal(userId, id)
            val accountChanged = accountId != null && accountId != current.accountId
            // Only a new account is checked: keeping one that's since been hidden is allowed (saving just pauses).
            if (accountId != null && accountId != current.accountId) {
                requireGoalAccount(userId, accountId)
                val wasPaused = current.accountId == null ||
                    !exists("SELECT 1 FROM accounts a WHERE a.id = ? AND ${canHoldGoalSql("a")}", current.accountId)
                update("UPDATE savings_goals SET account_id = ? WHERE id = ?", accountId, id)
                if (wasPaused) resumeSaving(listOf(id), today)
            }
            uniqueName { if (name != null) update("UPDATE savings_goals SET name = ? WHERE id = ?", name, id) }
            req.goalCents?.let {
                // A bigger goal amount on a kept goal (reached, below its target) means "save toward this": saving restarts.
                update("UPDATE savings_goals SET kept = kept AND goal_cents >= ?, goal_cents = ? WHERE id = ?", it, it, id)
            }
            req.contributionCents?.let { update("UPDATE savings_goals SET contribution_cents = ? WHERE id = ?", it, id) }
            req.scheduleDay?.let { update("UPDATE savings_goals SET schedule_day = ? WHERE id = ?", it, id) }
            val autoSave = req.autoSave ?: current.autoSave
            when {
                autoSave -> {
                    if (!current.autoSave) {
                        // Back on: it needs an amount, and saves from today (the months it was off aren't caught up).
                        if ((req.contributionCents ?: current.contributionCents) <= 0) throw badRequest("Enter an amount to set aside.")
                        update("UPDATE savings_goals SET auto_save = true, schedule_start = greatest(schedule_start, ?) WHERE id = ?", today, id)
                    }
                    applyScheduleEdit(id, current, req, plan, accountId ?: current.accountId, accountChanged, today)
                }
                else -> {
                    requireNothingAutomatic(req.schedule, plan)
                    if (req.paycheckPayer != null || req.paycheckEvery != null) throw badRequest("Turn on Auto save to save from paychecks.")
                    if (current.autoSave) update(
                        """UPDATE savings_goals SET auto_save = false, paused = false, schedule = 'day_of_month', paycheck_payer = NULL, paycheck_payer_name = NULL,
                           paycheck_every = 1, paychecks_counted = 0, paycheck_last_on = NULL, paycheck_cadence_days = NULL,
                           increase_kind = NULL, increase_value = NULL, increase_every_months = NULL, next_increase_on = NULL, increase_anchor = NULL
                           WHERE id = ?""",
                        id,
                    )
                }
            }
            when (req.paused) {
                // "Pause saving": only a goal that's saving on its own.
                true -> {
                    if (current.status != GoalStatus.Active || !autoSave) throw badRequest("Only a goal that's saving on its own can be paused.")
                    update("UPDATE savings_goals SET paused = true WHERE id = ?", id)
                }
                // "Resume saving": saves again from today; the paused months (and increases due then) aren't caught up.
                false -> if (current.paused) {
                    update("UPDATE savings_goals SET paused = false, schedule_start = greatest(schedule_start, ?) WHERE id = ?", today, id)
                }
                null -> {}
            }
            update("UPDATE savings_goals SET updated_at = now() WHERE id = ?", id)
            when (status) {
                GoalStatus.Completed -> if (current.status.holdsMoney) update("UPDATE savings_goals SET status = 'completed' WHERE id = ?", id)
                // "Release it" after paying for something from the goal: what's left is released (no longer set aside).
                GoalStatus.Paid -> if (current.status.holdsMoney) {
                    if (!exists("SELECT 1 FROM savings_entries WHERE goal_id = ? AND kind = 'paid' AND removed_at IS NULL", id)) {
                        throw badRequest("Mark a purchase as paid from this goal first.")
                    }
                    update("UPDATE savings_goals SET status = 'paid' WHERE id = ?", id)
                }
                // Reopen a completed goal, or undo "Release it" on a paid one.
                GoalStatus.Active -> when (current.status) {
                    GoalStatus.Completed, GoalStatus.Paid -> reopen(id, today)
                    GoalStatus.Active, GoalStatus.Reached -> {}
                }
                else -> {}
            }
            // A new goal amount can reach the goal, or move a reached goal back to saving.
            settleStatus(id, today)
            job.runGoal(this, id)
            goal(id)
        }
    }

    /**
     * Repeating deposits into [accountId] (posted, the last [PaycheckDetector.LOOKBACK_DAYS] days), grouped by payer, the
     * one paid most recently first, each with its last few deposits. 404 for someone else's account, 400 for one that
     * can't hold a goal (hidden, or not checking/savings).
     */
    suspend fun paycheckCandidates(userId: UUID, accountId: UUID, zone: ZoneId): List<PaycheckCandidateDto> = db.tx {
        requireGoalAccount(userId, accountId, missing = { notFound("Account") })
        PaycheckDetector.candidates(deposits(accountId, clock.today(zone))).map { p ->
            PaycheckCandidateDto(
                payer = p.key,
                name = p.name,
                cadenceDays = p.cadenceDays,
                recent = p.deposits.take(PaycheckDetector.RECENT).map { PaycheckDepositDto(it.date.toString(), it.amountCents) },
            )
        }
    }

    /**
     * The schedule and auto-increase part of an edit. What resets (start, count, next increase) is decided by the shared
     * [GoalMath.scheduleEdit], the same rule the apps' optimistic copy uses.
     */
    private fun Tx.applyScheduleEdit(
        id: UUID, current: Locked, req: UpdateGoalRequest, plan: IncreasePlan?, accountId: UUID?, accountChanged: Boolean, today: LocalDate,
    ) {
        val schedule = req.schedule ?: current.schedule
        if (schedule == DAY_OF_MONTH && (req.paycheckPayer != null || req.paycheckEvery != null)) {
            throw badRequest("paycheckPayer and paycheckEvery need schedule = $PAYCHECK")
        }
        val payerKey = if (schedule == PAYCHECK) req.paycheckPayer ?: current.payer ?: throw badRequest("Pick a paycheck.") else null
        val every = if (schedule == PAYCHECK) req.paycheckEvery ?: current.every else 1
        val increaseMonths = when {
            req.autoIncrease == null -> current.increaseEveryMonths
            else -> plan?.everyMonths
        }
        val edit = GoalMath.scheduleEdit(
            ScheduleSide(current.payer.takeIf { current.schedule == PAYCHECK }, current.every, current.increaseEveryMonths),
            ScheduleSide(payerKey, every, increaseMonths),
            accountChanged,
        )
        when {
            payerKey == null -> if (current.schedule == PAYCHECK) {
                update(
                    """UPDATE savings_goals SET schedule = 'day_of_month', paycheck_payer = NULL, paycheck_payer_name = NULL, paycheck_every = 1,
                       paychecks_counted = 0, paycheck_last_on = NULL, paycheck_cadence_days = NULL WHERE id = ?""",
                    id,
                )
            }
            else -> {
                if (edit.restart) {
                    val payer = requirePayer(accountId ?: throw badRequest("Pick an account first."), payerKey, today)
                    update(
                        """UPDATE savings_goals SET schedule = 'paycheck', paycheck_payer = ?, paycheck_payer_name = ?, paycheck_last_on = ?,
                           paycheck_cadence_days = ? WHERE id = ?""",
                        payer.key, payer.name, payer.deposits.firstOrNull()?.date, payer.cadenceDays, id,
                    )
                }
                update("UPDATE savings_goals SET paycheck_every = ? WHERE id = ?", every, id)
            }
        }
        if (edit.restart) update("UPDATE savings_goals SET schedule_start = greatest(schedule_start, ?) WHERE id = ?", today, id)
        if (edit.resetCount) update("UPDATE savings_goals SET paychecks_counted = 0 WHERE id = ?", id)
        if (req.autoIncrease == null) return
        when {
            plan == null -> update(
                """UPDATE savings_goals SET increase_kind = NULL, increase_value = NULL, increase_every_months = NULL,
                   next_increase_on = NULL, increase_anchor = NULL WHERE id = ?""",
                id,
            )
            edit.moveIncrease -> {
                val first = GoalMath.startIncrease(plan, today.toKotlinLocalDate())
                update(
                    """UPDATE savings_goals SET increase_kind = ?, increase_value = ?, increase_every_months = ?, next_increase_on = ?,
                       increase_anchor = ? WHERE id = ?""",
                    plan.kind.wire, plan.value, plan.everyMonths, first.nextOn.toJavaLocalDate(), first.anchor.toJavaLocalDate(), id,
                )
            }
            else -> update("UPDATE savings_goals SET increase_kind = ?, increase_value = ? WHERE id = ?", plan.kind.wire, plan.value, id)
        }
    }

    /** The payer [key]'s deposits into [accountId], or 400 when it has none there. */
    private fun Tx.requirePayer(accountId: UUID, key: String, today: LocalDate): PaycheckDetector.Payer =
        payer(accountId, key, today) ?: throw badRequest("Pick a paycheck that's deposited into this account.")

    private fun checkEvery(n: Int) {
        if (!GoalMath.isValidPaycheckEvery(n)) throw badRequest("paycheckEvery must be 1–${GoalMath.PAYCHECK_EVERY_MAX}")
    }

    private fun checkPlan(dto: AutoIncreaseDto): IncreasePlan {
        val kind = IncreaseKind.parse(dto.kind) ?: throw badRequest("autoIncrease.kind must be percent, amount or off")
        val plan = IncreasePlan(kind, dto.value, dto.everyMonths)
        if (plan.everyMonths !in 1..GoalMath.INCREASE_MONTHS_MAX) throw badRequest("Increase every 1 to ${GoalMath.INCREASE_MONTHS_MAX} months.")
        if (!GoalMath.isValidIncrease(plan)) {
            throw badRequest(if (kind == IncreaseKind.Percent) "Increase by more than 0% and up to 100%." else "Increase by more than \$0.")
        }
        return plan
    }

    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        update("DELETE FROM savings_goals WHERE id = ?", id)
    }

    /** The ledger, newest first, without removed entries. */
    suspend fun entries(userId: UUID, id: UUID): List<SavingsEntryDto> = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        query(
            "SELECT $ENTRY_COLUMNS FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL ORDER BY on_date DESC, created_at DESC, id DESC",
            id,
        ) { it.entryDto() }
    }

    /** Add money (one_time, allowed past the goal) or take money out (withdrawal, never below $0 saved). */
    suspend fun addEntry(userId: UUID, id: UUID, zone: ZoneId, req: AddEntryRequest): GoalEntryResult {
        val kind = when (req.kind) {
            EntryKind.OneTime.wire -> EntryKind.OneTime
            EntryKind.Withdrawal.wire -> EntryKind.Withdrawal
            else -> throw badRequest("kind must be one_time or withdrawal")
        }
        checkAmount(req.amountCents, "Amount")
        val note = req.note?.trim()?.takeIf { it.isNotEmpty() }
        if (note != null && note.length > GoalMath.NOTE_MAX) throw badRequest("Notes can be up to ${GoalMath.NOTE_MAX} characters")
        val today = clock.today(zone)
        return db.tx {
            val g = requireOpen(lockGoal(userId, id))
            if (kind == EntryKind.Withdrawal && !GoalMath.canWithdraw(Money(req.amountCents), Money(g.savedCents))) {
                throw badRequest("You can take out up to ${Money(g.savedCents).formatShort()}.")
            }
            val signed = if (kind == EntryKind.Withdrawal) -req.amountCents else req.amountCents
            val entry = one(
                "INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, note) VALUES (?, ?, ?, ?, ?) RETURNING $ENTRY_COLUMNS",
                id, kind.wire, signed, today, note,
            ) { it.entryDto() }!!
            settleStatus(id, today)
            GoalEntryResult(goal(id), entry)
        }
    }

    /** "Remove this entry". Refused when it would leave less than $0 saved (remove the later take-outs first). */
    suspend fun removeEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): SavingsGoalDto = db.tx {
        val g = requireOpen(lockGoal(userId, goalId))
        val amount = one("SELECT amount_cents FROM savings_entries WHERE id = ? AND goal_id = ? AND removed_at IS NULL", entryId, goalId) {
            it.getLong("amount_cents")
        } ?: throw notFound("Entry")
        if (g.savedCents - amount < 0) throw badRequest("Remove the later take-outs first: saved can't go below \$0.")
        update("UPDATE savings_entries SET removed_at = now() WHERE id = ?", entryId)
        settleStatus(goalId, clock.today(zone))
        goal(goalId)
    }

    /** Undo "Remove this entry": the entry comes back as it was. */
    suspend fun restoreEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): GoalEntryResult = db.tx {
        val g = requireOpen(lockGoal(userId, goalId))
        data class Removed(val amount: Long, val orphaned: Boolean, val paycheckGone: Boolean)
        val (amount, orphaned, paycheckGone) = one(
            """SELECT e.amount_cents, e.kind = 'paid' AND e.transaction_id IS NULL AS orphaned,
                      e.from_paycheck AND NOT EXISTS (SELECT 1 FROM savings_paychecks p WHERE p.goal_id = e.goal_id AND p.transaction_id::text = e.period_key) AS paycheck_gone
               FROM savings_entries e WHERE e.id = ? AND e.goal_id = ? AND e.removed_at IS NOT NULL""",
            entryId, goalId,
        ) { Removed(it.getLong("amount_cents"), it.getBoolean("orphaned"), it.getBoolean("paycheck_gone")) } ?: throw notFound("Entry")
        // Its purchase is gone (removed by the bank): there's nothing to pay for any more.
        if (orphaned) throw conflict("That purchase is no longer in your transactions.", "purchase_removed")
        // Its paycheck is gone (removed by the bank; one re-sent under a new id counts on its own).
        if (paycheckGone) throw conflict("That paycheck is no longer in your transactions.", "paycheck_removed")
        if (g.savedCents + amount < 0) throw badRequest("Saved can't go below \$0.")
        val entry = try {
            one("UPDATE savings_entries SET removed_at = NULL WHERE id = ? RETURNING $ENTRY_COLUMNS", entryId) { it.entryDto() }!!
        } catch (e: PSQLException) {
            // A purchase paid from a goal again after this entry was removed (phase 3): it can't count twice.
            if (e.sqlState == "23505") throw conflict("That purchase is already paid from a goal.", "already_paid") else throw e
        }
        settleStatus(goalId, clock.today(zone))
        GoalEntryResult(goal(goalId), entry)
    }

    /**
     * "Paid from savings": [transactionId] is paid from [goalId]. Writes a `paid` entry of −min(purchase, saved),
     * linked to the purchase, which leaves the purchase out of budgets and spending in full ([SPENDING_TRANSACTIONS]).
     * A goal left with nothing becomes `paid` (closed). With money left, a goal still saving keeps saving; a
     * reached one is `kept` (stays reached below its target, saving nothing more) and the app asks whether to keep it
     * or release it (PATCH status=paid).
     *
     * Edge cases: pending purchases can be paid (the link moves to the posted one, see SyncService; the amount
     * taken stays what it was). Split purchases can be paid: the whole purchase leaves budgets, every line included.
     * Refused with 400: income/refunds (amount ≤ 0) and excluded rows (card payments, transfers: never in budgets),
     * and a goal with nothing saved. 409 `already_paid` when the purchase is already paid from a goal, 409
     * `goal_closed` when the goal is paid or completed. 404 for someone else's (or a hidden account's) purchase or goal.
     */
    suspend fun payFromGoal(userId: UUID, transactionId: UUID, goalId: UUID, zone: ZoneId): PaidFromGoalResult = db.tx {
        val txn = one("SELECT t.* FROM $VISIBLE_TRANSACTIONS t WHERE t.id = ? AND t.user_id = ?", transactionId, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        val g = lockGoal(userId, goalId)
        if (txn.amountCents <= 0 || txn.excluded) throw badRequest("Only purchases can be paid from savings.")
        if (paidEntry(transactionId) != null) throw conflict("That purchase is already paid from a goal.", "already_paid")
        requireOpen(g)
        if (g.savedCents <= 0) throw badRequest("Nothing is set aside in this goal yet.")
        val amount = GoalMath.paidAmount(Money(txn.amountCents), Money(g.savedCents)).cents
        try {
            update(
                "INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, transaction_id, note) VALUES (?, 'paid', ?, ?, ?, ?)",
                goalId, -amount, txn.date, transactionId, txn.merchant.take(GoalMath.NOTE_MAX),
            )
        } catch (e: PSQLException) {
            when (e.sqlState) {
                "23505" -> throw conflict("That purchase is already paid from a goal.", "already_paid")
                "23503" -> throw notFound("Transaction") // deleted by a sync meanwhile
                else -> throw e
            }
        }
        if (g.savedCents == amount) {
            update("UPDATE savings_goals SET status = 'paid', updated_at = now() WHERE id = ?", goalId)
        } else if (g.status == GoalStatus.Reached) {
            // A reached goal keeps what's left and stays reached (saves nothing more) until the app's "Take $150 out".
            update("UPDATE savings_goals SET kept = true, updated_at = now() WHERE id = ?", goalId)
        } else {
            settleStatus(goalId, clock.today(zone))
        }
        PaidFromGoalResult(toDtos(listOf(txn)).single(), goal(goalId))
    }

    /**
     * Undo "Paid from savings": the `paid` entry is removed (soft, so the goal's history can restore it), the
     * purchase counts in budgets again, and the goal re-settles: a `paid` goal reopens (Reached when met, else
     * saving again from today); an active/reached one may become Reached; a completed one stays completed
     * (its money is released either way). 404 when the purchase isn't the person's or isn't paid from a goal.
     */
    suspend fun unpayFromGoal(userId: UUID, transactionId: UUID, zone: ZoneId): PaidFromGoalResult = db.tx {
        val txn = one("SELECT t.* FROM $VISIBLE_TRANSACTIONS t WHERE t.id = ? AND t.user_id = ?", transactionId, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        val (entryId, goalId) = paidEntry(transactionId) ?: throw notFound("Paid from savings")
        lockGoal(userId, goalId)
        // Two undos at once: only one removes the entry; the other finds nothing to undo.
        if (update("UPDATE savings_entries SET removed_at = now() WHERE id = ? AND removed_at IS NULL", entryId) == 0) {
            throw notFound("Paid from savings")
        }
        resettleAfterUnpay(goalId, clock.today(zone))
        PaidFromGoalResult(toDtos(listOf(txn)).single(), goal(goalId))
    }

    /** The purchase's `paid` entry (id, goal id), if it's paid from a goal. */
    private fun Tx.paidEntry(transactionId: UUID): Pair<UUID, UUID>? =
        one("SELECT id, goal_id FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL", transactionId) {
            it.uuid("id") to it.uuid("goal_id")
        }

    private fun Tx.goal(id: UUID): SavingsGoalDto =
        one("SELECT $GOAL_COLUMNS FROM savings_goals g WHERE g.id = ?", id) { it.goalDto() } ?: throw notFound("Goal")

    private data class Locked(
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
    private fun Tx.lockGoal(userId: UUID, id: UUID): Locked =
        one(
            """SELECT g.status, g.account_id, g.schedule, g.paycheck_payer, g.paycheck_every, g.increase_every_months, g.contribution_cents,
                      g.auto_save, g.paused, $SAVED_SQL AS saved_cents
               FROM savings_goals g WHERE g.id = ? AND g.user_id = ? FOR UPDATE OF g""",
            id, userId,
        ) {
            Locked(
                GoalStatus.fromWire(it.getString("status")), it.uuidOrNull("account_id"), it.getLong("saved_cents"),
                it.getLong("contribution_cents"), it.getBoolean("auto_save"), it.getBoolean("paused"), it.getString("schedule"), it.getString("paycheck_payer"), it.getInt("paycheck_every"), it.getObject("increase_every_months") as Int?,
            )
        } ?: throw notFound("Goal")

    /** A completed (or paid) goal's ledger is closed: reopen it first. */
    private fun requireOpen(g: Locked): Locked {
        if (!g.status.holdsMoney) throw conflict("This goal is complete. Reopen it to change its history.", "goal_closed")
        return g
    }

    private fun Tx.reopen(id: UUID, today: LocalDate) = reopenGoal(id, today)

    /** The money sits in one of the person's shown checking or savings accounts. [missing]: the error for an unknown one. */
    private fun Tx.requireGoalAccount(userId: UUID, accountId: UUID, missing: () -> Exception = { badRequest("Unknown account in accountId") }) {
        val ok = one("SELECT type, shown FROM accounts WHERE id = ? AND user_id = ?", accountId, userId) {
            it.getString("type") == "depository" && it.getBoolean("shown")
        } ?: throw missing()
        if (!ok) throw badRequest("Pick a checking or savings account.")
    }

    private fun cleanName(raw: String): String {
        val n = normalizeName(raw)
        if (n.isEmpty() || n.length > GoalMath.NAME_MAX) throw badRequest("Goal name must be 1–${GoalMath.NAME_MAX} characters")
        return n
    }

    /** Auto save off: nothing is set aside on its own, so no paycheck schedule or auto increase. */
    private fun requireNothingAutomatic(schedule: String?, plan: IncreasePlan?) {
        if (schedule == PAYCHECK || plan != null) throw badRequest("Turn on Auto save to save from paychecks or increase automatically.")
    }

    private fun checkAmount(cents: Long, what: String) {
        if (cents <= 0) throw badRequest("$what must be more than \$0")
        if (cents > GoalMath.MAX_CENTS) throw badRequest("$what is too large")
    }

    private fun checkSchedule(schedule: String, day: Int) {
        if (schedule != DAY_OF_MONTH && schedule != PAYCHECK) throw badRequest("schedule must be $DAY_OF_MONTH or $PAYCHECK")
        if (!GoalMath.isValidDay(day)) throw badRequest("scheduleDay must be 1–28, or 31 for the last day")
    }
}

internal fun Tx.savedCents(goalId: UUID): Long =
    one("SELECT coalesce(sum(amount_cents), 0) AS s FROM savings_entries WHERE goal_id = ? AND removed_at IS NULL", goalId) { it.getLong("s") } ?: 0

/**
 * Re-decides Active/Reached after the saved amount or the goal changed (shared [GoalMath.statusFor]).
 * A goal that goes back to saving restarts its schedule from [today], so missed months aren't caught up.
 */
internal fun Tx.settleStatus(goalId: UUID, today: LocalDate) {
    data class Row(val status: GoalStatus, val goal: Long, val kept: Boolean)
    val (status, goal, kept) = one("SELECT status, goal_cents, kept FROM savings_goals WHERE id = ?", goalId) {
        Row(GoalStatus.fromWire(it.getString("status")), it.getLong("goal_cents"), it.getBoolean("kept"))
    } ?: return
    val saved = Money(savedCents(goalId))
    val next = GoalMath.statusFor(status, saved, Money(goal), kept)
    if (kept && !GoalMath.staysKept(next, saved, Money(goal))) update("UPDATE savings_goals SET kept = false WHERE id = ?", goalId)
    when {
        next == status -> {}
        next == GoalStatus.Active ->
            update("UPDATE savings_goals SET status = 'active', schedule_start = ?, updated_at = now() WHERE id = ?", today, goalId)
        else -> update("UPDATE savings_goals SET status = ?, updated_at = now() WHERE id = ?", next.wire, goalId)
    }
}

/** Reopen a completed or paid goal: Reached when it's met, else saving again from [today] (missed months aren't caught up). */
internal fun Tx.reopenGoal(id: UUID, today: LocalDate) {
    update("UPDATE savings_goals SET status = 'reached', kept = false WHERE id = ?", id)
    settleStatus(id, today)
}

/**
 * After a `paid` entry came off [goalId] (undo, or its purchase went away): a `paid` goal reopens, an active or
 * reached one re-settles, a completed one stays completed (its money is released either way).
 */
internal fun Tx.resettleAfterUnpay(goalId: UUID, today: LocalDate) {
    val status = one("SELECT status FROM savings_goals WHERE id = ?", goalId) { GoalStatus.fromWire(it.getString("status")) } ?: return
    when (status) {
        GoalStatus.Paid -> reopenGoal(goalId, today)
        GoalStatus.Active, GoalStatus.Reached -> settleStatus(goalId, today)
        GoalStatus.Completed -> {}
    }
}

/** Locks [goalIds] in id order (the order every multi-goal write uses, so two never deadlock). */
internal fun Tx.lockGoals(goalIds: Collection<UUID>) {
    if (goalIds.isEmpty()) return
    query("SELECT id FROM savings_goals WHERE id = ANY(?) ORDER BY id FOR UPDATE", uuids(goalIds)) { it.uuid("id") }
}

/**
 * The bank removed these purchases (a dropped hold, a deleted transaction) or their bank was unlinked: their
 * "Paid from savings" is undone like DELETE /paid-from-goal, so the goals get the money back. Call before deleting.
 */
internal fun Tx.releasePaid(transactionIds: Collection<UUID>, today: LocalDate) {
    if (transactionIds.isEmpty()) return
    val ids = uuids(transactionIds)
    val goals = query(
        "SELECT DISTINCT goal_id FROM savings_entries WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL", ids,
    ) { it.uuid("goal_id") }
    if (goals.isEmpty()) return
    lockGoals(goals)
    update("UPDATE savings_entries SET removed_at = now() WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL", ids)
    goals.sorted().forEach { resettleAfterUnpay(it, today) }
}

/**
 * A purchase paid from savings now costs [amountCents] (a pending charge posted for less, or the bank changed it):
 * the goal gives at most that, and gets the difference back. Nothing left to pay (≤ 0): the payment is undone.
 * Money that comes back to a paid or completed goal stays released (their status doesn't change).
 */
internal fun Tx.fitPaidToAmount(transactionId: UUID, amountCents: Long, today: LocalDate) {
    if (amountCents <= 0) return releasePaid(listOf(transactionId), today)
    val goalId = one(
        "SELECT goal_id FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL AND amount_cents < ?",
        transactionId, -amountCents,
    ) { it.uuid("goal_id") } ?: return
    lockGoals(listOf(goalId))
    update(
        "UPDATE savings_entries SET amount_cents = ? WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL AND amount_cents < ?",
        -amountCents, transactionId, -amountCents,
    )
    settleStatus(goalId, today)
}

/**
 * A paused goal (its account was hidden or its bank removed) saves again from [today]: the months it was
 * paused aren't caught up. Call when a goal gets a usable account back (a new account picked, or its
 * account shown again). Only active goals; reached/completed ones restart through [settleStatus] / reopen.
 */
internal fun Tx.resumeSaving(goalIds: Collection<UUID>, today: LocalDate) {
    if (goalIds.isEmpty()) return
    update(
        "UPDATE savings_goals SET schedule_start = greatest(schedule_start, ?), updated_at = now() WHERE id = ANY(?) AND status = 'active'",
        today, uuids(goalIds),
    )
}

/** "Today" in [userId]'s stored time zone (UTC until a client has sent one). */
internal fun Tx.userToday(userId: UUID, clock: Clock): LocalDate {
    val zone = one("SELECT time_zone FROM users WHERE id = ?", userId) { it.getString("time_zone") }
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
    return clock.today(zone)
}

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
