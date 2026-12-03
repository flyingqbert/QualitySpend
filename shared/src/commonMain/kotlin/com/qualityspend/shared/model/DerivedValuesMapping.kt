package com.qualityspend.shared.model

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BreakdownLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.GoalDerivedDto
import com.qualityspend.shared.api.NextContributionDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.breakdownAmounts
import com.qualityspend.shared.display.goalLines
import com.qualityspend.shared.display.localPercent
import com.qualityspend.shared.display.localSpendable
import com.qualityspend.shared.display.NextContribution
import com.qualityspend.shared.display.localDisplay
import com.qualityspend.shared.display.localNextContribution
import com.qualityspend.shared.display.localStatus
import com.qualityspend.shared.display.projectionText
import com.qualityspend.shared.display.scheduleText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

/*
 * The server's side of web/PLAN.md §9 gaps 3, 4 and 6–8: it fills the derived fields of a DTO with the same shared math the
 * apps fall back to (so the numbers can't drift), and the mappers read them back into the models' `figures`.
 */

/** `BudgetLineDto.status` values. */
internal val BudgetStatus.wire: String get() = when (this) {
    BudgetStatus.Under -> "under"
    BudgetStatus.Over -> "over"
    BudgetStatus.NoBudget -> "no_budget"
}

internal fun budgetStatusFromWire(s: String): BudgetStatus? = BudgetStatus.entries.firstOrNull { it.wire == s }

/** Server: Free to spend for [this] account (`spendableCents`, `freeToSpendCents`, `breakdown`) from the user's [goals]. */
fun AccountDto.withFreeToSpend(goals: List<SavingsGoalDto>): AccountDto {
    val account = copy(spendableCents = null, freeToSpendCents = null, breakdown = null).toDomain()
    val spendable = account.localSpendable
    val goalLines = account.goalLines(goals.map { it.toDomain() })
    return copy(
        spendableCents = spendable?.cents,
        freeToSpendCents = spendable?.let { it.cents - setAsideCents },
        breakdown = goalLines.takeIf { it.isNotEmpty() }?.let { account.breakdownAmounts(it) }?.map {
            BreakdownLineDto(it.role.wire, it.label, it.amount.cents, it.goalId)
        },
    )
}

/** The server's Free to spend as sent, for the account mapped from it; null when it sent none (or a kind this app doesn't know). */
internal fun AccountDto.freeToSpendFigures(account: Account): FreeToSpendFigures? {
    if (spendableCents == null && freeToSpendCents == null && breakdown == null) return null
    val lines = breakdown?.map { l ->
        BreakdownAmount(BreakdownRole.parse(l.kind) ?: return null, l.label, Money(l.amountCents), l.goalId)
    }
    return FreeToSpendFigures(
        type = account.type, balance = account.balance, available = account.available, setAside = account.setAside,
        spendable = spendableCents?.let(::Money), freeToSpend = freeToSpendCents?.let(::Money), breakdown = lines,
    )
}

/** Server: each line's `status` and `percent`, and the month's `spentInBudgetedCents`, `leftCents`, `percent`, `daysLeft` as of [today]. */
fun BudgetMonthDto.withFigures(today: LocalDate): BudgetMonthDto {
    val withLines = copy(
        lines = lines.map { dto ->
            val line = dto.copy(status = null, percent = null).toDomain()
            dto.copy(status = line.localStatus().wire, percent = line.localPercent())
        },
    )
    val month = withLines.copy(spentInBudgetedCents = null, leftCents = null, percent = null).toDomain()
    val spent = month.localSpentInBudgeted
    return withLines.copy(
        spentInBudgetedCents = spent.cents,
        leftCents = totalBudgetCents - spent.cents,
        percent = month.localPercent(),
        asOf = today.toString(),
        daysLeft = if (today.year == month.month.year && today.month == month.month.month) Formatters.daysLeft(month.month, today) else null,
    )
}

