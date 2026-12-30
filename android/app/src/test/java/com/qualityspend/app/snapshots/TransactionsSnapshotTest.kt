package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.qualityspend.app.feature.transactions.BulkSheet
import com.qualityspend.app.feature.transactions.BulkSheetContent
import com.qualityspend.app.feature.transactions.FilterSheet
import com.qualityspend.app.feature.transactions.FilterSheetContent
import com.qualityspend.app.feature.transactions.TransactionsScreen
import com.qualityspend.app.feature.transactions.TransactionsUiState
import com.qualityspend.app.feature.transactions.previewTransactionsState
import com.qualityspend.app.ui.designsystem.components.LocalSnackbarClearance
import com.qualityspend.app.ui.designsystem.components.QsSnackbarContent
import com.qualityspend.app.ui.designsystem.components.SnackbarClearance
import com.qualityspend.shared.core.AppError
import org.junit.Rule
import org.junit.Test
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView

/** m-transactions + m-transactions-review. */
class TransactionsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun all() {
        for (look in Look.entries) paparazzi.snap("transactions", look) { TransactionsScreen(previewTransactionsState(), {}, { _, _ -> }) }
    }

    @Test fun notes() {
        // A short note, and one long enough to ellipsize on one line.
        val data = com.qualityspend.shared.fake.FakeQualitySpendData()
        val items = data.transactions.map {
            when (it.merchant) {
                "Chipotle" -> it.copy(note = "Lunch with Sam")
                "Target" -> it.copy(note = "Spring break supplies: sunscreen, beach towels, snacks for the drive and a cooler")
                else -> it
            }
        }
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("transactions_notes", look) { TransactionsScreen(previewTransactionsState(items = items), {}, { _, _ -> }) }
        }
    }

    @Test fun paidFromSavings() {
        val items = com.qualityspend.shared.fake.FakeQualitySpendData().transactions.map {
            if (it.id == "txn-costco") it.copy(paidFromGoal = com.qualityspend.shared.model.PaidFromGoal("goal-couch", "Couch", "e1", it.amount)) else it
        }
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("transactions_paid_from", look) { TransactionsScreen(previewTransactionsState(items = items), {}, { _, _ -> }) }
        }
    }

    @Test fun needsReview() {
        for (look in Look.entries) {
            paparazzi.snap("transactions_review", look) { TransactionsScreen(previewTransactionsState(TxnView.NeedsReview), {}, { _, _ -> }) }
        }
    }

    @Test fun reviewDone() {
        // Everything reviewed: the review list is empty, so the chip reads "Needs review" with no count.
        val state = previewTransactionsState(TxnView.NeedsReview, items = emptyList()).copy(reviewCount = 0)
        for (look in Look.entries) paparazzi.snap("transactions_review_done", look) { TransactionsScreen(state, {}, { _, _ -> }) }
    }

    @Test fun noMatches() = paparazzi.snap("transactions_no_matches") {
        val s = previewTransactionsState(items = emptyList())
        TransactionsScreen(s.copy(searchText = "pizza", filters = TxnFilters(search = "pizza", pending = true)), {}, { _, _ -> })
    }

    @Test fun loading() = paparazzi.snap("transactions_loading") { TransactionsScreen(TransactionsUiState(loading = true), {}, { _, _ -> }) }

    @Test fun error() {
        for (look in Look.entries) paparazzi.snap("transactions_error", look) {
            TransactionsScreen(TransactionsUiState(error = AppError.Offline.readMessage), {}, { _, _ -> })
        }
    }

    @Test fun dateFilterSheet() {
        val s = previewTransactionsState().let { it.copy(filters = it.filters.copy(dates = com.qualityspend.shared.display.DateFilter.InMonth(kotlinx.datetime.YearMonth(2026, 11)))) }
        for (look in Look.entries) paparazzi.snap("transactions_date_sheet", look) {
            SheetFrame { FilterSheetContent(s, FilterSheet.Date, {}, asSheet = false) }
        }
    }

    @Test fun dateFilterChip() {
        val s = previewTransactionsState().let { it.copy(filters = it.filters.copy(dates = com.qualityspend.shared.display.DateFilter.range(kotlinx.datetime.LocalDate(2026, 11, 3), kotlinx.datetime.LocalDate(2026, 11, 18))), dateFilterName = "Nov 3 – Nov 18, 2026", total = com.qualityspend.app.feature.transactions.FilterTotal("\$1,284.37", count = 13)) }
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("transactions_date_range", look) { TransactionsScreen(s, {}, { _, _ -> }) }
    }

    @Test fun categoryFilterSheet() = paparazzi.snap("transactions_category_sheet") {
        SheetFrame { FilterSheetContent(previewTransactionsState(), FilterSheet.Category, {}, asSheet = false) }
    }

    // ---------- Selecting several (design/multi-select/mockups.html) ----------

    private val three = setOf("txn-cub", "txn-chipotle", "txn-target")

    private fun selecting(name: String, state: TransactionsUiState, looks: List<Look> = Look.entries) {
        for (look in looks) paparazzi.snap(name, look) { TransactionsScreen(state, {}, { _, _ -> }) }
    }

    /** Frames B, L1, P. Rows sit where `transactions` has them. */
    @Test fun selecting() = selecting("transactions_selecting", previewTransactionsState(ticked = three))

    /** Frames N, Q3. */
    @Test fun selectingNone() = selecting("transactions_selecting_none", previewTransactionsState(ticked = emptySet()))

    /** Frame G. Rows sit where `transactions_review` has them. */
    @Test fun selectingReview() =
        selecting("transactions_selecting_review", previewTransactionsState(TxnView.NeedsReview, ticked = setOf("txn-chipotle", "txn-amazon")))

    /** Frame J. */
    @Test fun selectingAllMatching() {
        val costco = com.qualityspend.shared.fake.FakeQualitySpendData().transactions.first { it.merchant == "Costco" }
        val rows = listOf(21263L to 25, 14820L to 18, 9677L to 10, 18841L to 4).mapIndexed { i, (cents, day) ->
            costco.copy(id = "costco-$i", amount = com.qualityspend.shared.model.Money(cents), date = kotlinx.datetime.LocalDate(2026, 11, day))
        }
        selecting(
            "transactions_selecting_all_matching",
            previewTransactionsState(items = rows, ticked = rows.map { it.id }.toSet(), allMatching = true, matching = 62, filters = TxnFilters(search = "costco")),
        )
    }

    /** Frame I: the action bar where the total bar was. */
    @Test fun selectingDate() {
        val dates = com.qualityspend.shared.display.DateFilter.InYear(2026)
        val s = previewTransactionsState(ticked = three, matching = 214, filters = TxnFilters(dates = dates))
        selecting("transactions_selecting_date", s.copy(total = com.qualityspend.app.feature.transactions.FilterTotal("\$18,406.52", count = 201)))
    }

    /** Frame O. */
    @Test fun selectingTooMany() {
        val rows = com.qualityspend.shared.fake.FakeQualitySpendData().transactions
        selecting("transactions_selecting_too_many", previewTransactionsState(ticked = rows.map { it.id }.toSet(), matching = 1214), listOf(Look.Light, Look.LargeFont))
    }

    /** Over 1,000 ticked by hand: the reason the buttons are disabled must show, at large text too. */
    @Test fun selectingOverLimit() {
        val cub = com.qualityspend.shared.fake.FakeQualitySpendData().transactions.first()
        val rows = (0..1000).map { cub.copy(id = "t$it", date = kotlinx.datetime.LocalDate.fromEpochDays(cub.date.toEpochDays() - it / 2)) } // two a day: only days in view are drawn
        selecting("transactions_selecting_over_limit", previewTransactionsState(items = rows, ticked = rows.map { it.id }.toSet()), listOf(Look.Light, Look.LargeFont))
    }

    /** Frames C, Q2. */
    @Test fun bulkCategorySheet() {
        for (look in Look.entries) paparazzi.snap("transactions_bulk_category_sheet", look) {
            SheetFrame { BulkSheetContent(previewTransactionsState(ticked = three), BulkSheet.Category, {}, asSheet = false) }
        }
    }

    /** Frames D, L2. */
    @Test fun bulkLabelsSheet() {
        for (look in Look.entries) paparazzi.snap("transactions_bulk_labels_sheet", look) {
            SheetFrame { BulkSheetContent(previewTransactionsState(ticked = three), BulkSheet.Labels, {}, asSheet = false) }
        }
    }

    /** Frames E, H: selecting has ended; the message sits above the total bar. */
    @Test fun bulkResult() {
        val dates = com.qualityspend.shared.display.DateFilter.InYear(2026)
        val rows = com.qualityspend.shared.fake.FakeQualitySpendData().transactions.map {
            if (it.id == "txn-chipotle") it.copy(categoryId = com.qualityspend.shared.fake.FakeQualitySpendData.CAT_GROCERIES, needsReview = false) else it
        }
        val s = previewTransactionsState(items = rows, filters = TxnFilters(dates = dates))
            .copy(total = com.qualityspend.app.feature.transactions.FilterTotal("\$18,406.52", count = 201), reviewCount = 5)
        for (look in listOf(Look.Light, Look.LargeFont)) paparazzi.snap("transactions_bulk_result", look) {
            // As in the app: the bar reports its height, the snackbar sits above it.
            val clearance = remember { SnackbarClearance() }
            CompositionLocalProvider(LocalSnackbarClearance provides clearance) {
                Box(Modifier.fillMaxSize()) {
                    TransactionsScreen(s, {}, { _, _ -> })
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = clearance.height)) {
                        QsSnackbarContent("Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its split.", "Undo")
                    }
                }
            }
        }
    }
}
