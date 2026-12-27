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

/** Account settings' balance alert row and level list, and Accounts opened from a balance alert (balance-alerts §3, §4, §7). */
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

    private val AccountsViewModel.row get() = assertIs<BalanceAlertSheetItem.Row>(state.value.accountSettings!!.balanceAlert)

    @Test fun `a card's level list opens in the sheet, a tap saves and goes back`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        assertEquals("90%", vm.row.trailing)
        vm.onAction(AccountsAction.OpenBalanceAlert)
        val list = assertNotNull(vm.state.value.nearLimitList)
        assertNull(vm.state.value.lowBalanceList)
        assertEquals(4, list.selectedIndex)
        assertNull(list.offNote)
        vm.onAction(AccountsAction.PickNearLimit(80))
        assertNull(vm.state.value.nearLimitList)
        assertFalse(vm.state.value.alertListOpen)
        assertEquals("80%", vm.row.trailing)
        assertNull(vm.state.value.message)
    }

    @Test fun `a failed save rolls back and says why`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        assertEquals("Off", vm.row.trailing)
        vm.onAction(AccountsAction.OpenBalanceAlert)
        assertNotNull(vm.state.value.lowBalanceList)
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.PickLowBalance(50_000))
        assertEquals("Off", vm.row.trailing)
        assertEquals(UiText.Plain("Couldn't save the alert. You're offline. Changes weren't saved."), vm.state.value.message?.text)
    }

    @Test fun `the off-for-you note's Turn on saves the switch, and a failure says so`() = runVm {
        backend.notificationSettings.setEnabled(NotificationSwitch.LowBalance, false)
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(checking))
        vm.onAction(AccountsAction.OpenBalanceAlert)
        val note = assertNotNull(vm.state.value.lowBalanceList?.offNote)
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.TurnOnBalanceAlerts(note.switch))
        assertNotNull(vm.state.value.lowBalanceList?.offNote)
        assertEquals(UiText.Plain("Couldn't turn on alerts. You're offline. Changes weren't saved."), vm.state.value.message?.text)
        vm.onAction(AccountsAction.TurnOnBalanceAlerts(note.switch))
        assertNull(vm.state.value.lowBalanceList?.offNote)
        assertNotNull(vm.state.value.lowBalanceList)
    }

    @Test fun `closing the sheet closes the list, and a card without a limit has no list`() = runVm {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.OpenBalanceAlert)
        vm.onAction(AccountsAction.CloseBalanceAlert)
        assertNull(vm.state.value.nearLimitList)
        assertNotNull(vm.state.value.accountSettings)
        vm.onAction(AccountsAction.OpenBalanceAlert)
        vm.onAction(AccountsAction.CloseAccountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        assertNull(vm.state.value.nearLimitList)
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

    @Test fun `a member is scrolled to the row too, and gets no alert row or list`() = runVm {
        backend.setFamily(backend.data.memberFamily)
        val vm = started(SavedStateHandle(mapOf("accountId" to visa)))
        assertTrue(vm.state.value.isMember)
        assertEquals(visa, vm.state.value.revealAccountId)
        assertNull(vm.state.value.accountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(visa))
        vm.onAction(AccountsAction.OpenBalanceAlert)
        vm.onAction(AccountsAction.PickNearLimit(50))
        assertNull(vm.state.value.nearLimitList)
        assertEquals(90, backend.connectionsRepo.connections.value.value!!.flatMap { it.accounts }.first { it.id == visa }.creditAlertPercent)
    }
}
