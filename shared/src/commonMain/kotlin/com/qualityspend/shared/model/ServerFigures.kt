package com.qualityspend.shared.model

import com.qualityspend.shared.display.BudgetStatus
import kotlinx.datetime.LocalDate

/*
 * Derived values the server computes (web/PLAN.md §1, §9 gaps 6–8) with the same shared math the apps have, kept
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
