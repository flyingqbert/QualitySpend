package com.qualityspend.app.feature.accounts

import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {
    private val backend = FakeBackend()
    private var signedOut = false

    private fun vm() = AccountsViewModel(
        connections = backend.connectionsRepo,
        session = backend.session,
        rules = backend.rulesRepo,
        categories = backend.categories,
        signOut = { signedOut = true },
        plaid = com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(Dispatchers.Main)),
        clock = backend.clock,
    )

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun `maps the sample data like the wireframe`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val s = vm.state.value
        // Needs re-auth sorts first (design review #11).
        assertEquals(listOf("Checking ••0000", "BCU Visa Signature ••4417"), s.connections.map { it.title })
        assertTrue(s.needsAttention)
        assertTrue(s.devicesExpanded) // ≤ 3 devices: open by default
        assertEquals("Baxter Credit Union · via Plaid", s.connections[1].subtitle)
        assertEquals("Last synced 2 min ago · updates arrive automatically", s.connections[1].detail)
        assertEquals(ConnectionState.NeedsReauth, s.connections[0].state)
        assertEquals(3, s.rulesCount)
        assertEquals(7, s.categoriesCount)
        assertEquals("This device · active now", s.devices.first().subtitle)
    }

    @Test fun `fix connection opens Plaid in update mode then reports back`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.onAction(AccountsAction.FixConnection(FakeQualitySpendData.ITEM_SAMPLE))
        val pending = vm.state.value.pendingPlaidLink
        assertEquals(FakeQualitySpendData.ITEM_SAMPLE, pending?.fixItemId)
        vm.onAction(AccountsAction.PlaidLaunched)
        assertNull(vm.state.value.pendingPlaidLink)
        vm.onAction(AccountsAction.PlaidFinished(PlaidLinkOutcome.Success("public-sandbox", null, "Sample bank")))
        val s = vm.state.first { it.message != null }
        assertTrue(s.connections.all { it.state == ConnectionState.Connected })
        assertEquals("Connection fixed. Syncing resumes on every device.", s.message)
    }

    @Test fun `cancelling Plaid Link says nothing`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.onAction(AccountsAction.LinkAnother)
        vm.onAction(AccountsAction.PlaidLaunched)
        vm.onAction(AccountsAction.PlaidFinished(PlaidLinkOutcome.Exited(null)))
        assertNull(vm.state.value.message)
        assertEquals(2, vm.state.value.connections.size)
    }

    @Test fun `pull to refresh syncs everything and reports errors`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.SyncAll)
        assertEquals(AppError.Offline.readMessage, vm.state.value.message)
        assertEquals(false, vm.state.value.syncingAll)
    }

    @Test fun `sign out of this device asks first`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.onAction(AccountsAction.RequestSignOut(SignOutTarget.ThisDevice))
        assertEquals(SignOutTarget.ThisDevice, vm.state.value.confirmSignOut)
        assertTrue(!signedOut)
        vm.onAction(AccountsAction.ConfirmSignOut)
        assertTrue(signedOut)
    }
}
