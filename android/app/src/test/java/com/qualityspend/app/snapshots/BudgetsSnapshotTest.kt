package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.budgets.ColorsInfoSheet
import com.qualityspend.app.feature.budgets.BudgetEditScreen
import com.qualityspend.app.feature.budgets.BudgetsScreen
import com.qualityspend.app.feature.budgets.BudgetsUiState
import com.qualityspend.app.feature.budgets.previewBudgetEditState
import com.qualityspend.app.feature.budgets.previewBudgetsState
import com.qualityspend.app.feature.budgets.budgetsUiState
import com.qualityspend.app.feature.goals.previewGoalsState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GROCERIES
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import org.junit.Rule
import org.junit.Test

/** m-budgets + m-budget-edit. */
class BudgetsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun budgets() {
        for (look in Look.entries) paparazzi.snap("budgets", look) { BudgetsScreen(previewBudgetsState(), {}, {}, {}, {}, goals = previewGoalsState()) }
    }

    /** Total budget over: warning fill plus "Over by $12.00" with its icon (Dining out raised by $627.63). */
    @Test fun budgetsOver() {
        val month = edited { if (it.categoryId == CAT_DINING) it.spend(it.spent.cents + 62763) else it }
        for (look in Look.entries) paparazzi.snap("budgets_over", look) { BudgetsScreen(state(month), {}, {}, {}, {}) }
    }

    /** The 1st of the month: no spending bar, the Total budget card at "$0.00 of $2,800 · 0%". */
    @Test fun budgetsNothingSpent() {
        val month = edited { it.spend(0) }.copy(totalSpent = Money.ZERO, uncategorized = Money.ZERO)
        for (look in Look.entries) paparazzi.snap("budgets_nothing_spent", look) { BudgetsScreen(state(month, uncategorized = 0), {}, {}, {}, {}) }
    }

    /** No budgets: the card is hidden and the subtitle is only days left. */
    @Test fun budgetsNoBudgets() {
        val month = edited { it.copy(budget = null, remaining = null) }.copy(totalBudget = Money.ZERO)
        for (look in Look.entries) paparazzi.snap("budgets_no_budgets", look) { BudgetsScreen(state(month), {}, {}, {}, {}) }
    }

    /** One budget with a long name, and spending in categories without one: the caption names it, adds the suffix and wraps. */
    @Test fun budgetsOneBudgetLongName() {
        val month = edited {
            if (it.categoryId == CAT_GROCERIES) it.copy(categoryName = "Groceries, household basics & 100% of the Costco runs")
            else it.copy(budget = null, remaining = null)
        }.let { m -> m.copy(totalBudget = m.lines.first { it.categoryId == CAT_GROCERIES }.budget!!) }
        for (look in Look.entries) paparazzi.snap("budgets_one_budget_long_name", look) { BudgetsScreen(state(month), {}, {}, {}, {}) }
    }

    /** "Only categories with budgets" on: the bar, headline and caption count budgeted categories only. */
    @Test fun budgetsBudgetedOnly() {
        for (look in Look.entries) paparazzi.snap("budgets_budgeted_only", look) {
            BudgetsScreen(previewBudgetsState().copy(budgetedOnly = true), {}, {}, {}, {})
        }
    }

    /** Switch on with nothing spent in budgeted categories: a muted line in place of the bar; the switch stays. */
    @Test fun budgetsBudgetedOnlyEmpty() {
        // Groceries has no budget but spent; every budgeted category is at $0.
        val month = edited { if (it.categoryId == CAT_GROCERIES) it.copy(budget = null, remaining = null) else it.spend(0) }
            .let { m -> m.copy(totalBudget = Money(m.lines.sumOf { it.budget?.cents ?: 0 })) }
        for (look in Look.entries) paparazzi.snap("budgets_budgeted_only_empty", look) { BudgetsScreen(state(month).copy(budgetedOnly = true), {}, {}, {}, {}) }
    }

    private val data = FakeQualitySpendData()
    private fun edited(f: (BudgetLine) -> BudgetLine): BudgetMonth {
        val lines = data.budget.lines.map(f)
        val delta = lines.sumOf { it.spent.cents } - data.budget.lines.sumOf { it.spent.cents }
        return data.budget.copy(lines = lines, totalSpent = Money(data.budget.totalSpent.cents + delta))
    }
    private fun BudgetLine.spend(cents: Long) = copy(spent = Money(cents), remaining = budget?.let { Money(it.cents + carryIn.cents - cents) })
    private fun state(month: BudgetMonth, uncategorized: Int? = data.transactions.count { it.isUncategorized }) =
        budgetsUiState(Loadable(month), data.month, data.today, uncategorized)

    /** Budgets › Saving: the set-aside summary, then the goals (no month switcher). */
    @Test fun saving() {
        for (look in Look.entries) paparazzi.snap("budgets_saving", look) {
            BudgetsScreen(previewBudgetsState().copy(view = com.qualityspend.app.feature.budgets.BudgetsView.Saving), {}, {}, {}, {}, goals = previewGoalsState())
        }
    }

    /** The chart card's info button: why colors stay put. */
    @Test fun colorsInfo() {
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) paparazzi.snap("budgets_colors_info", look) { SheetFrame { ColorsInfoSheet({}, asSheet = false) } }
    }

    @Test fun loading() = paparazzi.snap("budgets_loading") {
        BudgetsScreen(BudgetsUiState(monthTitle = "November 2026", prevTitle = "October 2026", nextTitle = "December 2026", loading = true), {}, {}, {}, {})
    }

    @Test fun edit() {
        for (look in Look.entries) paparazzi.snap("budget_edit", look) { BudgetEditScreen(previewBudgetEditState(), {}, {}) }
    }

    @Test fun editWithError() = paparazzi.snap("budget_edit_error") {
        val s = previewBudgetEditState()
        BudgetEditScreen(s.copy(rows = s.rows.mapIndexed { i, r -> if (i == 1) r.copy(amountText = "35O", error = true) else if (i == 2) r.copy(amountText = "") else r }), {}, {})
    }
}
