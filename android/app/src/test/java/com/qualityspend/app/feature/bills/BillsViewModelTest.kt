package com.qualityspend.app.feature.bills

import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.fake.FakeBillsRepository
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm() = BillsViewModel(FakeBillsRepository(), backend.labelsRepo)

    @Test fun `maps the month's cards, totals and math`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        val s = vm.state.value
        assertEquals(listOf("Electric", "Gas", "Internet", "Phone"), s.bills.take(4).map { it.name })
        assertEquals("AT&T", s.bills.first { it.name == "Phone" }.payee)
        assertTrue(s.bills.first { it.name == "Trash" }.quiet) // $0.00 is muted
        assertEquals("\$2,615.60", s.billsTotal)
        assertEquals("\$1,500.00", s.withholdingTotal)
        assertEquals("\$4,600.00" to "\$484.40", s.balanceBefore to s.left)
        assertTrue(!s.leftNegative)
        // Another month with nothing: the empty state.
        vm.setMonth(YearMonth(2027, 6))
        assertTrue(vm.state.value.empty)
    }

    @Test fun `a card opens its 12 months, a bar can be picked, and its label can be changed`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-phone"))
        val sheet = assertNotNull(vm.state.value.sheet)
        assertEquals(12, sheet.points.size)
        assertEquals("Nov 2026 · \$155.00 · AT&T", sheet.caption)
        assertEquals("Verizon → AT&T", sheet.changes[11])
        vm.onAction(BillsAction.SelectBar(4))
        assertEquals("Apr 2026 · no amount · Verizon", vm.state.value.sheet!!.caption)
        assertEquals("Bill: Phone", vm.state.value.sheet!!.labelName)

        vm.onAction(BillsAction.OpenLabelPicker)
        assertEquals("label-bill-phone", vm.state.value.labelPicker!!.currentId)
        vm.onAction(BillsAction.PickLabel(null))
        assertNull(vm.state.value.labelPicker)
        assertNull(vm.state.value.sheet!!.labelName)
    }
}
