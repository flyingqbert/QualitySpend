package com.qualityspend.app.feature.devoptions

import com.qualityspend.app.R
import com.qualityspend.app.core.settings.MemoryDevOptionsStore
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.DevOptionsText
import com.qualityspend.shared.fake.FakeBackend
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

/** Developer options (design/onboarding/plan.md §9): the 7-tap opt-in, the switch, and the debug reset moved here. */
class DevOptionsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private val store = MemoryDevOptionsStore()
    private fun vm() = DevOptionsViewModel(backend.connectionsRepo, backend.rulesRepo, store)

    private fun DevOptionsViewModel.taps(vararg at: Long) = at.forEach { onAction(DevOptionsAction.VersionTapped(it)) }
    private val DevOptionsViewModel.snackbar get() = (state.value.message?.text as? UiText.Plain)?.text

    @Test fun `6 quick taps don't turn it on, the 7th does and says so`() = runVm {
        val vm = vm()
        collect(vm.state)
        vm.taps(0, 500, 1_000)
        assertNull(vm.snackbar)
        vm.taps(1_500)
        assertEquals(DevOptionsText.moreTaps(3), vm.snackbar)
        vm.taps(2_000, 2_500)
        assertEquals(DevOptionsText.moreTaps(1), vm.snackbar)
        assertFalse(vm.state.value.optedIn)
        vm.taps(3_000)
        assertTrue(vm.state.value.optedIn)
        assertEquals(DevOptionsText.TURNED_ON, vm.snackbar)
        vm.taps(3_100)
        assertEquals(DevOptionsText.ALREADY_ON, vm.snackbar)
    }

    @Test fun `a gap over 2 s starts again, and leaving Accounts resets the count`() = runVm {
        val vm = vm()
        collect(vm.state)
        vm.taps(0, 1_000, 2_000, 3_000, 4_000, 5_000)
        vm.taps(7_100) // 2.1 s: back to 1
        vm.taps(8_000, 9_000, 10_000, 11_000, 12_000)
        assertFalse(vm.state.value.optedIn)
        vm.onAction(DevOptionsAction.ResetTaps)
        vm.taps(12_500)
        assertFalse(vm.state.value.optedIn)
    }

    @Test fun `the switch turns it off on this device and goes back`() = runVm {
        store.setDevOptionsOn(true)
        val vm = vm()
        collect(vm.state)
        assertTrue(vm.state.value.optedIn)
        vm.onAction(DevOptionsAction.SetShown(false))
        assertFalse(store.value.value)
        assertTrue(vm.state.value.closed)
        vm.onAction(DevOptionsAction.ClosedHandled)
        assertFalse(vm.state.value.closed)
    }

    @Test fun `How to use Bills opens and closes without marking anything seen`() = runVm {
        val vm = vm()
        collect(vm.state)
        vm.onAction(DevOptionsAction.ShowBillsGuide)
        assertTrue(vm.state.value.billsGuide)
        vm.onAction(DevOptionsAction.CloseBillsGuide)
        assertFalse(vm.state.value.billsGuide)
        assertTrue(backend.guidePuts.isEmpty())
    }

    @Test fun `debug reset removes rules when asked, reports counts, and keeps the sheet on failure`() = runVm {
        val vm = vm()
        collect(vm.state)
        vm.onAction(DevOptionsAction.OpenDevReset)
        assertEquals(DevResetForm(), vm.state.value.devReset)

        backend.failNext = AppError.Offline
        vm.onAction(DevOptionsAction.ConfirmDevReset)
        assertEquals(DevResetForm(), vm.state.value.devReset) // still open, not running
        assertNotNull(vm.state.value.message)
        vm.onAction(DevOptionsAction.MessageShown)

        vm.onAction(DevOptionsAction.EditDevReset(DevResetForm(removeRules = true)))
        vm.onAction(DevOptionsAction.ConfirmDevReset)
        assertNull(vm.state.value.devReset)
        assertEquals(0, backend.rulesRepo.rules.value.value.orEmpty().size)
        assertEquals(R.string.accounts_dev_reset_done, (vm.state.value.message!!.text as UiText.Res).id)
        assertTrue(backend.labelsRepo.labels.value.value.orEmpty().isNotEmpty()) // labels kept
    }
}
