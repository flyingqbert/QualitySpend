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
