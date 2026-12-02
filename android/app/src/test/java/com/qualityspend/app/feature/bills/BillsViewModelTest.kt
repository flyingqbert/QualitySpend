package com.qualityspend.app.feature.bills

import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.fake.FakeBillsRepository
import com.qualityspend.shared.fake.FakeAppClock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(today: LocalDate = LocalDate(2026, 11, 28)) =
        BillsViewModel(FakeBillsRepository(), backend.labelsRepo, FakeAppClock(Instant.parse("${today}T12:00:00Z"), today))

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

    @Test fun `withholding is set in its sheet, and Balance before is typed in`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-mortgage"))
        val sheet = vm.state.value.sheet!!
        assertTrue(sheet.withholding)
        assertEquals("850", sheet.amountText)
        assertEquals("November 2026", sheet.monthTitle)
        vm.onAction(BillsAction.EditAmount("abc"))
        vm.onAction(BillsAction.SaveAmount)
        assertTrue(vm.state.value.sheet!!.amountError)
        vm.onAction(BillsAction.EditAmount("900"))
        vm.onAction(BillsAction.SaveAmount)
        assertNull(vm.state.value.sheet) // saved and closed
        assertEquals("\$900.00", vm.state.value.withholding.first { it.name == "Mortgage holdout" }.amount)

        assertEquals("4600", vm.state.value.balanceText)
        vm.onAction(BillsAction.EditBalance("5,000.50"))
        vm.onAction(BillsAction.SaveBalance)
        assertEquals("\$5,000.50", vm.state.value.balanceBefore)
        // Blank clears it, and the math goes away.
        vm.onAction(BillsAction.EditBalance(""))
        vm.onAction(BillsAction.SaveBalance)
        assertNull(vm.state.value.balanceBefore)
        assertNull(vm.state.value.left)
    }

    @Test fun `past months are locked until tapped open`() = runVm {
        val vm = vm(today = LocalDate(2026, 12, 1)); collect(vm.state)
        vm.setMonth(FakeBills.month)
        assertTrue(vm.state.value.lockable && vm.state.value.locked)
        assertEquals("November 2026", vm.state.value.monthTitle)
        // Locked: the withholding sheet has no amount field, and saving does nothing.
        vm.onAction(BillsAction.Open("bill-mortgage"))
        assertTrue(vm.state.value.sheet!!.locked)
        vm.onAction(BillsAction.EditAmount("900"))
        vm.onAction(BillsAction.SaveAmount)
        assertEquals("\$850.00", vm.state.value.withholding.first { it.name == "Mortgage holdout" }.amount)
        vm.onAction(BillsAction.DismissSheet)

        vm.onAction(BillsAction.ToggleLock)
        assertTrue(!vm.state.value.locked)
        vm.onAction(BillsAction.Open("bill-mortgage"))
        assertTrue(!vm.state.value.sheet!!.locked)
        vm.onAction(BillsAction.DismissSheet)
        vm.onAction(BillsAction.ToggleLock)
        assertTrue(vm.state.value.locked)

        // This month has no lock.
        vm.setMonth(YearMonth(2026, 12))
        assertTrue(!vm.state.value.lockable && !vm.state.value.locked)
    }

    @Test fun `a bill's amount is typed while paying it, until its transaction posts`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.setMonth(FakeBills.month)
        vm.onAction(BillsAction.Open("bill-phone"))
        assertTrue(vm.state.value.sheet!!.editable)
        vm.onAction(BillsAction.EditAmount("170"))
        vm.onAction(BillsAction.SaveAmount)
        assertNull(vm.state.value.sheet)
        val phone = vm.state.value.bills.first { it.name == "Phone" }
        assertEquals("\$170.00" to "Not posted yet", phone.amount to phone.payee)
        assertTrue(!phone.paid)
        // Removing it: the card shows "—" again.
        vm.onAction(BillsAction.Open("bill-phone"))
        assertTrue(vm.state.value.sheet!!.typed)
        vm.onAction(BillsAction.RemoveAmount)
        assertNull(vm.state.value.sheet)
        assertEquals("—", vm.state.value.bills.first { it.name == "Phone" }.amount)

        // Electric's transaction has posted: no amount field, and saving does nothing.
        vm.onAction(BillsAction.Open("bill-electric"))
        val sheet = vm.state.value.sheet!!
        assertTrue(sheet.posted && !sheet.editable)
        vm.onAction(BillsAction.EditAmount("1"))
        vm.onAction(BillsAction.SaveAmount)
        assertEquals("\$142.10", vm.state.value.bills.first { it.name == "Electric" }.amount)
    }
}
