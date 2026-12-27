package com.qualityspend.app.feature.accounts

import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.app.core.settings.MemoryAccountGroupsStore
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** `AccountsRoute(fixConnectionId)` from a re-auth notification's Fix connection (events.md §2.2). */
class AccountsFixFromNotificationTest : VmTest() {
    private val backend = FakeBackend()

    private fun vm(handle: SavedStateHandle) = AccountsViewModel(
        connections = backend.connectionsRepo,
        session = backend.session,
        rules = backend.rulesRepo,
        categories = backend.categories,
        signOut = {},
        deleteAccount = { com.qualityspend.shared.core.ApiResult.Ok(Unit) },
        plaid = PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)),
        clock = backend.clock,
        goals = backend.goals,
        family = backend.family,
        prefs = FakeHideBalances(false),
        groupsStore = MemoryAccountGroupsStore(),
        retirement = backend.retirement, notificationSettings = backend.notificationSettings,
        savedStateHandle = handle,
    )

    @Test fun `a broken bank launches its update flow once`() = runVm {
        val handle = SavedStateHandle(mapOf("fixConnectionId" to FakeQualitySpendData.ITEM_SAMPLE))
        val vm = vm(handle); collect(vm.state)
        assertEquals(FakeQualitySpendData.ITEM_SAMPLE, vm.state.value.pendingPlaidLink?.fixItemId)
        assertNull(handle.get<String>("fixConnectionId"))
    }

    @Test fun `a bank fixed meanwhile says it's connected again, without Link`() = runVm {
        val vm = vm(SavedStateHandle(mapOf("fixConnectionId" to FakeQualitySpendData.ITEM_BCU))); collect(vm.state)
        assertNull(vm.state.value.pendingPlaidLink)
        assertNull(vm.state.value.preparingLinkFor)
        assertEquals(UiText.Plain(NotificationCopy.reconnected("Baxter Credit Union")), vm.state.value.message?.text)
    }

    @Test fun `an unknown connection just shows Accounts`() = runVm {
        val vm = vm(SavedStateHandle(mapOf("fixConnectionId" to "gone"))); collect(vm.state)
        assertNull(vm.state.value.pendingPlaidLink)
        assertNull(vm.state.value.message)
    }
}
