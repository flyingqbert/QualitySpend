package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.GoalPreviewRequest
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.PaycheckCandidateDto
import com.qualityspend.shared.api.PaycheckDepositDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.goalPreviewDto
import com.qualityspend.shared.model.ScheduleSide
import com.qualityspend.toUuidOr400
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.datetime.LocalDate as KLocalDate

/**
 * Savings goals and their ledgers. Money is set aside on paper only. A goal's saved amount is the sum
 * of its entries that aren't removed; monthly contributions come only from [SavingsJob].
 */
class SavingsService(private val db: Db, private val job: SavingsJob, private val clock: Clock = Clock.systemUTC()) {
    private val ledger = GoalLedger(db, clock)

    /** Every goal, with its derived values as of today in [zone]. */
    suspend fun list(userId: UUID, zone: ZoneId): List<SavingsGoalDto> = db.tx {
        goalsOf(userId, clock.today(zone))
    }

    suspend fun create(userId: UUID, zone: ZoneId, req: CreateGoalRequest): SavingsGoalDto {
        val name = cleanGoalName(req.name)
        checkAmount(req.goalCents, "Goal amount", "goalCents")
        if (req.autoSave) checkAmount(req.contributionCents, "The amount to set aside", "contributionCents")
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
            loadGoal(id, today)
        }
    }

    suspend fun update(userId: UUID, id: UUID, zone: ZoneId, req: UpdateGoalRequest): SavingsGoalDto {
        val name = req.name?.let(::cleanGoalName)
        req.goalCents?.let { checkAmount(it, "Goal amount", "goalCents") }
        req.contributionCents?.let { checkAmount(it, "The amount to set aside", "contributionCents") }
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
                    GoalStatus.Completed, GoalStatus.Paid -> reopenGoal(id, today)
                    GoalStatus.Active, GoalStatus.Reached -> {}
                }
                else -> {}
            }
            // A new goal amount can reach the goal, or move a reached goal back to saving.
            settleStatus(id, today)
            job.runGoal(this, id)
            loadGoal(id, today)
        }
    }

    /**
     * POST /v1/goals/preview: the goal editor's draft as the writes would take it (validated the same way), worked out
     * with the shared goal math ([goalPreviewDto]: next contribution, projection, increase) as of today in [zone].
     * Read-only (a READ ONLY transaction, never committed). A [GoalPreviewRequest.goalId] or a new account that isn't
     * the caller's is a 404.
     */
    suspend fun preview(userId: UUID, zone: ZoneId, req: GoalPreviewRequest): SavingsGoalDto {
        checkAmount(req.goalCents, "Goal amount", "goalCents")
        if (req.autoSave) checkAmount(req.contributionCents, "The amount to set aside", "contributionCents")
        checkSchedule(req.schedule, req.scheduleDay)
        if (req.schedule == PAYCHECK) checkEvery(req.paycheckEvery)
        if (req.paycheckPayer?.isBlank() == true) throw badRequest("Pick a paycheck.")
        val plan = req.autoIncrease?.takeIf { it.kind != INCREASE_OFF }?.let(::checkPlan)
        if (!req.autoSave) requireNothingAutomatic(req.schedule, plan)
        val goalId = req.goalId?.toUuidOr400("goalId")
        val accountId = req.accountId?.toUuidOr400("accountId")
        val today = clock.today(zone)
        return db.readTx {
            val existing = goalId?.let { requireOwned(Owned.GOAL, it, userId); loadGoal(it, today = null) }
            val currentAccount = existing?.accountId?.let(UUID::fromString)
            if (existing == null && accountId == null) throw badRequest("Pick an account.", field = "accountId")
            // As on PATCH, only a new account is checked (keeping a since-hidden one is allowed: saving just pauses).
            if (accountId != null && accountId != currentAccount) requireGoalAccount(userId, accountId, missing = { notFound("Account") })
            val account = accountId ?: currentAccount
            val paycheck = if (req.autoSave && req.schedule == PAYCHECK) {
                val current = existing?.paycheck?.takeIf { existing.schedule == PAYCHECK }
                val payerKey = req.paycheckPayer ?: current?.payer ?: throw badRequest("Pick a paycheck.")
                if (current != null && current.payer == payerKey && account == currentAccount) {
                    PaycheckSchedule(current.payer, current.payerName, req.paycheckEvery, current.counted, current.lastOn?.let(KLocalDate::parse), current.cadenceDays)
                } else {
                    val payer = requirePayer(account ?: throw badRequest("Pick an account first."), payerKey, today)
                    PaycheckSchedule(payer.key, payer.name, req.paycheckEvery, 0, payer.deposits.firstOrNull()?.date?.toKotlinLocalDate(), payer.cadenceDays)
                }
            } else {
                null
            }
            val draft = GoalDraft(
                name = existing?.name ?: "", goal = Money(req.goalCents), accountId = accountId?.toString(),
                contribution = Money(if (req.autoSave) req.contributionCents else 0), scheduleDay = req.scheduleDay,
                paycheck = paycheck, increase = plan, autoSave = req.autoSave,
            )
            val canHold = account != null && exists("SELECT 1 FROM accounts a WHERE a.id = ? AND ${canHoldGoalSql("a")}", account)
            goalPreviewDto(existing, draft, today.toKotlinLocalDate(), canHold)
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
        id: UUID, current: LockedGoal, req: UpdateGoalRequest, plan: IncreasePlan?, accountId: UUID?, accountChanged: Boolean, today: LocalDate,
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

    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.GOAL, id, userId)
        update("DELETE FROM savings_goals WHERE id = ?", id)
    }

    // The ledger and "Paid from savings" (GoalLedger.kt).

    /** The ledger, newest first, without removed entries. */
    suspend fun entries(userId: UUID, id: UUID, limit: Int = ENTRIES_PAGE, cursor: String? = null): SavingsEntryPage =
        ledger.entries(userId, id, limit, cursor)

    /** Add money (one_time, allowed past the goal) or take money out (withdrawal, never below $0 saved). */
    suspend fun addEntry(userId: UUID, id: UUID, zone: ZoneId, req: AddEntryRequest): GoalEntryResult = ledger.addEntry(userId, id, zone, req)

    /** "Remove this entry". */
    suspend fun removeEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): SavingsGoalDto =
        ledger.removeEntry(userId, goalId, entryId, zone)

    /** Undo "Remove this entry". */
    suspend fun restoreEntry(userId: UUID, goalId: UUID, entryId: UUID, zone: ZoneId): GoalEntryResult =
        ledger.restoreEntry(userId, goalId, entryId, zone)

    /** "Paid from savings" on a purchase ([GoalLedger.payFromGoal]). */
    suspend fun payFromGoal(userId: UUID, transactionId: UUID, goalId: UUID, zone: ZoneId): PaidFromGoalResult =
        ledger.payFromGoal(userId, transactionId, goalId, zone)

    /** Undo "Paid from savings" ([GoalLedger.unpayFromGoal]). */
    suspend fun unpayFromGoal(userId: UUID, transactionId: UUID, zone: ZoneId): PaidFromGoalResult =
        ledger.unpayFromGoal(userId, transactionId, zone)
}
