package com.qualityspend.app.feature.overview

import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.MemoryBanksExpandedStore
import com.qualityspend.shared.repo.ConnectionsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Overview's connected banks summary (design/connected-banks/plan.md §8): toggle, 1 ↔ 2 banks, role change, Fix error. */
class OverviewBanksTest : VmTest() {
    private val store = MemoryBanksExpandedStore()

    private fun TestScope.started(b: FakeBackend, connections: ConnectionsRepository = b.connectionsRepo) = OverviewViewModel(
        b.overview, b.transactions, connections, b.categories, b.labelsRepo,
        PlaidLinkController(connections, CoroutineScope(Dispatchers.Main)), b.clock, b.goals, b.retirement, b.session,
        FakeHideBalances(false), store, upcoming = b.upcoming, ticker = b.dateTicker,
    ).also { collect(it.state) }

    @Test fun `2 banks show the summary, collapsed, with the re-auth bank pinned`() = runVm {
        val vm = started(FakeBackend())
        val banks = assertNotNull(vm.state.value.banks)
        assertEquals("2 banks connected", banks.title)
        assertEquals("1 of 2 needs attention", banks.status)
        assertEquals(listOf(FakeQualitySpendData.ITEM_SAMPLE), banks.pinned.map { it.id })
        assertFalse(vm.state.value.banksExpanded)
        // Re-auth first, as on Accounts.
        assertEquals(FakeQualitySpendData.ITEM_SAMPLE, vm.state.value.connections.first().id)
    }

    @Test fun `toggle is remembered for Overview only`() = runVm {
        val vm = started(FakeBackend())
        vm.onAction(OverviewAction.ToggleBanks)
        assertTrue(vm.state.value.banksExpanded)
        assertEquals(setOf(BanksScreen.Overview), store.value.value)
        vm.onAction(OverviewAction.ToggleBanks)
        assertFalse(vm.state.value.banksExpanded)
        assertEquals(emptySet(), store.value.value)
    }

    @Test fun `Manage banks opens Accounts' summary, Overview's stays as it was`() = runVm {
        val vm = started(FakeBackend())
        vm.onAction(OverviewAction.ManageBanks)
        assertFalse(vm.state.value.banksExpanded)
        assertEquals(setOf(BanksScreen.Accounts), store.value.value)
        // Already open: stays open (never a toggle).
        vm.onAction(OverviewAction.ManageBanks)
        assertEquals(setOf(BanksScreen.Accounts), store.value.value)
    }

    @Test fun `1 to 2 banks swaps to the summary in the stored state, 2 to 1 back with the flag kept`() = runVm {
        store.value.value = setOf(BanksScreen.Overview)
        val data = FakeQualitySpendData(includeReauthExample = false)
        val b = FakeBackend(data)
        val vm = started(b)
        assertNull(vm.state.value.banks)
        val linked = b.connectionsRepo.exchange("public-sandbox", null, "Second bank", emptyList())
        b.overview.refresh(data.month)
        assertNotNull(vm.state.value.banks)
        assertTrue(vm.state.value.banksExpanded)
        b.connectionsRepo.remove((linked as ApiResult.Ok).value.id)
        b.overview.refresh(data.month)
        assertNull(vm.state.value.banks)
        assertEquals(1, vm.state.value.connections.size)
        assertEquals(setOf(BanksScreen.Overview), store.value.value)
    }

    @Test fun `role change adds and removes Fix live, flag untouched`() = runVm {
        val b = FakeBackend()
        val vm = started(b)
        vm.onAction(OverviewAction.ToggleBanks)
        assertTrue(assertNotNull(vm.state.value.banks).showFix)
        b.setFamily(b.data.memberFamily)
        val member = assertNotNull(vm.state.value.banks)
        assertFalse(member.showFix)
        assertEquals(1, member.ownerNoteCount)
        b.setFamily(b.data.soloFamily)
        assertTrue(assertNotNull(vm.state.value.banks).showFix)
        assertTrue(vm.state.value.banksExpanded)
    }

    @Test fun `a pinned Fix whose link token fails says why and the row stays`() = runVm {
        val b = FakeBackend()
        val failing = object : ConnectionsRepository by b.connectionsRepo {
            override suspend fun createLinkToken(fixItemId: String?, androidPackageName: String?) = ApiResult.Err(AppError.Offline)
        }
        val vm = started(b, failing)
        vm.onAction(OverviewAction.FixConnection(FakeQualitySpendData.ITEM_SAMPLE))
        assertNull(vm.state.value.linkPreparing)
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
        assertEquals(listOf(FakeQualitySpendData.ITEM_SAMPLE), assertNotNull(vm.state.value.banks).pinned.map { it.id })
    }
}
