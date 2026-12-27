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

/** Account settings' balance alert switch (custom-amounts.md C1), and Accounts opened from a balance alert (balance-alerts §3, §4, §7). */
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
}
