package com.qualityspend.app.feature.accounts

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.settings.MemoryAccountGroupsStore
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.BalanceAlertSheetItem
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.model.Money
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Account settings' balance alert switch and amount, and the credit limit without Save (custom-amounts.md §3.3, §3.4, §4),
 * and Accounts opened from a balance alert (balance-alerts §3, §4, §7).
 */
class AccountsBalanceAlertsTest : VmTest() {
    private val backend = FakeBackend()
    private val groups = MemoryAccountGroupsStore()
    private val visa = FakeQualitySpendData.ACCOUNT_BCU
    private val checking = FakeQualitySpendData.ACCOUNT_SAMPLE

    private fun vm(handle: SavedStateHandle = SavedStateHandle()) = AccountsViewModel(
        connections = backend.connectionsRepo, session = backend.session, rules = backend.rulesRepo, categories = backend.categories,
        signOut = {}, deleteAccount = { com.qualityspend.shared.core.ApiResult.Ok(Unit) },
        plaid = PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)),
        clock = backend.clock, goals = backend.goals, family = backend.family, prefs = FakeHideBalances(false), groupsStore = groups,
        retirement = backend.retirement, notificationSettings = backend.notificationSettings, savedStateHandle = handle,
    )

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()) = vm(handle).also { collect(it.state) }

    private val AccountsViewModel.control get() = assertIs<BalanceAlertSheetItem.Control>(state.value.accountSettings!!.balanceAlert)

    private fun saved(id: String) = backend.connectionsRepo.connections.value.value!!.flatMap { it.accounts }.first { it.id == id }

    @Test fun `a card's switch turns it off, and on again at 10 percent of the limit`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        assertEquals("When $500 or less of credit is left.", vm.control.description)
        vm.onAction(AccountsAction.SetBalanceAlert(false))
        assertFalse(vm.control.on)
        assertNull(saved(visa).creditAlertLeftCents)
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        assertTrue(vm.control.on)
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
        assertNull(vm.state.value.message)
    }

    @Test fun `checking turns on at 500 dollars, and a failed save rolls back and says why`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        assertFalse(vm.control.on)
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        assertFalse(vm.control.on)
        assertEquals(UiText.Plain("Couldn't save the alert. You're offline. Changes weren't saved."), vm.state.value.message?.text)
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        assertEquals("When a sync brings it below $500.", vm.control.description)
        assertEquals(50_000L, saved(checking).lowBalanceCents)
    }

    @Test fun `the off-for-you note's Turn on saves the switch, and a failure says so`() = runVm {
        backend.notificationSettings.setEnabled(NotificationSwitch.LowBalance, false)
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        assertNull(vm.control.offNote) // only while the alert is on
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        val note = assertNotNull(vm.control.offNote)
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.TurnOnBalanceAlerts(note.switch))
        assertNotNull(vm.control.offNote)
        assertEquals(UiText.Plain("Couldn't turn on alerts. You're offline. Changes weren't saved."), vm.state.value.message?.text)
        vm.onAction(AccountsAction.TurnOnBalanceAlerts(note.switch))
        assertNull(vm.control.offNote)
    }

    @Test fun `a balance alert's tap scrolls to the row once, opening its group`() = runVm {
        groups.value.value = setOf(AccountGroup.CheckingAndSavings.key)
        val handle = SavedStateHandle(mapOf("accountId" to checking))
        val vm = started(handle)
        assertEquals(checking, vm.state.value.revealAccountId)
        assertFalse(AccountGroup.CheckingAndSavings.key in groups.value.value)
        assertNull(vm.state.value.accountSettings)
        assertNull(handle.get<String>("accountId"))
        vm.onAction(AccountsAction.AccountRevealed)
        assertNull(vm.state.value.revealAccountId)
    }

    @Test fun `a gone account just says so`() = runVm {
        val vm = started(SavedStateHandle(mapOf("accountId" to "gone")))
        assertNull(vm.state.value.revealAccountId)
        assertEquals(UiText.Plain("That account isn't in QualitySpend anymore."), vm.state.value.message?.text)
    }

    @Test fun `a member is scrolled to the row too, and gets no alert switch`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = started(SavedStateHandle(mapOf("accountId" to visa)))
        assertTrue(vm.state.value.isMember)
        assertEquals(visa, vm.state.value.revealAccountId)
        assertNull(vm.state.value.accountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.SetBalanceAlert(false))
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
    }

    // ---- The amount field and the credit limit: keyboard Done, blur, close (custom-amounts.md §3.3)

    private val sent get() = backend.settingsSent.toList()

    @Test fun `keyboard Done saves a typed amount once, and blur after it sends nothing more`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        assertEquals("500", vm.control.fieldText)
        vm.onAction(AccountsAction.EditAlertAmount("300.50"))
        assertEquals("300.50", vm.control.fieldText)
        vm.onAction(AccountsAction.SaveAlertAmount) // keyboard Done
        vm.onAction(AccountsAction.SaveAlertAmount) // blur
        assertEquals(listOf(AccountUpdate(creditAlertLeftCents = 30_050)), sent)
        assertEquals("When $300.50 or less of credit is left.", vm.control.description)
        assertEquals("300.50", vm.control.fieldText)
        // The same amount typed again changes nothing.
        vm.onAction(AccountsAction.EditAlertAmount("$300.50"))
        vm.onAction(AccountsAction.SaveAlertAmount)
        assertEquals(1, sent.size)
    }

    @Test fun `bad text shows the field error and sends nothing, editing clears it`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.EditAlertAmount("5000"))
        vm.onAction(AccountsAction.SaveAlertAmount)
        assertEquals("Enter an amount less than the $5,000.00 limit.", vm.control.fieldError)
        assertEquals("When $500 or less of credit is left.", vm.control.description)
        vm.onAction(AccountsAction.EditAlertAmount(""))
        assertNull(vm.control.fieldError)
        vm.onAction(AccountsAction.SaveAlertAmount)
        assertEquals("Enter an amount, or turn the alert off.", vm.control.fieldError)
        assertTrue(sent.isEmpty())
        assertNull(vm.state.value.message)
    }

    @Test fun `closing with bad text closes the sheet and Accounts says it wasn't saved`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.EditAlertAmount("abc"))
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertNull(vm.state.value.accountSettings)
        assertEquals(UiText.Plain("Alert amount not saved. Enter an amount like 500 or 500.50."), vm.state.value.message?.text)
        assertTrue(sent.isEmpty())
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
    }

    @Test fun `closing with a good amount saves it`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        vm.onAction(AccountsAction.EditAlertAmount("250"))
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertEquals(listOf(AccountUpdate(lowBalanceCents = 50_000), AccountUpdate(lowBalanceCents = 25_000)), sent)
        assertEquals(25_000L, saved(checking).lowBalanceCents)
        assertNull(vm.state.value.message)
    }

    @Test fun `a failed amount save rolls back, keeps the typed text with the reason, and Done again retries`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.EditAlertAmount("300"))
        vm.onAction(AccountsAction.SaveAlertAmount)
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
        assertEquals("When $500 or less of credit is left.", vm.control.description)
        assertEquals("300", vm.control.fieldText)
        assertEquals(AppError.Offline.message, vm.control.fieldError)
        assertNull(vm.state.value.message)
        vm.onAction(AccountsAction.SaveAlertAmount)
        assertEquals(30_000L, saved(visa).creditAlertLeftCents)
        assertNull(vm.control.fieldError)
    }

    @Test fun `a close-time save that fails says so on Accounts`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        val gate = CompletableDeferred<Unit>()
        backend.settingsSaveGate = gate
        vm.onAction(AccountsAction.EditAlertAmount("300"))
        vm.onAction(AccountsAction.CloseAccountSettings)
        backend.failNext = AppError.Offline
        gate.complete(Unit)
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
        assertEquals(UiText.Plain("Couldn't save the alert. You're offline. Changes weren't saved."), vm.state.value.message?.text)
    }

    @Test fun `turned off and on again in the sheet, it comes back at the amount it held`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.EditAlertAmount("300"))
        vm.onAction(AccountsAction.SaveAlertAmount)
        vm.onAction(AccountsAction.SetBalanceAlert(false))
        vm.onAction(AccountsAction.SetBalanceAlert(true))
        assertEquals(30_000L, saved(visa).creditAlertLeftCents)
        assertEquals("300", vm.control.fieldText)
    }

    @Test fun `an amount queued behind the switch turning off is never sent`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        val gate = CompletableDeferred<Unit>()
        backend.settingsSaveGate = gate
        vm.onAction(AccountsAction.EditCreditLimit("6000"))
        vm.onAction(AccountsAction.SaveCreditLimit) // in flight
        vm.onAction(AccountsAction.EditAlertAmount("300"))
        vm.onAction(AccountsAction.SaveAlertAmount) // queued
        vm.onAction(AccountsAction.SetBalanceAlert(false)) // replaces it
        gate.complete(Unit)
        assertEquals(listOf(AccountUpdate(creditLimitCents = 600_000), AccountUpdate(clearCreditAlert = true)), sent)
        assertNull(saved(visa).creditAlertLeftCents)
        assertFalse(vm.control.on)
    }

    @Test fun `a limit and an amount typed then closed reach the server in order, the amount checked against the new limit`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        val gate = CompletableDeferred<Unit>()
        backend.settingsSaveGate = gate
        vm.onAction(AccountsAction.EditCreditLimit("8,000"))
        vm.onAction(AccountsAction.EditAlertAmount("6000")) // over the bank's $5,000, under the typed $8,000
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertNull(vm.state.value.message)
        gate.complete(Unit)
        assertEquals(listOf(AccountUpdate(creditLimitCents = 800_000), AccountUpdate(creditAlertLeftCents = 600_000)), sent)
        assertEquals(Money(800_000) to 600_000L, saved(visa).manualCreditLimit to saved(visa).creditAlertLeftCents)
    }

    @Test fun `the credit limit saves on Done with no Save state, cleared removes it, bad text on close says so`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.EditCreditLimit("3,000"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertEquals(Money(300_000), saved(visa).manualCreditLimit)
        assertEquals("3000.00", vm.state.value.accountSettings!!.form.limitText)
        // Lowered under the $500 amount? No: $3,000 is above it. Lower it under: the alert is Paused, the amount kept.
        vm.onAction(AccountsAction.EditCreditLimit("400"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertTrue(vm.control.paused)
        assertEquals("Paused: the amount isn't less than the $400.00 limit.", vm.control.description)
        assertEquals(50_000L, saved(visa).creditAlertLeftCents)
        vm.onAction(AccountsAction.EditCreditLimit(""))
        vm.onAction(AccountsAction.SaveCreditLimit) // blur on an empty field = Remove limit
        assertNull(saved(visa).manualCreditLimit)
        vm.onAction(AccountsAction.EditCreditLimit("0"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertEquals("Enter a limit like 5,000", vm.state.value.accountSettings!!.form.limitError)
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertEquals(UiText.Plain("Credit limit not saved. Enter a limit like 5,000"), vm.state.value.message?.text)
        assertEquals(3, sent.size)
    }

    @Test fun `a failed limit save puts the typed text back with the reason`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.EditCreditLimit("3000"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertNull(saved(visa).manualCreditLimit)
        val form = vm.state.value.accountSettings!!.form
        assertEquals("3000" to AppError.Offline.message, form.limitText to form.limitError)
        vm.onAction(AccountsAction.ClearCreditLimit) // nothing saved to remove
        assertTrue(sent.isEmpty())
    }
}
