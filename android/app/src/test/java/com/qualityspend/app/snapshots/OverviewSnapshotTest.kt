package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.common.GraphPickerSheet
import com.qualityspend.app.feature.overview.MonthPickerSheet
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.app.feature.overview.RecentTransactionsSheet
import com.qualityspend.app.feature.overview.previewRecentState
import com.qualityspend.app.feature.overview.OverviewScreen
import com.qualityspend.app.feature.overview.OverviewUiState
import com.qualityspend.app.feature.overview.previewOverviewState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeQualitySpendData
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import org.junit.Rule
import com.qualityspend.app.feature.overview.RetirementCard
import com.qualityspend.app.feature.overview.SummaryCard
import com.qualityspend.shared.display.OverviewDisplay
import com.qualityspend.app.feature.overview.RetirementCardModel
import com.qualityspend.shared.model.Retirement
import kotlin.test.assertNotNull
import org.junit.Test

/** m-home from the November 2026 sample data. */
class OverviewSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun overview() {
        for (look in Look.entries) paparazzi.snap("overview", look) { OverviewScreen(previewOverviewState(), {}, {}, {}, {}, {}) }
    }

    /** The sample data with a checking account for the goals (BCU Checking ••0921). */
    private val withAccountForGoals = FakeQualitySpendData(includeReauthExample = false, includeBcuChecking = true)

    /** The Saving card after Top categories (the other snapshots have no goals: the card is hidden). */
    @Test fun saving() {
        for (look in Look.entries) paparazzi.snap("overview_saving", look) { OverviewScreen(previewOverviewState(withAccountForGoals, withGoals = true), {}, {}, {}, {}, {}) }
    }

    /** The Saving card on its own, so it's visible at 150% (the screen snapshot ends before it). */
    @Test fun savingCard() {
        for (look in Look.entries) {
            paparazzi.snap("overview_saving_card", look) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                    val state = previewOverviewState(withAccountForGoals, withGoals = true)
                    com.qualityspend.app.feature.overview.SavingCard(state.goals, state.savingTotal, {}, {})
                }
            }
        }
    }

    /** Tall enough to reach the account card at the bottom of Overview (taller still at 150%). */
    private fun tall(look: Look) = Phone.copy(screenHeight = if (look == Look.LargeFont) 4300 else 3000)

    /** The Retirement card just above the account card. */
    @Test fun retirement() {
        val state = previewOverviewState(retirement = FakeQualitySpendData().retirement)
        for (look in Look.entries) paparazzi.snap("overview_retirement", look, tall(look)) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    /**
     * The Upcoming card in place: after Top categories, before Saving; Retirement still sits directly above the account
     * card.
     */
    @Test fun upcoming() {
        val state = previewOverviewState(
            withAccountForGoals, withGoals = true, retirement = FakeQualitySpendData().retirement,
            upcoming = com.qualityspend.shared.core.Loadable(withAccountForGoals.upcoming),
        )
        for (look in Look.entries) {
            paparazzi.snap("overview_upcoming", look, tall(look).copy(screenHeight = if (look == Look.LargeFont) 7800 else 4600)) {
                OverviewScreen(state, {}, {}, {}, {}, {})
            }
        }
    }

    /** Before anyone is added: "Retirement", one line, "Add a person". */
    @Test fun retirementSetUp() {
        val state = previewOverviewState(retirement = Retirement())
        for (look in Look.entries) paparazzi.snap("overview_retirement_setup", look, tall(look)) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    /** Both Retirement cards on their own, so they're fully visible at 150%. */
    @Test fun retirementCards() {
        for (look in Look.entries) {
            paparazzi.snap("overview_retirement_cards", look) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    RetirementCard(assertNotNull(previewOverviewState(retirement = FakeQualitySpendData().retirement).retirement), {}, {})
                    RetirementCard(RetirementCardModel.SetUp, {}, {})
                }
            }
        }
    }

    @Test fun withReauthConnection() = paparazzi.snap("overview_reauth") {
        OverviewScreen(previewOverviewState(FakeQualitySpendData()), {}, {}, {}, {}, {})
    }

    /** Nothing to review: the Spent card's link is "Recent transactions" (the 6-to-review state is [overview]). */
    @Test fun nothingToReview() {
        val state = previewOverviewState().copy(spentLink = OverviewDisplay.spentCardLink(0, isCurrentMonth = true))
        for (look in Look.entries) paparazzi.snap("overview_nothing_to_review", look) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    /** The Spent card on its own in both link states (1 to review, then nothing to review), so both fit at 150%. */
    @Test fun spentCardLinks() {
        val state = previewOverviewState()
        for (look in Look.entries) {
            paparazzi.snap("overview_spent_card_links", look) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    SummaryCard(assertNotNull(state.summary), OverviewDisplay.spentCardLink(1, isCurrentMonth = true), state.spendingChart, SpendingGraph.None) {}
                    SummaryCard(assertNotNull(state.summary), OverviewDisplay.spentCardLink(0, isCurrentMonth = true)) {}
                }
            }
        }
    }

    /** The Spent card's two graphs, the running total with a comparison and the daily bars. */
    @Test fun spentCardGraphs() {
        val state = previewOverviewState()
        for (look in Look.entries) {
            paparazzi.snap("overview_spent_card_graphs", look, tall(look).copy(screenHeight = if (look == Look.LargeFont) 3000 else 2000)) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    listOf(SpendingGraph.Total, SpendingGraph.Daily).forEach { SummaryCard(assertNotNull(state.summary), null, assertNotNull(state.spendingChart), it) {} }
                }
            }
        }
    }

    /** A refund day, and nothing last month to compare with: the bar goes under the line, the total has no headline. */
    @Test fun spentCardGraphEdges() {
        val state = previewOverviewState()
        val chart = assertNotNull(
            SpendingChartDisplay.chart(SpendingDays(listOf(4_000, 9_000, 6_500, 6_500, 12_000), emptyList()), FakeQualitySpendData().month, isCurrentMonth = true),
        )
        paparazzi.snap("overview_spent_card_graph_edges") {
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.padding(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                listOf(SpendingGraph.Total, SpendingGraph.Daily).forEach { SummaryCard(assertNotNull(state.summary), null, chart, it) {} }
            }
        }
    }

    @Test fun graphPicker() {
        for (look in Look.entries) paparazzi.snap("overview_graph_picker", look) { GraphPickerSheet(SpendingGraph.Total, {}, {}, asSheet = false) }
    }

    /** No budgets set: the summary is just the total, and Top categories show amounts only (no bars). */
    @Test fun noBudgets() {
        val base = previewOverviewState()
        val state = base.copy(
            summary = base.summary?.copy(hasBudget = false),
            topCategories = base.topCategories.map { it.copy(hasBudget = false) },
        )
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("overview_no_budgets", look) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    /** Budgeted and no-budget categories together: every Top categories row is the same height. */
    @Test fun mixedBudgets() {
        val base = previewOverviewState()
        val state = base.copy(
            topCategories = base.topCategories.mapIndexed { i, m -> if (i % 2 == 1) m.copy(hasBudget = false) else m },
        )
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("overview_mixed_budgets", look) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    @Test fun noBank() = paparazzi.snap("overview_link_bank") {
        OverviewScreen(previewOverviewState().copy(connections = emptyList()), {}, {}, {}, {}, {})
    }

    /** First load: the skeleton shaped like the summary and Top categories cards (drawn steady, no pulse). */
    @Test fun loading() {
        val state = OverviewUiState(monthLabel = "Nov 2026", monthTitle = "November 2026", loading = true)
        for (look in Look.entries) paparazzi.snap("overview_loading", look) { OverviewScreen(state, {}, {}, {}, {}, {}) }
    }

    @Test fun error() {
        for (look in Look.entries) paparazzi.snap("overview_error", look) {
            OverviewScreen(OverviewUiState(monthLabel = "Nov 2026", monthTitle = "November 2026", error = AppError.Offline.readMessage), {}, {}, {}, {}, {})
        }
    }

    @Test fun monthPicker() = paparazzi.snap("overview_month_sheet") {
        SheetFrame { MonthPickerSheet(previewOverviewState(), {}, asSheet = false) }
    }

    @Test fun recentSheet() {
        for (look in Look.entries) paparazzi.snap("overview_recent_sheet", look) {
            SheetFrame { RecentTransactionsSheet(previewRecentState(), {}, {}, {}, asSheet = false) }
        }
    }
}
