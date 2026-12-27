package com.qualityspend.app.feature.accounts
import com.qualityspend.shared.display.accountSettingsModel

import com.qualityspend.app.feature.common.FakeHideBalances
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.Plan529ViewKind
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_BCU
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_KIDS_529
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAM_529
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Input
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.YearMonth
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 529 projection in the account sheet (design/529-projection/projection.md §2, §3, §7.2, §8, §9.4). */
@OptIn(ExperimentalCoroutinesApi::class)
class Plan529ViewModelTest {
    private val backend = FakeBackend(FakeQualitySpendData(include529Example = true))

    private fun vm() = AccountsViewModel(
        connections = backend.connectionsRepo,
        session = backend.session,
        rules = backend.rulesRepo,
        categories = backend.categories,
        signOut = {},
        deleteAccount = { com.qualityspend.shared.core.ApiResult.Ok(Unit) },
        plaid = com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, CoroutineScope(Dispatchers.Main)),
        clock = backend.clock,
        goals = backend.goals,
        family = backend.family,
        prefs = FakeHideBalances(false),
        groupsStore = com.qualityspend.app.core.settings.MemoryAccountGroupsStore(),
        retirement = backend.retirement, notificationSettings = backend.notificationSettings,
    )

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(): AccountsViewModel {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        return vm
    }

    private fun plan(id: String = ACCOUNT_KIDS_529): Plan529? =
        backend.connectionsRepo.connections.value.value!!.flatMap { it.accounts }.first { it.id == id }.plan529

    private val AccountsViewModel.model get() = state.value.accountSettings?.plan529
    private val AccountsViewModel.section get() = model?.section

    private val kids = FakeQualitySpendData().kids529Plan

    @Test fun `the owner sees the saved projection and its controls`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        val s = assertNotNull(vm.section)
        assertTrue(s.editable)
        assertTrue(s.saved)
        assertEquals(Plan529ViewKind.Projection, vm.model!!.shown?.value?.view?.kind)
        assertEquals("Aug 2031", s.inputs?.drawStart)
        assertEquals("250", s.contributionText)
        assertFalse(vm.state.value.accountSettings!!.readOnly)
    }

    @Test fun `only 529 accounts get the projection`() = runTest {
        // A plan row left on an account that isn't a 529 any more is ignored.
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_BCU))
        assertNotNull(vm.state.value.accountSettings)
        assertNull(vm.section)
        val stray = com.qualityspend.shared.model.Account("x", "Brokerage", "1", "investment", "brokerage", plan529 = kids)
        val m = accountSettingsModel(AccountSettingsForm("x", ""), listOf(backend.data.bcu.copy(accounts = listOf(stray))), null, false, today = backend.data.month)
        assertNull(m?.plan529)
    }

    @Test fun `a member opens a 529 row read-only and can't open other rows`() = runTest {
        backend.setFamily(backend.data.memberFamily)
        val vm = started()
        assertEquals(setOf(ACCOUNT_KIDS_529, ACCOUNT_SAM_529), vm.state.value.plan529AccountIds)
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_BCU))
        assertNull(vm.state.value.accountSettings)
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        val sheet = assertNotNull(vm.state.value.accountSettings)
        assertTrue(sheet.readOnly)
        val s = assertNotNull(sheet.plan529).section
        assertFalse(s.editable)
        assertNull(s.inputs)
        assertEquals("Only Matt can change this plan.", s.memberNote)
        assertEquals(listOf("Aug 2031", "4", "6% a year", "$250"), vm.model!!.shown!!.value.values!!.map { it.value })
        // The table still opens for a member.
        vm.onAction(AccountsAction.TogglePlanTable)
        assertTrue(vm.model!!.showTable)
    }

    @Test fun `a member's toggles and plan edits are ignored`() = runTest {
        backend.setFamily(backend.data.memberFamily)
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        val accountBefore = backend.connectionsRepo.connections.value.value!!.flatMap { it.accounts }.first { it.id == ACCOUNT_KIDS_529 }
        vm.onAction(AccountsAction.SetAccountInOverview(ACCOUNT_KIDS_529, false))
        vm.onAction(AccountsAction.SetAccountShown(ACCOUNT_KIDS_529, false))
        vm.onAction(AccountsAction.EditCreditLimit("5000"))
        vm.onAction(AccountsAction.SaveCreditLimit)
        vm.onAction(AccountsAction.StepDrawYears(1))
        vm.onAction(AccountsAction.DragGrowth(800))
        vm.onAction(AccountsAction.ReleaseGrowth)
        vm.onAction(AccountsAction.EditContribution("500"))
        vm.onAction(AccountsAction.CommitContribution)
        vm.onAction(AccountsAction.OpenDrawStart)
        vm.onAction(AccountsAction.PickDrawStart(YearMonth(2032, 8)))
        assertEquals(accountBefore, backend.connectionsRepo.connections.value.value!!.flatMap { it.accounts }.first { it.id == ACCOUNT_KIDS_529 })
        assertNull(vm.section!!.editor)
        assertNull(vm.state.value.message)
    }

    @Test fun `a member before setup reads who can set it up`() = runTest {
        backend.setFamily(backend.data.memberFamily)
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_SAM_529))
        val s = assertNotNull(vm.section)
        assertNull(vm.model!!.shown)
        assertEquals("No projection yet. Matt can set one up on this account.", s.notSavedText)
    }

    @Test fun `first pick sends the full default plan and closes the grid`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_SAM_529))
        val example = vm.section!!
        assertFalse(example.saved)
        assertTrue(vm.model!!.shown!!.value.view!!.example)
        vm.onAction(AccountsAction.OpenDrawStart)
        val editor = assertNotNull(vm.section!!.editor)
        assertNull(editor.selected)
        assertEquals(YearMonth(2036, 8), editor.hint)
        assertEquals(2036, editor.initialYear)
        vm.onAction(AccountsAction.PickDrawStart(YearMonth(2034, 9)))
        assertEquals(Plan529(600, 0, YearMonth(2034, 9), 4), plan(ACCOUNT_SAM_529))
        assertNull(vm.section!!.editor)
        assertTrue(vm.section!!.saved)
    }

    @Test fun `a month outside the range doesn't save`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        vm.onAction(AccountsAction.OpenDrawStart)
        vm.onAction(AccountsAction.PickDrawStart(YearMonth(2066, 12)))
        assertEquals(kids, plan())
    }

    @Test fun `the slider moves the chart live and saves on release only`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        val before = vm.model!!.shown!!.value.view!!.readout
        vm.onAction(AccountsAction.DragGrowth(900))
        vm.onAction(AccountsAction.DragGrowth(950))
        assertEquals(kids, plan())
        assertEquals(950, vm.section!!.growthBp)
        assertEquals("9.5%", vm.section!!.inputs!!.growth)
        assertTrue(before != vm.model!!.shown!!.value.view!!.readout)
        vm.onAction(AccountsAction.ReleaseGrowth)
        assertEquals(kids.copy(growthBp = 950), plan())
        assertEquals(950, vm.section!!.growthBp)
    }

    @Test fun `the contribution saves on Done or blur, not on keystrokes, and not when invalid`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        vm.onAction(AccountsAction.EditContribution("1,2"))
        vm.onAction(AccountsAction.EditContribution("1,250.50"))
        assertEquals(kids, plan())
        assertEquals("1,250.50", vm.section!!.contributionText)
        vm.onAction(AccountsAction.CommitContribution) // keyboard Done
        assertEquals(kids.copy(monthlyContributionCents = 125_050), plan())
        assertEquals("1,250.50", vm.section!!.contributionText) // the saved amount's own text
        // A second commit (the blur after Done) has nothing to save.
        vm.onAction(AccountsAction.CommitContribution)

        vm.onAction(AccountsAction.EditContribution("12.345"))
        vm.onAction(AccountsAction.CommitContribution) // blur
        assertEquals(Plan529Input.FORMAT_PROBLEM, vm.section!!.contributionError)
        assertEquals(kids.copy(monthlyContributionCents = 125_050), plan())
        vm.onAction(AccountsAction.EditContribution("100000.01"))
        assertNull(vm.section!!.contributionError) // editing clears it
        vm.onAction(AccountsAction.CommitContribution)
        assertEquals(Plan529Input.MAX_PROBLEM, vm.section!!.contributionError)
        // Empty is $0.
        vm.onAction(AccountsAction.EditContribution(" "))
        vm.onAction(AccountsAction.CommitContribution)
        assertEquals(0L, plan()!!.monthlyContributionCents)
        assertEquals("", vm.section!!.contributionText)
    }

    @Test fun `closing the sheet saves a valid typed amount and drops an invalid one`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        vm.onAction(AccountsAction.EditContribution("300"))
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertEquals(30_000L, plan()!!.monthlyContributionCents)
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        vm.onAction(AccountsAction.EditContribution("abc"))
        vm.onAction(AccountsAction.CloseAccountSettings)
        assertEquals(30_000L, plan()!!.monthlyContributionCents)
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        assertEquals("300", vm.section!!.contributionText)
    }

    @Test fun `two rapid stepper taps with the first save failing end on the second value`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        val gate = CompletableDeferred<Unit>()
        backend.planSaveGate = gate
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.StepDrawYears(1))
        assertEquals(5, plan()!!.drawYears)
        vm.onAction(AccountsAction.StepDrawYears(1))
        assertEquals(6, plan()!!.drawYears)
        gate.complete(Unit)
        assertEquals(6, plan()!!.drawYears)
        assertEquals("6", vm.section!!.inputs!!.years)
        // The first failure was settled by the second save: nothing to report.
        assertNull(vm.state.value.message)
    }

    @Test fun `a failed save rolls back and says why with message`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.StepDrawYears(-1))
        assertEquals(kids, plan())
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
    }

    @Test fun `a failed contribution save keeps the typed text with the same words`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        backend.failNext = AppError.Offline
        vm.onAction(AccountsAction.EditContribution("400"))
        vm.onAction(AccountsAction.CommitContribution)
        assertEquals(kids, plan())
        assertEquals("400", vm.section!!.contributionText)
        assertEquals(AppError.Offline.message, vm.section!!.contributionError)
        assertEquals(UiText.Plain(AppError.Offline.message), vm.state.value.message?.text)
        // While the error shows, the chart shows the saved amount and blur doesn't retry.
        vm.onAction(AccountsAction.CommitContribution)
        assertEquals(kids, plan())
    }

    @Test fun `the years stepper stops at 1 and 10`() = runTest {
        val vm = started()
        vm.onAction(AccountsAction.OpenAccountSettings(ACCOUNT_KIDS_529))
        repeat(12) { vm.onAction(AccountsAction.StepDrawYears(1)) }
        assertEquals(10, plan()!!.drawYears)
        assertFalse(vm.section!!.canMoreYears)
        repeat(12) { vm.onAction(AccountsAction.StepDrawYears(-1)) }
        assertEquals(1, plan()!!.drawYears)
        assertFalse(vm.section!!.canFewerYears)
    }
}
