package com.qualityspend.app.feature.budgets

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_HOUSEHOLD
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_KIDS
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.prefs.MemorySpendingGraphStore
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CategoryTransactionsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private val store = MemorySpendingGraphStore()
    private val nov = backend.data.month

    private fun vm(
        categoryId: String = CAT_DINING,
        month: String = "2026-11",
        budgets: BudgetsRepository = backend.budgets,
        transactions: TransactionsRepository = backend.transactions,
    ) = CategoryTransactionsViewModel(
        SavedStateHandle(mapOf("categoryId" to categoryId, "month" to month)),
        transactions, budgets, backend.categories, backend.labelsRepo, backend.connectionsRepo, backend.clock, store,
    )

    private val CategoryTransactionsViewModel.rows get() = state.value.groups.flatMap { it.rows }

    @Test fun `shows the category's budget, graph and purchases for the month`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertFalse(s.loading)
        assertEquals("Dining out", s.categoryName)
        assertEquals("\$389.40", s.summary?.spent)
        assertEquals("Over by \$39.40", s.summary?.status)
        assertEquals(38_940L, s.chart?.totals?.last())
        assertEquals(listOf("Chipotle", "Caribou Coffee"), vm.rows.map { it.merchant })
        assertNull(s.error); assertNull(s.staleError)
    }

    @Test fun `a purchase recategorized or split from here leaves or changes at once`() = runVm {
        val vm = vm(); collect(vm.state)
        backend.transactions.categorize("txn-caribou", CAT_KIDS)
        assertEquals(listOf("Chipotle"), vm.rows.map { it.merchant })
        backend.transactions.setSplits("txn-chipotle", listOf(Split(CAT_DINING, Money(1_000)), Split(CAT_HOUSEHOLD, Money(1_385))))
        assertEquals("\$10.00", vm.rows.single().amount)
        assertEquals("Part of \$23.85 · rest in Household", vm.rows.single().splitCategories)
        backend.transactions.setSplits("txn-chipotle", listOf(Split(CAT_KIDS, Money(1_000)), Split(CAT_HOUSEHOLD, Money(1_385))))
        assertTrue(vm.rows.isEmpty())
        assertEquals("No purchases yet", vm.state.value.emptyTitle)
    }

    @Test fun `new totals redraw the graph and reload the list`() = runVm {
        val days = MutableStateFlow(Loadable(SpendingDays(listOf(100), emptyList())))
        val budgets = object : BudgetsRepository by backend.budgets {
            override fun categoryDays(month: YearMonth, categoryId: String) = days
            override suspend fun refreshCategoryDays(month: YearMonth, categoryId: String) = ApiResult.Ok(days.value.value!!)
        }
        var loads = 0
        val transactions = object : TransactionsRepository by backend.transactions {
            override fun pager(filter: TransactionFilter): TransactionPager {
                assertTrue(filter.spendingOnly); assertEquals(CAT_DINING, filter.categoryId); assertEquals(nov, filter.month)
                val real = backend.transactions.pager(filter)
                return object : TransactionPager by real {
                    override suspend fun refresh() { loads++; real.refresh() }
                }
            }
        }
        val vm = vm(budgets = budgets, transactions = transactions); collect(vm.state)
        assertEquals(1, loads)
        days.value = Loadable(SpendingDays(listOf(100, 350), emptyList()))
        assertEquals(350L, vm.state.value.chart?.totals?.last())
        assertEquals(2, loads)
        days.value = days.value.copy(loading = true) // same totals: nothing to reload
        assertEquals(2, loads)
    }

    @Test fun `the gear's choice is the one Overview uses`() = runVm {
        val vm = vm(); collect(vm.state)
        assertEquals(SpendingGraph.Total, vm.state.value.graph)
        vm.onAction(CategoryTransactionsAction.OpenGraphPicker)
        assertTrue(vm.state.value.graphPickerOpen)
        vm.onAction(CategoryTransactionsAction.PickGraph(SpendingGraph.Daily))
        assertFalse(vm.state.value.graphPickerOpen)
        assertEquals(SpendingGraph.Daily, vm.state.value.graph)
        assertEquals(SpendingGraph.Daily, store.spendingGraph.value)
    }

    @Test fun `a swipe marks reviewed, with undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(CategoryTransactionsAction.MarkReviewed("txn-chipotle"))
        assertFalse(vm.rows.first().needsReview)
        val message = assertNotNull(vm.state.value.message)
        assertEquals(UiText.res(R.string.txns_marked_reviewed, "Chipotle"), message.text)
        vm.onAction(CategoryTransactionsAction.Undo(assertNotNull(message.undo)))
        assertTrue(vm.rows.first().needsReview)
    }

    @Test fun `a month that hasn't started is empty, with no graph`() = runVm {
        val vm = vm(month = "2026-12"); collect(vm.state)
        val s = vm.state.value
        assertTrue(s.groups.isEmpty()); assertNull(s.chart)
        assertEquals("\$0.00", s.summary?.spent); assertNull(s.summary?.daysLeft)
        assertEquals("Nothing in Dining out for December 2026.", s.emptyBody)
    }

    @Test fun `loading, failed and stale`() {
        val b = backend.budgets.month(nov).value
        val d = backend.budgets.categoryDays(nov, CAT_DINING).value
        fun map(paged: PagedState, budget: Loadable<com.qualityspend.shared.model.BudgetMonth> = b, days: Loadable<SpendingDays> = d) =
            categoryTransactionsUiState(paged, budget, days, CAT_DINING, nov, backend.data.categories, emptyList(), backend.data.today)
        val loaded = PagedState(listOf(backend.data.chipotle), loaded = true, endReached = true)

        assertTrue(map(PagedState()).loading)
        assertTrue(map(loaded, days = Loadable()).loading) // waits for the graph, so it doesn't push the list down
        assertFalse(map(loaded).loading)

        val failed = map(PagedState(error = AppError.Offline), days = Loadable())
        assertFalse(failed.loading); assertEquals(AppError.Offline.readMessage, failed.error)

        // The graph failed: the list still shows, with the banner.
        val noGraph = map(loaded, days = Loadable(error = AppError.Offline))
        assertNull(noGraph.error); assertNull(noGraph.chart); assertEquals(AppError.Offline.readMessage, noGraph.staleError)
        assertEquals(1, noGraph.groups.size)
        val stale = map(loaded.copy(error = AppError.Offline))
        assertNull(stale.error); assertEquals(AppError.Offline.readMessage, stale.staleError)
    }
}
