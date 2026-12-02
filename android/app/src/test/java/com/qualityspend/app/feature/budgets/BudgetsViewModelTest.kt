package com.qualityspend.app.feature.budgets

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_GAS
import com.qualityspend.shared.model.Money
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
        assertEquals("\$2,184.37 of \$2,800 · 78% · 2 days left", s.summaryLine)
        assertEquals("3 of 7 roll over.", s.rolloverText)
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

    @Test fun `opens on the side shown last, and a link to Saving wins`() = runVm {
        val memory = object : BudgetsViewMemory {
            var saving = false
            override suspend fun showsSaving() = saving
            override suspend fun setShowsSaving(saving: Boolean) { this.saving = saving }
        }
        fun vm(link: Boolean = false) = BudgetsViewModel(
            backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals,
            SavedStateHandle(if (link) mapOf("saving" to true) else emptyMap()), memory,
        )
        val first = vm(); collect(first.state)
        assertFalse(first.state.value.saving)
        first.onAction(BudgetsAction.ShowSaving(true))
        assertTrue(first.state.value.saving)
        assertTrue(memory.saving) // remembered
        val again = vm(); collect(again.state)
        assertTrue(again.state.value.saving) // opens on Saving next time
        again.onAction(BudgetsAction.ShowSaving(false))
        val linked = vm(link = true); collect(linked.state)
        assertTrue(linked.state.value.saving) // "All goals" opens Saving even after leaving it on Spending
        assertTrue(memory.saving)
    }

    @Test fun `month switcher`() = runVm {
        val vm = BudgetsViewModel(backend.budgets, backend.overview, backend.connectionsRepo, backend.clock, backend.goals); collect(vm.state)
        vm.onAction(BudgetsAction.PrevMonth)
        assertEquals("October 2026", vm.state.value.monthTitle)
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
