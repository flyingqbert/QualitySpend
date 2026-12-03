package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.transactions.FilterSheet
import com.qualityspend.app.feature.transactions.FilterSheetContent
import com.qualityspend.app.feature.transactions.TransactionsScreen
import com.qualityspend.app.feature.transactions.TransactionsUiState
import com.qualityspend.app.feature.transactions.TxnFilters
import com.qualityspend.app.feature.transactions.TxnView
import com.qualityspend.app.feature.transactions.previewTransactionsState
import com.qualityspend.shared.core.AppError
import org.junit.Rule
import org.junit.Test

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
        for (look in listOf(Look.Light, Look.Dark)) {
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
}
