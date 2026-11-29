package com.qualityspend.service

import java.time.YearMonth

/**
 * Rollover, per category: when it's on, whatever is left at the end of a month (budget + carry-in − spent)
 * carries into the next month. Unused money adds to next month; overspending takes away from it.
 * A month with no budget carries nothing forward.
 */
object BudgetMath {

    /**
     * @param start the first month to count from (usually when the category was created)
     * @param target the month whose carry-in we want
     * @param budgetFor the budget for a month, or null for "No budget"
     * @param spentFor the amount spent in that category in a month
     */
    fun carryIn(
        rollover: Boolean,
        start: YearMonth,
        target: YearMonth,
        budgetFor: (YearMonth) -> Long?,
        spentFor: (YearMonth) -> Long,
    ): Long {
        if (!rollover || !start.isBefore(target)) return 0
        var carry = 0L
        var m = start
        while (m.isBefore(target)) {
            val budget = budgetFor(m)
            carry = if (budget == null) 0 else budget + carry - spentFor(m)
            m = m.plusMonths(1)
        }
        return carry
    }

    /** How far back rollover looks, so a very old category doesn't scan years of months. */
    const val MAX_ROLLOVER_MONTHS = 24L
}
