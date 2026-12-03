package com.qualityspend.shared.model

import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.NextContribution
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth

/*
 * Derived values the server computes (web/PLAN.md §1, §9 gaps 3, 6–8) with the same shared math the apps have, kept
 * with the numbers they were worked out from. A display function uses the server's value while the model still holds
 * exactly those numbers, and falls back to the same math on the device otherwise (a copy edited in place, the fakes,
 * an older server that doesn't send them).
 */

/** What a Free to spend breakdown line is. [wire] is the API value (`BreakdownLineDto.kind`). */
enum class BreakdownRole(val wire: String) {
    /** The bank's balance: the row's headline. */
    Balance("balance"),
    /** Only "available" is reported. */
    Available("available"),
    /** Balance − available: pending charges, taken off. */
    Pending("pending"),
    /** Available is higher than the balance: the bank's own difference, added. */
    Adjustment("adjustment"),
    /** A savings goal's money, taken off. */
    Goal("goal"),
    /** The server's set-aside total while goals aren't loaded (device only; the server names each goal). */
    SetAside("set_aside");

    /** Money that's set aside (adds up to the account's set-aside total). */
    val isSetAside: Boolean get() = this == Goal || this == SetAside

    companion object {
        fun parse(s: String): BreakdownRole? = entries.firstOrNull { it.wire == s }
    }
}

/** One breakdown line as numbers: [amount] is the line's size (never negative except a [BreakdownRole.Balance]/[BreakdownRole.Available]). */
data class BreakdownAmount(val role: BreakdownRole, val label: String, val amount: Money, val goalId: String? = null)

/** The server's Free to spend for an account, with the account numbers it came from. */
data class FreeToSpendFigures(
    val type: String,
    val balance: Money?,
    val available: Money?,
    val setAside: Money,
    val spendable: Money?,
    val freeToSpend: Money?,
    /** Null when nothing is set aside. */
    val breakdown: List<BreakdownAmount>?,
)

/** The server's status and percent for one budget line, with the line's numbers they came from. */
data class BudgetLineFigures(
    val budget: Money?,
    val carryIn: Money,
    val spent: Money,
    val remaining: Money?,
    val status: BudgetStatus,
    /** Uncapped; null without a budget. */
    val percent: Int?,
)

/** The server's month totals for Budgets / Overview, with the lines and total they came from. */
data class BudgetMonthFigures(
    val lines: List<BudgetLine>,
    val totalBudget: Money,
    val spentInBudgeted: Money,
    val left: Money,
    val percent: Int,
    /** The person's today the server counted [daysLeft] from. */
    val asOf: LocalDate?,
    /** Null outside [asOf]'s month. */
    val daysLeft: Int?,
)

/** The server's Bills totals, with the cards and balance they came from. */
data class BillMonthFigures(
    val cards: List<BillCard>,
    val balanceBefore: Money?,
    val billsTotal: Money,
    val withholdingTotal: Money,
    val left: Money?,
)

/** The chart sheet's numbers, over the months with an amount above $0. */
data class BillStatsAmounts(val average: Money, val high: Money, val low: Money)

/** What a goal's status line says, as a stable key a client can word itself. [wire] is `GoalDerivedDto.statusKey`. */
enum class GoalStatusKey(val wire: String) {
    /** Saving on its own: the line is the schedule ("$200 on the 1st"). */
    Schedule("schedule"),
    /** Active, but its account is missing or can't hold a goal: "Paused: pick an account". */
    NeedsAccount("needs_account"),
    /** "Auto save off". */
    AutoSaveOff("auto_save_off"),
    /** The person's "Pause saving": "Paused". */
    SavingPaused("saving_paused"),
    /** "Goal reached". */
    Reached("reached"),
    /** Reached, paid from and kept below its target: "Kept · not saving". */
    Kept("kept"),
    Paid("paid"),
    Completed("completed");

    companion object {
        fun parse(s: String): GoalStatusKey? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * The server's derived values for one goal as of [asOf], with the goal they came from ([basis], without figures). The
 * goal display uses them while the goal still equals [basis], it's still [asOf], and the accounts on screen (if loaded)
 * give the same [pausedByAccount]; otherwise it works them out with the same math.
 */
data class GoalFigures(
    val basis: SavingsGoal,
    val asOf: LocalDate,
    val left: Money,
    val percent: Int,
    val effectiveContribution: Money,
    val next: NextContribution?,
    val increaseNextOn: LocalDate?,
    val projectedReachMonth: YearMonth?,
    val projectionText: String?,
    val pausedByAccount: Boolean,
    val canPause: Boolean,
    val canWithdraw: Boolean,
    val canPayFrom: Boolean,
    val statusKey: GoalStatusKey,
    val statusText: String,
    val scheduleText: String?,
    val progressText: String,
    val increaseText: String?,
)
