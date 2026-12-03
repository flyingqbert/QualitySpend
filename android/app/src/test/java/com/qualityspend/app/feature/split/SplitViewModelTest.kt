package com.qualityspend.app.feature.split

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_ENTERTAINMENT
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_HOUSEHOLD
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplitViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(id: String) = SplitViewModel(SavedStateHandle(mapOf("transactionId" to id)), backend.transactions, backend.categories, backend.labelsRepo, backend.connectionsRepo)
    private suspend fun txn(id: String) = (backend.transactions.get(id) as ApiResult.Ok).value

    @Test fun `existing Target split is fully allocated`() = runVm {
        val vm = vm("txn-target"); collect(vm.state)
        val s = vm.state.value
        assertEquals(listOf("Household", "Kids & school"), s.lines.map { it.categoryName })
        assertEquals(listOf("38.20", "25.99"), s.lines.map { it.amountText })
        assertEquals("Fully allocated", s.balanceText)
        assertEquals(BalanceKind.Allocated, s.balance)
        assertEquals("\$64.19", s.allocated)
        assertTrue(s.wasSplit)
    }

    @Test fun `new split auto-fills the last line with what is left`() = runVm {
        val vm = vm("txn-chipotle"); collect(vm.state)
        assertEquals(listOf("23.85", "0.00"), vm.state.value.lines.map { it.amountText })
        vm.onAction(SplitAction.Amount(0, "15.00"))
        assertEquals("8.85", vm.state.value.lines[1].amountText)
        assertEquals("Fully allocated", vm.state.value.balanceText)
        // Typing in the auto line makes it manual: now there is something left.
        vm.onAction(SplitAction.Amount(1, "5.00"))
        assertEquals("\$3.85 left to assign", vm.state.value.balanceText)
        assertEquals(BalanceKind.Remaining, vm.state.value.balance)
        vm.onAction(SplitAction.AddLine)
        assertEquals("3.85", vm.state.value.lines[2].amountText)
    }

    @Test fun `save validates categories, then saves and closes`() = runVm {
        val vm = vm("txn-chipotle"); collect(vm.state)
        vm.onAction(SplitAction.Amount(0, "20.00"))
        vm.onAction(SplitAction.Save)
        assertEquals(UiText.res(R.string.split_error_category), vm.state.value.error)
        assertTrue(vm.state.value.lines[1].categoryError)
        vm.onAction(SplitAction.PickFor(1))
        assertTrue(vm.state.value.pickerOptions.isNotEmpty())
        vm.onAction(SplitAction.Pick(CAT_ENTERTAINMENT))
        vm.onAction(SplitAction.Save)
        assertTrue(vm.state.value.done)
        assertEquals(listOf(CAT_DINING, CAT_ENTERTAINMENT), txn("txn-chipotle").splits.map { it.categoryId })
    }

    @Test fun `canSave (the keyboard's Done) needs every category and amounts that add up`() = runVm {
        val vm = vm("txn-chipotle"); collect(vm.state)
        vm.onAction(SplitAction.Amount(0, "20.00"))
        assertFalse(vm.state.value.canSave) // line 2 has no category
        vm.onAction(SplitAction.PickFor(1))
        vm.onAction(SplitAction.Pick(CAT_ENTERTAINMENT))
        assertTrue(vm.state.value.canSave)
        vm.onAction(SplitAction.Amount(1, "1.00"))
        assertFalse(vm.state.value.canSave) // $ left to assign
        vm.onAction(SplitAction.Amount(1, "abc"))
        assertFalse(vm.state.value.canSave)
    }

    @Test fun `over-allocated split shows SplitMismatch by the balance`() = runVm {
        val vm = vm("txn-target"); collect(vm.state)
        vm.onAction(SplitAction.Amount(0, "40.00"))
        assertEquals("\$1.80 over", vm.state.value.balanceText)
        assertEquals(BalanceKind.Over, vm.state.value.balance)
        vm.onAction(SplitAction.Save)
        assertNotNull(vm.state.value.error)
        assertTrue(!vm.state.value.done)
        assertEquals(CAT_HOUSEHOLD, txn("txn-target").splits.first().categoryId)
    }

    @Test fun `remove split`() = runVm {
        val vm = vm("txn-target"); collect(vm.state)
        vm.onAction(SplitAction.RemoveSplit)
        assertTrue(vm.state.value.done)
        assertTrue(txn("txn-target").splits.isEmpty())
    }
}
