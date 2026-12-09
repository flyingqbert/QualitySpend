package com.qualityspend.app.feature.transactions

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.model.Category
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.qualityspend.shared.display.TxnView

class TransactionsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(needsReview: Boolean = false) = TransactionsViewModel(
        SavedStateHandle(mapOf("needsReview" to needsReview)),
        backend.transactions, backend.categories, backend.labelsRepo, backend.connectionsRepo, backend.clock,
    )

    @Test fun `all view groups by day like m-transactions`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals("Today · Sat, Nov 28", s.groups.first().header)
        assertEquals("Yesterday · Fri, Nov 27", s.groups[1].header)
        assertEquals(listOf("Holiday Station", "Chipotle"), s.groups[1].rows.map { it.merchant })
        val target = s.groups.flatMap { it.rows }.first { it.merchant == "Target" }
        assertEquals("Household · Kids & school", target.splitCategories)
        assertEquals(2, target.splitCount)
        assertEquals(listOf("Kids"), target.labels)
        val cub = s.groups.first().rows.first()
        assertTrue(cub.pending)
        assertEquals(6, s.reviewCount)
    }

    @Test fun `needs review view and swipe to mark reviewed with undo`() = runVm {
        val vm = vm(needsReview = true); collect(vm.state)
        assertEquals(TxnView.NeedsReview, vm.state.value.filters.view)
        assertEquals(6, vm.state.value.groups.sumOf { it.rows.size })
        vm.onAction(TransactionsAction.MarkReviewed("txn-chipotle"))
        assertEquals(5, vm.state.value.groups.sumOf { it.rows.size })
        assertEquals(5, vm.state.value.reviewCount)
        val msg = assertNotNull(vm.state.value.message)
        assertEquals(UiText.res(R.string.txns_marked_reviewed, "Chipotle"), msg.text)
        vm.onAction(TransactionsAction.MessageShown)
        vm.onAction(TransactionsAction.Undo(assertNotNull(msg.undo)))
        assertEquals(6, vm.state.value.reviewCount)
    }

    @Test fun `search applies after a short pause`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.Search("cost"))
        assertEquals("cost", vm.state.value.searchText)
        advanceTimeBy(TransactionsViewModel.SEARCH_DEBOUNCE_MS + 1)
        assertEquals(listOf("Costco"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
    }

    @Test fun `date filter picks a year, a month or a range and any time clears it`() = runVm {
        val vm = vm(); collect(vm.state)
        val all = vm.state.value.groups.sumOf { it.rows.size }
        vm.onAction(TransactionsAction.OpenSheet(FilterSheet.Date))
        assertEquals(FilterSheet.Date, vm.state.value.sheet)
        assertEquals(2026, vm.state.value.yearOptions.first())

        vm.onAction(TransactionsAction.PickDates(com.qualityspend.shared.display.DateFilter.InYear(2025)))
        assertEquals(null, vm.state.value.sheet)
        assertEquals("2025", vm.state.value.dateFilterName)
        assertTrue(vm.state.value.groups.isEmpty()) // the sample data is all November 2026

        val nov24 = kotlinx.datetime.LocalDate(2026, 11, 24)
        val nov26 = kotlinx.datetime.LocalDate(2026, 11, 26)
        vm.onAction(TransactionsAction.PickDates(com.qualityspend.shared.display.DateFilter.range(nov24, nov26)))
        assertEquals("Nov 24 – Nov 26, 2026", vm.state.value.dateFilterName)
        val rows = vm.state.value.groups.map { it.header }
        assertTrue(rows.isNotEmpty() && rows.all { "Nov 24" in it || "Nov 25" in it || "Nov 26" in it }, rows.toString())

        vm.onAction(TransactionsAction.PickDates(null))
        assertEquals(null, vm.state.value.dateFilterName)
        assertEquals(all, vm.state.value.groups.sumOf { it.rows.size })
    }

    @Test fun `a date filter shows the total of every match and clearing it hides the total`() = runVm {
        val vm = vm(); collect(vm.state)
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(null, vm.state.value.total) // no date filter, no total
        val nov = com.qualityspend.shared.display.DateFilter.InMonth(kotlinx.datetime.YearMonth(2026, 11))
        vm.onAction(TransactionsAction.PickDates(nov))
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        val all = backend.transactions.pager(com.qualityspend.shared.repo.TransactionFilter(month = nov.month)).state.value.items
        val total = assertNotNull(vm.state.value.total)
        assertEquals(all.count { !it.excluded }, total.count) // expenses only: payments and transfers aren't counted
        assertEquals(com.qualityspend.shared.model.Money(all.filterNot { it.excluded }.sumOf { it.amount.cents }).format(), total.amount)
        // Other filters narrow it too.
        vm.onAction(TransactionsAction.TogglePending)
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(all.count { it.pending && !it.excluded }, vm.state.value.total!!.count)
        vm.onAction(TransactionsAction.PickDates(null))
        advanceTimeBy(TransactionsViewModel.TOTAL_DEBOUNCE_MS + 1)
        assertEquals(null, vm.state.value.total)
    }

    @Test fun `search matches label names too`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.Search("kids"))
        advanceTimeBy(TransactionsViewModel.SEARCH_DEBOUNCE_MS + 1)
        val merchants = vm.state.value.groups.flatMap { it.rows }.map { it.merchant }
        kotlin.test.assertTrue("Target" in merchants && "Wayzata Public Schools" in merchants, merchants.toString())
    }

    @Test fun `pending and category filters combine and clear`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.TogglePending)
        assertEquals(listOf("Cub Foods"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
        vm.onAction(TransactionsAction.OpenSheet(FilterSheet.Category))
        assertEquals(FilterSheet.Category, vm.state.value.sheet)
        vm.onAction(TransactionsAction.PickCategory(CAT_DINING))
        assertEquals(null, vm.state.value.sheet)
        assertEquals("Dining out", vm.state.value.categoryFilterName)
        assertTrue(vm.state.value.isEmpty)
        vm.onAction(TransactionsAction.ClearFilters)
        assertEquals(12, vm.state.value.groups.sumOf { it.rows.size })
    }

    @Test fun `uncategorized filter`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(TransactionsAction.PickCategory(Category.UNCATEGORIZED_ID))
        assertEquals("Uncategorized", vm.state.value.categoryFilterName)
        assertEquals(listOf("Amazon"), vm.state.value.groups.flatMap { it.rows }.map { it.merchant })
    }
}
