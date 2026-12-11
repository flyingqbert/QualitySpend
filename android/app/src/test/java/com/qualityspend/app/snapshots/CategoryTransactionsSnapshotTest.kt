package com.qualityspend.app.snapshots

import androidx.compose.runtime.Composable
import com.qualityspend.app.feature.budgets.CategoryTransactionsScreen
import com.qualityspend.app.feature.budgets.CategoryTransactionsUiState
import com.qualityspend.app.feature.budgets.previewCategoryTransactionsState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.CategoryMonthDisplay
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GROCERIES
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_HOUSEHOLD
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.prefs.SpendingGraph
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/** One category's month, opened from its Budgets row. */
class CategoryTransactionsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Composable private fun Screen(state: CategoryTransactionsUiState) = CategoryTransactionsScreen(state, {}, {}, {})

    private fun all(name: String, state: CategoryTransactionsUiState) {
        for (look in Look.entries) paparazzi.snap(name, look, if (look == Look.LargeFont) Phone.copy(screenHeight = 3400) else Phone) { Screen(state) }
    }

    /** Under budget, with a split purchase showing Household's part of it. */
    @Test fun splitPart() = all("category_split_part", previewCategoryTransactionsState(CAT_HOUSEHOLD))

    @Test fun overBudgetDaily() = all("category_over_daily", previewCategoryTransactionsState(CAT_DINING, local = CategoryTransactionsUiState(graph = SpendingGraph.Daily)))

    /** The gear stays, so the graph can come back. Rollover money is said under the budget. */
    @Test fun noGraphCarriedOver() {
        val b = FakeBackend()
        val state = previewCategoryTransactionsState(CAT_GROCERIES, backend = b, local = CategoryTransactionsUiState(graph = SpendingGraph.None))
        val budget = b.data.budget.copy(
            lines = b.data.budget.lines.map { if (it.categoryId == CAT_GROCERIES) it.copy(carryIn = Money(5_000), remaining = Money(90_000 + 5_000) - it.spent) else it },
        )
        all("category_no_graph_carried_over", state.copy(summary = CategoryMonthDisplay.summary(budget, CAT_GROCERIES, "Groceries", b.data.today)))
    }

    @Test fun trackOnly() {
        val b = FakeBackend()
        val budget = b.data.budget.copy(
            lines = listOf(BudgetLine(CAT_DINING, "Dining out", budget = null, carryIn = Money.ZERO, spent = Money(38_940), remaining = null, rollover = false)),
        )
        all("category_track_only", previewCategoryTransactionsState(CAT_DINING, backend = b).copy(summary = CategoryMonthDisplay.summary(budget, CAT_DINING, "Dining out", b.data.today)))
    }

    /** Nothing spent: no graph and no gear. */
    @Test fun futureMonth() = all("category_future_month", previewCategoryTransactionsState(CAT_DINING, month = YearMonth(2026, 12)))

    @Test fun loading() = all("category_loading", CategoryTransactionsUiState(categoryName = "Dining out", loading = true))

    @Test fun error() = all("category_error", CategoryTransactionsUiState(categoryName = "Dining out", error = AppError.Offline.readMessage))

    @Test fun staleError() = all("category_stale_error", previewCategoryTransactionsState(CAT_DINING).copy(staleError = AppError.Offline.readMessage))
}