/** Server: the month's `billsTotalCents`, `withholdingTotalCents` and `leftCents`. */
fun BillMonthDto.withTotals(): BillMonthDto {
    val m = copy(billsTotalCents = null, withholdingTotalCents = null, leftCents = null).toDomain()
    return copy(billsTotalCents = m.localBillsTotal.cents, withholdingTotalCents = m.localWithholdingTotal.cents, leftCents = m.localLeft?.cents)
}

/** Server: a bill card's chart, with its average / high / low. */
fun List<BillPointDto>.toHistoryDto(): BillHistoryDto {
    val stats = map { it.toDomain() }.statsAmounts()
    return BillHistoryDto(this, stats?.average?.cents, stats?.high?.cents, stats?.low?.cents)
}

/**
 * Server: a goal's `derived` values as of [today] (the user's), from the same goal math and display the apps run.
 * [accountCanHold]: its account exists and can hold a goal (`canHoldGoalSql`), for paused-by-account.
 */
fun SavingsGoalDto.withDerived(today: LocalDate, accountCanHold: Boolean): SavingsGoalDto {
    val g = copy(derived = null).toDomain()
    val paused = g.isPaused(accountCanHold)
    val d = g.localDisplay(today, paused)
    val next = g.localNextContribution(today, paused)
    val saving = g.status == GoalStatus.Active && g.autoSave && !g.savingPaused && !paused
    val reach = if (saving) GoalMath.projectedReachDate(g, today) else null
    val increase = GoalMath.effectiveIncrease(g, today)
    return copy(
        derived = GoalDerivedDto(
            asOf = today.toString(),
            leftCents = g.left.cents,
            percent = d.percent,
            effectiveContributionCents = (increase?.first ?: g.contribution).cents,
            nextContribution = next?.let { NextContributionDto(it.date?.toString(), it.amount.cents, it.paychecksAway, it.text) },
            increaseNextOn = increase?.second?.nextOn?.toString(),
            projectedReachMonth = reach?.yearMonth?.toString(),
            projectionText = if (reach != null) g.projectionText(today) else null,
            pausedByAccount = paused,
            canPause = d.canPause,
            canWithdraw = d.canWithdraw,
            canPayFrom = d.canPayFrom,
            statusKey = d.statusKey.wire,
            statusText = d.statusText,
            scheduleText = if (g.autoSave) g.scheduleText(today) else null,
            progressText = d.progressLine,
            increaseText = d.increaseText,
        ),
    )
}

/** The server's derived values as sent, for [basis] (the goal mapped from the same DTO); null when it sent none or they don't parse. */
internal fun GoalDerivedDto.toFigures(basis: SavingsGoal): GoalFigures? = runCatching {
    val asOf = LocalDate.parse(asOf)
    GoalFigures(
        basis = basis,
        asOf = asOf,
        left = Money(leftCents),
        percent = percent,
        effectiveContribution = Money(effectiveContributionCents),
        next = nextContribution?.let { NextContribution(it.date?.let(LocalDate::parse), Money(it.amountCents), it.paychecksAway, asOf) },
        increaseNextOn = increaseNextOn?.let(LocalDate::parse),
        projectedReachMonth = projectedReachMonth?.let(YearMonth::parse),
        projectionText = projectionText,
        pausedByAccount = pausedByAccount,
        canPause = canPause,
        canWithdraw = canWithdraw,
        canPayFrom = canPayFrom,
        statusKey = GoalStatusKey.parse(statusKey) ?: return null,
        statusText = statusText,
        scheduleText = scheduleText,
        progressText = progressText,
        increaseText = increaseText,
    )
}.getOrNull()

/**
 * Server: POST /v1/goals/preview. [existing] edited by [draft] (or, without one, a new goal from [draft]) as the
 * apps' editor preview works it out ([edited] / [newGoal], the same rules as the writes), with its derived values as of
 * [today]. [accountCanHold]: the goal's account (after the edit) can hold a goal.
 */
fun goalPreviewDto(existing: SavingsGoalDto?, draft: GoalDraft, today: LocalDate, accountCanHold: Boolean): SavingsGoalDto {
    val goal = existing?.copy(derived = null)?.toDomain()?.edited(draft, today) ?: draft.newGoal(today, "preview")
    return goal.toDto().withDerived(today, accountCanHold)
}
