package com.qualityspend.app.feature.accounts

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.settings.MemoryAccountGroupsStore
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.MemoryBanksExpandedStore
import com.qualityspend.shared.repo.ConnectionsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Accounts' connected banks summary (design/connected-banks/plan.md §8). */
class AccountsBanksTest : VmTest() {
    private val store = MemoryBanksExpandedStore()

    private fun TestScope.started(b: FakeBackend, connections: ConnectionsRepository = b.connectionsRepo) = AccountsViewModel(
        connections = connections,
        session = b.session,
        rules = b.rulesRepo,
        categories = b.categories,
        signOut = {},
        deleteAccount = { ApiResult.Ok(Unit) },
        plaid = PlaidLinkController(connections, CoroutineScope(Dispatchers.Main)),
        clock = b.clock,
        goals = b.goals,
        family = b.family,
        prefs = FakeHideBalances(false),
        groupsStore = MemoryAccountGroupsStore(),
        retirement = b.retirement, notificationSettings = b.notificationSettings,
        banksStore = store,
    ).also { collect(it.state) }

    @Test fun `2 banks show the summary, collapsed, re-auth pinned, not syncing`() = runVm {
        val vm = started(FakeBackend())
        val banks = assertNotNull(vm.state.value.banks)
        assertEquals("2 banks connected", banks.title)
        assertEquals("1 of 2 needs attention", banks.status)
        assertEquals(listOf(FakeQualitySpendData.ITEM_SAMPLE), banks.pinned.map { it.id })
        assertFalse(vm.state.value.banksExpanded)
        assertEquals("synced 2 min ago", banks.detail)
    }

    @Test fun `toggle is remembered for Accounts only`() = runVm {
        store.value.value = setOf(BanksScreen.Overview)
        val vm = started(FakeBackend())
        assertFalse(vm.state.value.banksExpanded)
        vm.onAction(AccountsAction.ToggleBanks)
        assertTrue(vm.state.value.banksExpanded)
        assertEquals(setOf(BanksScreen.Overview, BanksScreen.Accounts), store.value.value)
        vm.onAction(AccountsAction.ToggleBanks)
        assertEquals(setOf(BanksScreen.Overview), store.value.value)
    }

    @Test fun `1 to 2 banks swaps to the summary in the stored state, 2 to 1 back with the flag kept`() = runVm {
        store.value.value = setOf(BanksScreen.Accounts)
        val b = FakeBackend(FakeQualitySpendData(includeReauthExample = false))
        val vm = started(b)
        assertNull(vm.state.value.banks)
        val linked = b.connectionsRepo.exchange("public-sandbox", null, "Second bank", emptyList())
        assertNotNull(vm.state.value.banks)
        assertTrue(vm.state.value.banksExpanded)
        b.connectionsRepo.remove((linked as ApiResult.Ok).value.id)
        assertNull(vm.state.value.banks)
        assertEquals(1, vm.state.value.connections.size)
        assertEquals(setOf(BanksScreen.Accounts), store.value.value)
    }

    @Test fun `role change adds and removes Fix live, flag untouched`() = runVm {
        val b = FakeBackend()
        val vm = started(b)
        vm.onAction(AccountsAction.ToggleBanks)
        assertTrue(assertNotNull(vm.state.value.banks).showFix)
        b.setFamily(b.data.memberFamily)
        val member = assertNotNull(vm.state.value.banks)
        assertFalse(member.showFix)
        assertEquals(1, member.ownerNoteCount)
        b.setFamily(b.data.soloFamily)
        assertTrue(assertNotNull(vm.state.value.banks).showFix)
        assertTrue(vm.state.value.banksExpanded)
    }

    @Test fun `Sync all banks shows while one bank is Connected and syncs them all`() = runVm {
        val b = FakeBackend()
        val gate = CompletableDeferred<Unit>()
        val slow = object : ConnectionsRepository by b.connectionsRepo {
            override suspend fun syncAll(): ApiResult<SyncResult> { gate.await(); return b.connectionsRepo.syncAll() }
        }
        val vm = started(b, slow)
        assertTrue(assertNotNull(vm.state.value.banks).showSyncAll)
        vm.onAction(AccountsAction.SyncAll)
        assertTrue(vm.state.value.syncingAll)
        gate.complete(Unit)
        assertFalse(vm.state.value.syncingAll)
        assertNotNull(vm.state.value.message)
    }

    @Test fun `one bank's Sync now makes the summary say syncing, warning kept`() = runVm {
        val b = FakeBackend()
        val gate = CompletableDeferred<Unit>()
        val slow = object : ConnectionsRepository by b.connectionsRepo {
            override suspend fun syncNow(itemId: String): ApiResult<SyncResult> { gate.await(); return b.connectionsRepo.syncNow(itemId) }
        }
        val vm = started(b, slow)
        vm.onAction(AccountsAction.SyncNow(FakeQualitySpendData.ITEM_BCU))
        assertEquals(FakeQualitySpendData.ITEM_BCU, vm.state.value.syncingItemId)
        assertFalse(vm.state.value.syncingAll)
        val banks = assertNotNull(vm.state.value.banks)
        assertEquals("1 of 2 needs attention", banks.status)
        assertEquals("syncing…", banks.detail)
        gate.complete(Unit)
        assertEquals("synced 2 min ago", assertNotNull(vm.state.value.banks).detail)
    }

    @Test fun `a pinned Fix whose link token fails says why and the row stays`() = runVm {
        val b = FakeBackend()
        val failing = object : ConnectionsRepository by b.connectionsRepo {
            override suspend fun createLinkToken(fixItemId: String?, androidPackageName: String?) = ApiResult.Err(AppError.Offline)
        }
        val vm = started(b, failing)
        vm.onAction(AccountsAction.FixConnection(FakeQualitySpendData.ITEM_SAMPLE))
        assertNull(vm.state.value.preparingLinkFor)
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
        assertEquals(listOf(FakeQualitySpendData.ITEM_SAMPLE), assertNotNull(vm.state.value.banks).pinned.map { it.id })
    }
}
