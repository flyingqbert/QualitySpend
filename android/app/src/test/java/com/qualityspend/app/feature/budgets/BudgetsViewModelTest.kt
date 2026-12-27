package com.qualityspend.app.feature.budgets

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GAS
import com.qualityspend.shared.model.Money
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BudgetsViewModelTest : VmTest() {
    private val backend = FakeBackend()

    @Test fun `maps m-budgets`() = runVm {
        val vm = BudgetsViewModel(backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals); collect(vm.state)
        val s = vm.state.value
        assertEquals("November 2026", s.monthTitle)
        assertEquals("2 days left", s.daysLeftText)
        val total = assertNotNull(s.totalBudget)
        assertEquals("\$2,184.37", total.spentText)
        assertEquals("of \$2,800 · 78%", total.ofText)
        assertEquals("\$615.63 left", total.leftText)
        assertFalse(total.over)
        assertEquals("Sum of all 7 category budgets", total.caption)
        assertEquals("\$34.99", s.uncategorizedAmount)
        assertEquals("Not in any budget · 1 transaction", s.uncategorizedCaption)
        assertEquals(7, s.rows.size)
        assertEquals(listOf("Groceries", "Household", "Kids & school"), s.rows.filter { it.rollsOver }.map { it.categoryName })
        val dining = s.rows.first { it.categoryName == "Dining out" }
        assertTrue(dining.over)
        assertEquals("Over by \$39.40", dining.status)
        assertEquals(111, dining.percent)
        assertTrue(s.canGoNext)
    }

    @Test fun `opens on the side shown last, and a link to one side wins`() = runVm {
        val memory = object : BudgetsViewMemory {
            var view = BudgetsView.Spending
            override suspend fun view() = view
            override suspend fun setView(view: BudgetsView) { this.view = view }
            override suspend fun budgetedOnly() = false
            override suspend fun setBudgetedOnly(on: Boolean) {}
        }
        fun vm(link: BudgetsView? = null, month: String? = null) = BudgetsViewModel(
            backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals,
            SavedStateHandle(mapOf("view" to link?.name, "month" to month)), memory,
        )
        val first = vm(); collect(first.state)
        assertEquals(BudgetsView.Spending, first.state.value.view)
        first.onAction(BudgetsAction.ShowView(BudgetsView.Bills))
        assertEquals(BudgetsView.Bills, first.state.value.view)
        assertEquals(BudgetsView.Bills, memory.view) // remembered
        val again = vm(); collect(again.state)
        assertEquals(BudgetsView.Bills, again.state.value.view) // opens on Bills next time
        val linked = vm(link = BudgetsView.Saving); collect(linked.state)
        assertEquals(BudgetsView.Saving, linked.state.value.view) // "All goals" opens Saving
        assertEquals(BudgetsView.Saving, memory.view)

        // Overview's "See all budgets": Spending on Overview's month, whatever was shown last.
        for (last in BudgetsView.entries) {
            memory.view = last
            val all = vm(link = BudgetsView.Spending, month = "2026-10"); collect(all.state)
            assertEquals(BudgetsView.Spending, all.state.value.view)
            assertEquals("October 2026", all.state.value.monthTitle)
            assertEquals(YearMonth(2026, 10), all.currentMonth())
        }
        // A tab tap has neither: the last side, this month.
        memory.view = BudgetsView.Bills
        val tab = vm(); collect(tab.state)
        assertEquals(BudgetsView.Bills, tab.state.value.view)
        assertEquals("November 2026", tab.state.value.monthTitle)
    }

    @Test fun `only categories with budgets switch is remembered and swaps the bar`() = runVm {
        val memory = object : BudgetsViewMemory {
            var on = false
            override suspend fun view() = BudgetsView.Spending
            override suspend fun setView(view: BudgetsView) {}
            override suspend fun budgetedOnly() = on
            override suspend fun setBudgetedOnly(on: Boolean) { this.on = on }
        }
        fun vm() = BudgetsViewModel(backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals, SavedStateHandle(), memory)
        val first = vm(); collect(first.state)
        assertFalse(first.state.value.budgetedOnly) // off by default
        assertTrue(first.state.value.budgetedSegments.isNotEmpty())
        first.onAction(BudgetsAction.SetBudgetedOnly(true))
        assertTrue(first.state.value.budgetedOnly)
        assertTrue(memory.on) // remembered
        val again = vm(); collect(again.state)
        assertTrue(again.state.value.budgetedOnly) // opens on next time
    }

    @Test fun `month switcher`() = runVm {
        val vm = BudgetsViewModel(backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals); collect(vm.state)
        vm.onAction(BudgetsAction.PrevMonth)
        assertEquals("October 2026", vm.state.value.monthTitle)
        // The card follows the month; a past month has no days left.
        assertEquals(null, vm.state.value.daysLeftText)
        assertNotNull(vm.state.value.totalBudget)
        vm.onAction(BudgetsAction.NextMonth)
        vm.onAction(BudgetsAction.NextMonth)
        assertEquals("December 2026", vm.state.value.monthTitle)
        assertFalse(vm.state.value.canGoNext)
        vm.onAction(BudgetsAction.NextMonth)
        assertEquals("December 2026", vm.state.value.monthTitle)
    }

    @Test fun `edit budgets validates, then saves amount, track-only and rollover`() = runVm {
        val vm = BudgetEditViewModel(SavedStateHandle(mapOf("month" to "2026-11")), backend.categories, backend.clock)
        val s = vm.state.value
        assertEquals("November 2026", s.monthTitle)
        assertEquals("\$2,800.00", s.totalText)
        assertEquals(3, s.rolloverCount)
        vm.onAction(BudgetEditAction.Amount(CAT_DINING, "abc"))
        vm.onAction(BudgetEditAction.Save)
        assertTrue(vm.state.value.rows.first { it.id == CAT_DINING }.error)
        assertNotNull(vm.state.value.message)
        vm.onAction(BudgetEditAction.Amount(CAT_DINING, "400"))
        vm.onAction(BudgetEditAction.Amount(CAT_GAS, ""))
        vm.onAction(BudgetEditAction.Rollover(CAT_DINING, true))
        assertEquals("\$2,600.00", vm.state.value.totalText)
        vm.onAction(BudgetEditAction.Save)
        assertTrue(vm.state.value.done)
        val cats = backend.categories.categories.value.value!!.associateBy { it.id }
        assertEquals(Money(40000), cats.getValue(CAT_DINING).monthlyBudget)
        assertTrue(cats.getValue(CAT_DINING).rollover)
        assertEquals(null, cats.getValue(CAT_GAS).monthlyBudget)
    }
}
