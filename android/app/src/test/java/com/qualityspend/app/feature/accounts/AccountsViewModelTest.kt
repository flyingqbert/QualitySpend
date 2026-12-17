package com.qualityspend.app.feature.accounts
import com.qualityspend.shared.display.toCardModel

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.R
import kotlin.test.assertNotNull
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsViewModelTest {
    private val backend = FakeBackend()
    private var signedOut = false
    private val prefs = com.qualityspend.app.feature.common.FakeHideBalances(false)
    private val groups = com.qualityspend.app.core.settings.MemoryAccountGroupsStore()
    private var deleteResult: com.qualityspend.shared.core.ApiResult<Unit> = com.qualityspend.shared.core.ApiResult.Ok(Unit)

    private fun vm(backend: FakeBackend = this.backend) = AccountsViewModel(
        connections = backend.connectionsRepo,
        session = backend.session,
        rules = backend.rulesRepo,
        categories = backend.categories,
        signOut = { signedOut = true },
        deleteAccount = { deleteResult },
        plaid = com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(Dispatchers.Main)),
        clock = backend.clock,
        goals = backend.goals,
        family = backend.family,
        prefs = prefs,
        groupsStore = groups,
        retirement = backend.retirement,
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
        assertTrue(s.devicesExpanded) // open by default: grouping keeps it short
        assertEquals("Baxter Credit Union · via Plaid", s.connections[1].subtitle)
        assertEquals("Last synced 2 min ago · updates arrive automatically", s.connections[1].detail)
        assertEquals(ConnectionState.NeedsReauth, s.connections[0].state)
        assertEquals(3, s.rulesCount)
        assertEquals(7, s.categoriesCount)
        assertEquals("This device · active now", s.devices?.current?.subtitle)
        // Web's 4 browsers grouped (collapsed); the Pixel Tablet and iPhone are lone rows.
        assertEquals(listOf("Web", "iPhone", "Pixel Tablet"), s.devices?.entries?.map { it.label() })
        assertEquals(7, s.devices?.total)
        assertTrue(s.expandedDeviceGroups.isEmpty())
    }

    private fun com.qualityspend.shared.display.DeviceEntry.label() = when (this) {
        is com.qualityspend.shared.display.DeviceEntry.Single -> row.name
        is com.qualityspend.shared.display.DeviceEntry.Group -> title
    }

    /** The fake session, with sign-outs and refreshes replaced where a test needs the server to say something else. */
    private class ScriptedSession(
        private val base: com.qualityspend.shared.repo.SessionRepository,
        private val othersResult: (() -> ApiResult<Int>)? = null,
    ) : com.qualityspend.shared.repo.SessionRepository by base {
        var refreshes = 0
        var othersPlatform: com.qualityspend.shared.auth.DevicePlatform? = null
        override suspend fun refreshDevices() = base.refreshDevices().also { refreshes++ }
        override suspend fun signOutOtherDevices(platform: com.qualityspend.shared.auth.DevicePlatform?): ApiResult<Int> {
            othersPlatform = platform
            val scripted = othersResult ?: return base.signOutOtherDevices(platform)
            base.signOutOtherDevices(platform) // the rows leave, as they would optimistically
            return scripted()
        }
    }

    private fun vm(session: com.qualityspend.shared.repo.SessionRepository) = AccountsViewModel(
        connections = backend.connectionsRepo,
        session = session,
        rules = backend.rulesRepo,
        categories = backend.categories,
        signOut = { signedOut = true },
        deleteAccount = { deleteResult },
        plaid = com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(Dispatchers.Main)),
        clock = backend.clock,
        goals = backend.goals,
        family = backend.family,
        prefs = prefs,
        groupsStore = groups,
        retirement = backend.retirement,
    )

    private fun webGroup(vm: AccountsViewModel) =
        vm.state.value.devices!!.entries.filterIsInstance<com.qualityspend.shared.display.DeviceEntry.Group>().single()

    @Test fun `account groups - cards and loans first, all open, a toggle closes one and is remembered`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val groups = vm.state.value.accountGroups!!
        assertEquals(listOf("Cards and loans", "Checking and savings"), groups.map { it.title })
        assertEquals(listOf("1 account", "1 account"), groups.map { it.countText })
        assertTrue(groups.all { it.expanded })
        assertEquals(listOf("BCU Visa Signature ••4417"), groups[0].rows.map { it.value.title })
        vm.onAction(AccountsAction.ToggleAccountGroup("cards_loans"))
        assertEquals(setOf("cards_loans"), this@AccountsViewModelTest.groups.value.value)
        assertEquals(listOf(false, true), vm.state.value.accountGroups!!.map { it.expanded })
        // Rows stay in the state (Hide balances, settings) whether or not their group is open.
        assertEquals(2, vm.state.value.activeAccounts.size)
        vm.onAction(AccountsAction.ToggleAccountGroup("cards_loans"))
        assertTrue(vm.state.value.accountGroups!!.all { it.expanded })
    }

    @Test fun `a device group opens and closes`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val web = com.qualityspend.shared.auth.DevicePlatform.Web
        vm.onAction(AccountsAction.ToggleDeviceGroup(web))
        assertEquals(setOf(web), vm.state.value.expandedDeviceGroups)
        vm.onAction(AccountsAction.ToggleDeviceGroup(web))
        assertTrue(vm.state.value.expandedDeviceGroups.isEmpty())
    }

    @Test fun `signing out one device says so and refreshes the list`() = runTest {
        val session = ScriptedSession(backend.session)
        val vm = vm(session)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val before = session.refreshes
        vm.onAction(AccountsAction.RequestSignOut(SignOutTarget.OtherDevice(FakeQualitySpendData.DEVICE_IPHONE, "iPhone")))
        vm.onAction(AccountsAction.ConfirmSignOut)
        assertNull(vm.state.value.confirmSignOut)
        assertEquals(UiText.res(R.string.accounts_device_signed_out, "iPhone"), vm.state.value.message?.text)
        assertEquals(before + 1, session.refreshes)
        assertTrue(vm.state.value.devices!!.entries.none { it.label() == "iPhone" })
    }

    @Test fun `a group sign-out reports the server's count, not the rows removed`() = runTest {
        val session = ScriptedSession(backend.session) { ApiResult.Ok(2) }
        val vm = vm(session)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val bulk = webGroup(vm).signOutAll
        assertEquals(4, bulk.count)
        vm.onAction(AccountsAction.RequestSignOut(SignOutTarget.Platform(bulk)))
        vm.onAction(AccountsAction.ConfirmSignOut)
        assertEquals(com.qualityspend.shared.auth.DevicePlatform.Web, session.othersPlatform)
        assertEquals(UiText.Plain("2 browsers signed out."), vm.state.value.message?.text)
        assertTrue(vm.state.value.devices!!.entries.none { it.label() == "Web" })
    }

    @Test fun `a sign-out that finds nothing left says they were already signed out`() = runTest {
        val vm = vm(ScriptedSession(backend.session) { ApiResult.Ok(0) })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.onAction(AccountsAction.RequestSignOut(SignOutTarget.Platform(webGroup(vm).signOutAll)))
        vm.onAction(AccountsAction.ConfirmSignOut)
        assertEquals(UiText.Plain("Those devices were already signed out."), vm.state.value.message?.text)
    }

    @Test fun `a failed group sign-out keeps every row and says why`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val web = com.qualityspend.shared.auth.DevicePlatform.Web
        vm.onAction(AccountsAction.ToggleDeviceGroup(web))
        val before = vm.state.value.devices
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.RequestSignOut(SignOutTarget.Platform(webGroup(vm).signOutAll)))
        vm.onAction(AccountsAction.ConfirmSignOut)
        assertEquals(before, vm.state.value.devices)
        assertEquals(setOf(web), vm.state.value.expandedDeviceGroups)
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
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
        assertEquals(UiText.res(R.string.accounts_fixed), s.message?.text)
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
        assertEquals(UiText.Plain(AppError.Offline.readMessage), vm.state.value.message?.text)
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

    private fun rows(vm: AccountsViewModel) = vm.state.value.connections.flatMap { it.accounts }

    @Test fun `manage Plaid accounts opens and closes the sheet and summarises active accounts`() = runTest {
        val backend = FakeBackend(FakeQualitySpendData(includeBcuChecking = true))
        val vm = vm(backend)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val chk = FakeQualitySpendData.ACCOUNT_BCU_CHECKING
        assertFalse(vm.state.value.manageAccountsOpen)
        assertEquals("3 of 3 accounts active", vm.state.value.activeAccountsSummary)

        // One tap opens the sheet; one more changes an account, and the sheet stays open.
        vm.onAction(AccountsAction.OpenManageAccounts)
        assertTrue(vm.state.value.manageAccountsOpen)
        assertEquals(listOf("Sample bank", "Baxter Credit Union"), vm.state.value.connections.map { it.name })
        vm.onAction(AccountsAction.SetAccountShown(chk, false))
        val s = vm.state.value
        assertTrue(s.manageAccountsOpen)
        assertEquals("2 of 3 accounts active", s.activeAccountsSummary)
        // Balance rows: shown accounts only, in card order.
        assertEquals(listOf("Checking ••0000", "BCU Visa Signature ••4417"), s.activeAccounts.map { it.value.title })
        assertEquals("$4,587.62 available of $5,000.00", s.activeAccounts.last().value.detailText)
        assertEquals("Manage Plaid accounts, 2 of 3 active", s.manageAccountsLabel)

        // Done (or close / swipe down) closes it; the change sticks.
        vm.onAction(AccountsAction.CloseManageAccounts)
        assertFalse(vm.state.value.manageAccountsOpen)
        assertFalse(rows(vm).first { it.id == chk }.shown)
    }

    @Test fun `debug reset removes rules when asked, reports counts, and keeps the sheet on failure`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.onAction(AccountsAction.OpenDevReset)
        assertEquals(DevResetForm(), vm.state.value.devReset)

        backend.failNext = com.qualityspend.shared.core.AppError.Offline
        vm.onAction(AccountsAction.ConfirmDevReset)
        assertEquals(DevResetForm(), vm.state.value.devReset) // still open, not running
        assertNotNull(vm.state.value.message)
        vm.onAction(AccountsAction.MessageShown)

        vm.onAction(AccountsAction.EditDevReset(DevResetForm(removeRules = true)))
        vm.onAction(AccountsAction.ConfirmDevReset)
        assertNull(vm.state.value.devReset)
        assertEquals(0, vm.state.value.rulesCount)
        assertEquals(R.string.accounts_dev_reset_done, (vm.state.value.message!!.text as UiText.Res).id)
        assertTrue(backend.labelsRepo.labels.value.value.orEmpty().isNotEmpty()) // labels kept
    }

    @Test fun `account settings toggle Overview and validate, save and remove a credit limit`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val bcu = com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_BCU
        vm.onAction(AccountsAction.OpenAccountSettings(bcu))
        val s = assertNotNull(vm.state.value.accountSettings)
        assertTrue(s.canSetLimit && s.inOverview && s.shown)

        vm.onAction(AccountsAction.SetAccountInOverview(bcu, false))
        assertFalse(vm.state.value.accountSettings!!.inOverview)
        assertTrue(vm.state.value.activeAccounts.first { it.value.id == bcu }.value.notInOverview)

        // A card offers "Pending charges come in reversed"; it's off until turned on.
        assertTrue(s.canReversePending && !s.pendingReversed)
        vm.onAction(AccountsAction.SetPendingReversed(bcu, true))
        assertTrue(vm.state.value.accountSettings!!.pendingReversed)

        vm.onAction(AccountsAction.EditCreditLimit("abc"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertNotNull(vm.state.value.accountSettings!!.form.limitError)
        vm.onAction(AccountsAction.EditCreditLimit("5,000"))
        assertNull(vm.state.value.accountSettings!!.form.limitError)
        vm.onAction(AccountsAction.SaveCreditLimit)
        assertEquals("5000.00", vm.state.value.accountSettings!!.savedLimit)
        assertFalse(vm.state.value.accountSettings!!.limitChanged)
        vm.onAction(AccountsAction.ClearCreditLimit)
        assertNull(vm.state.value.accountSettings!!.savedLimit)

        vm.onAction(AccountsAction.CloseAccountSettings)
        assertNull(vm.state.value.accountSettings)
    }

    @Test fun `a connection with several accounts is titled by its bank, one account by its own name`() {
        val data = com.qualityspend.shared.fake.FakeQualitySpendData(includeBcuChecking = true)
        val multi = data.bcu.toCardModel(data.now)
        assertEquals("Baxter Credit Union", multi.title)
        assertEquals("via Plaid · 2 accounts", multi.subtitle)
        val one = data.sampleBank.toCardModel(data.now)
        assertEquals("Checking ••0000", one.title)
        assertTrue(one.subtitle.endsWith("· via Plaid"))
    }

    @Test fun `active accounts summary`() {
        val s = AccountsUiState(activeAccountCount = 5, totalAccountCount = 9)
        assertEquals("5 of 9 accounts active", s.activeAccountsSummary)
        assertEquals("1 of 1 account active", AccountsUiState(activeAccountCount = 1, totalAccountCount = 1).activeAccountsSummary)
    }

    @Test fun `show in QualitySpend toggles optimistically, rolls back on failure, and keeps one account shown`() = runTest {
        // One BCU login with two accounts (all shown by default), no other connections.
        val backend = FakeBackend(FakeQualitySpendData(includeReauthExample = false, includeBcuChecking = true))
        val vm = vm(backend)
        val visa = backend.data.bcuVisa
        val chk = FakeQualitySpendData.ACCOUNT_BCU_CHECKING
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val before = rows(vm)
        assertEquals(listOf("BCU Visa Signature ••4417", "BCU Checking ••0921"), before.map { it.title })
        assertEquals("Show BCU Visa Signature ••4417 in QualitySpend", before[0].accessibilityLabel)
        assertEquals("Credit card", before[0].typeLabel)
        assertTrue(before.all { it.shown && it.canToggle && it.stateDescription == null })

        // Hide checking: the visa is now the last one shown, so its switch locks and says why.
        vm.onAction(AccountsAction.SetAccountShown(chk, false))
        val hidden = rows(vm)
        assertFalse(hidden.first { it.id == chk }.shown)
        assertTrue(hidden.first { it.id == chk }.canToggle)
        val lastShown = hidden.first { it.id == visa.id }
        assertFalse(lastShown.canToggle)
        assertEquals("On. Can't turn off: at least one account must stay in QualitySpend", lastShown.stateDescription)

        // Trying to hide the last one anyway does nothing.
        vm.onAction(AccountsAction.SetAccountShown(visa.id, false))
        assertTrue(rows(vm).first { it.id == visa.id }.shown)

        // A failed change rolls back and says so.
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.SetAccountShown(chk, true))
        val s = vm.state.first { it.message != null }
        assertFalse(rows(vm).first { it.id == chk }.shown)
        assertEquals(UiText.Plain(AppError.Offline.message), s.message?.text)

        // Turn it back on.
        vm.onAction(AccountsAction.SetAccountShown(chk, true))
        assertTrue(rows(vm).all { it.shown && it.canToggle })
    }

    @Test fun `delete account confirms in a sheet and reports a failure`() = runTest {
        backend.setFamily(backend.data.soloFamily) // nobody else's data at stake (see the family tests)
        val vm = vm()
        vm.onAction(AccountsAction.OpenDeleteAccount)
        assertEquals(DeleteAccountForm(), vm.state.first { it.deleteAccount != null }.deleteAccount)

        deleteResult = ApiResult.Err(AppError.Offline)
        vm.onAction(AccountsAction.ConfirmDeleteAccount)
        val failed = vm.state.first { it.message != null }
        assertEquals(DeleteAccountForm(deleting = false), failed.deleteAccount) // sheet stays open to retry
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), failed.message?.text)

        // Success signs this device out elsewhere (SessionController); the sheet just stays busy.
        deleteResult = ApiResult.Ok(Unit)
        vm.onAction(AccountsAction.ConfirmDeleteAccount)
        assertEquals(DeleteAccountForm(deleting = true), vm.state.first { it.deleteAccount?.deleting == true }.deleteAccount)
        vm.onAction(AccountsAction.CloseDeleteAccount) // can't close mid-delete
        assertEquals(DeleteAccountForm(deleting = true), vm.state.first { it.deleteAccount != null }.deleteAccount)
    }

    @Test fun `set-aside line on the account row, and the settings sheet's Free to spend`() = runTest {
        val vm = vm()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val checking = vm.state.value.activeAccounts.first { it.value.id == com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_SAMPLE }.value
        assertEquals("\$4,700.00 set aside", checking.setAsideText)
        assertEquals("\$2,434.07 free to spend", checking.detailText)
        assertFalse(checking.freeOver)
        vm.onAction(AccountsAction.OpenAccountSettings(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_SAMPLE))
        val b = vm.state.value.accountSettings!!.breakdown!!.value
        assertEquals(listOf("Balance", "Pending", "Couch", "Summer trip"), b.lines.map { it.label })
        assertEquals("\$2,434.07", b.freeText)
        // Completing a goal releases its money at once.
        backend.goals.setStatus(com.qualityspend.shared.fake.FakeQualitySpendData.GOAL_TRIP, com.qualityspend.shared.model.GoalStatus.Completed)
        assertEquals("\$5,434.07", vm.state.value.accountSettings!!.breakdown!!.value.freeText)
        assertEquals("\$1,700.00 set aside", vm.state.value.activeAccounts.first { it.value.id == com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_SAMPLE }.value.setAsideText)
        job.cancel()
    }

    @Test fun `a family member gets no owner-only controls`() = runTest {
        backend.setFamily(backend.data.memberFamily)
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val s = vm.state.value
        assertFalse(s.canManageBanks)
        assertFalse(s.canEditAccountSettings)
        assertTrue(s.isMember)
        assertEquals("Matt", s.familyOwnerName)
        vm.onAction(AccountsAction.LinkAnother)
        vm.onAction(AccountsAction.OpenManageAccounts)
        vm.onAction(AccountsAction.OpenAccountSettings(FakeQualitySpendData.ACCOUNT_SAMPLE))
        assertNull(vm.state.value.pendingPlaidLink)
        assertFalse(vm.state.value.manageAccountsOpen)
        assertNull(vm.state.value.accountSettings)
        vm.onAction(AccountsAction.OpenDeleteAccount)
        assertEquals("Matt", vm.state.value.deleteAccount?.memberOf)
    }

    @Test fun `an owner with members is told delete takes the family's data`() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        assertTrue(vm.state.value.canManageBanks)
        assertEquals(2, vm.state.value.familyPeople)
        vm.onAction(AccountsAction.OpenDeleteAccount)
        assertEquals(true, vm.state.value.deleteAccount?.deletesFamilyData)
        assertNull(vm.state.value.deleteAccount?.memberOf)
    }

    @Test fun `counts toward retirement - the row, the picker, a move with Undo, and Not counted`() = runTest {
        val b = FakeBackend(com.qualityspend.shared.fake.FakeQualitySpendData(includeRetirementExample = true))
        b.setRetirement(b.data.retirementLinked)
        val vm = vm(b)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        val roth = com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_ROTH
        vm.onAction(AccountsAction.OpenAccountSettings(roth))
        val row = assertNotNull(vm.state.value.countsToward)
        assertEquals("Matt", row.subtitle)
        assertEquals(listOf("Matt", "Kelly", "Not counted"), row.options.map { it.label })
        vm.onAction(AccountsAction.OpenCountsToward)
        assertTrue(vm.state.value.countsTowardOpen)

        vm.onAction(AccountsAction.PickCountsToward(com.qualityspend.shared.fake.FakeQualitySpendData.PERSON_KELLY))
        assertFalse(vm.state.value.countsTowardOpen, "a tap saves and goes back")
        assertEquals("Kelly", vm.state.value.countsToward!!.subtitle)
        val message = assertNotNull(vm.state.value.message)
        assertEquals(com.qualityspend.app.feature.common.UiText.Plain("Roth IRA ••0912 moved to Kelly."), message.text)
        vm.onAction(AccountsAction.MessageShown)
        vm.onAction(AccountsAction.Undo(message.undo!!))
        assertEquals("Matt", vm.state.value.countsToward!!.subtitle)

        vm.onAction(AccountsAction.PickCountsToward(null))
        assertEquals("No", vm.state.value.countsToward!!.subtitle)

        // Not eligible (the card): no row.
        vm.onAction(AccountsAction.CloseAccountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_BCU))
        assertNull(vm.state.value.countsToward)
    }
}
