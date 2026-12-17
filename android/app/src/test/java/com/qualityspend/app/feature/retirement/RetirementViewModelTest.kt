package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.repo.RetirementRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RetirementViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun plaid() = com.qualityspend.app.core.plaid.PlaidLinkController(backend.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main))
    private fun vm() = RetirementViewModel(backend.retirement, backend.clock, com.qualityspend.app.feature.common.FakeHideBalances(false), backend.session, plaid(), TimeZone.UTC)
    private fun person(id: String) = backend.retirement.person(id)!!
    private val settings get() = backend.retirement.retirement.value.value!!.settings

    @Test fun `maps two people, Together and Two people max`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals(listOf("Matt", "Kelly"), s.people.map { it.value.card.name })
        assertEquals(listOf(0, 1), s.people.map { it.value.slot })
        assertNotNull(s.together)
        assertFalse(s.canAddPerson)
        assertEquals("7%", s.dock!!.value.roiBeforeText)
        assertEquals("28% tax", s.dock!!.value.income.taxLink)
        assertNull(s.resetReturnsText)
        // Both lanes share one scale: the longer span fills the width.
        assertEquals(1f, s.people.maxOf { it.value.lane.let { l -> l.working + l.waiting + l.drawing } }, 0.001f)
    }

    @Test fun `empty and one person`() = runVm {
        backend.setRetirement(Retirement())
        val vm = vm(); collect(vm.state)
        assertTrue(vm.state.value.empty)
        assertNull(vm.state.value.dock)
        backend.setRetirement(Retirement(RetirementSettings(), listOf(backend.data.retirementMatt)))
        assertFalse(vm.state.value.empty)
        assertNull(vm.state.value.together)
        assertTrue(vm.state.value.canAddPerson)
    }

    @Test fun `slider drags recompute locally and save on release`() = runVm {
        val vm = vm(); collect(vm.state)
        val before = vm.state.value.dock!!.value.income.spendDownAfterTax
        vm.onAction(RetirementAction.DragReturnBefore(900))
        assertEquals("9%", vm.state.value.dock!!.value.roiBeforeText)
        assertTrue(vm.state.value.dock!!.value.income.spendDownAfterTax != before)
        assertEquals(700, settings.roiBeforeBp) // nothing saved while dragging
        vm.onAction(RetirementAction.DragReturnAfter(600))
        vm.onAction(RetirementAction.ReleaseReturns)
        assertEquals(RetirementSettings(900, 600, 2800), settings)
        assertNotNull(vm.state.value.resetReturnsText)
        vm.onAction(RetirementAction.ResetReturns)
        assertEquals(RetirementSettings(), settings)
    }

    @Test fun `a failed slider save rolls back and says so`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.DragReturnBefore(1000))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.ReleaseReturns)
        assertEquals(700, settings.roiBeforeBp)
        assertEquals("7%", vm.state.value.dock!!.value.roiBeforeText)
        assertNotNull(vm.state.value.message)
    }

    @Test fun `balance sheet validates, saves and closes`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenBalance(PERSON_MATT))
        assertIs<RetirementSheetUi.Balance>(vm.state.value.sheet)
        vm.onAction(RetirementAction.BalanceText("lots"))
        vm.onAction(RetirementAction.SaveBalance)
        assertEquals("Enter an amount.", (vm.state.value.sheet as RetirementSheetUi.Balance).error)
        vm.onAction(RetirementAction.BalanceText("1,050,000.25"))
        vm.onAction(RetirementAction.SaveBalance)
        assertNull(vm.state.value.sheet)
        assertEquals(Money(105_000_025), person(PERSON_MATT).balance)
    }

    @Test fun `balance from settings goes back to settings`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        vm.onAction(RetirementAction.OpenField(PERSON_MATT, RetirementField.Balance))
        vm.onAction(RetirementAction.SaveBalance)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
    }

    @Test fun `stop month saves on tap, returns to settings, and Undo comes when settings close`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Stop))
        val stop = vm.state.value.sheet as RetirementSheetUi.Stop
        assertEquals(YearMonth(2041, 7), stop.latest) // when withdrawals start at 60
        vm.onAction(RetirementAction.PickStop(YearMonth(2038, 7)))
        assertEquals(YearMonth(2038, 7), person(PERSON_KELLY).stopWorkMonth)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
        assertNull(vm.state.value.message) // the settings sheet would cover the snackbar
        vm.onAction(RetirementAction.CloseSheet)
        assertNull(vm.state.value.sheet)
        val msg = vm.state.value.message!!
        assertEquals(UiText.Plain("Kelly stops working Jul 2038"), msg.text)
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.Undo(msg.undo!!))
        assertEquals(YearMonth(2037, 7), person(PERSON_KELLY).stopWorkMonth)
    }

    @Test fun `Work longer then a pick is one visit with one Undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Stop))
        vm.onAction(RetirementAction.WorkLonger)
        assertEquals(61, person(PERSON_KELLY).withdrawalAge)
        val stop = vm.state.value.sheet as RetirementSheetUi.Stop
        assertEquals(2042, stop.shownYear)
        assertEquals(YearMonth(2042, 7), stop.latest)
        assertNull(vm.state.value.message) // no snackbar until the editor closes
        vm.onAction(RetirementAction.PickStop(YearMonth(2042, 7)))
        vm.onAction(RetirementAction.CloseSheet)
        val msg = vm.state.value.message!!
        assertEquals(UiText.Plain("Kelly's withdrawals now start at 61"), msg.text)
        vm.onAction(RetirementAction.Undo(msg.undo!!))
        assertEquals(60, person(PERSON_KELLY).withdrawalAge)
        assertEquals(YearMonth(2037, 7), person(PERSON_KELLY).stopWorkMonth)
    }

    @Test fun `closing an editor without changes says nothing`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Years))
        vm.onAction(RetirementAction.CloseSheet)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
        assertNull(vm.state.value.message)
        vm.onAction(RetirementAction.CloseSheet)
        assertNull(vm.state.value.sheet)
    }

    @Test fun `years and withdrawal age save on each tap and stay open`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Years))
        vm.onAction(RetirementAction.SetYears(30))
        vm.onAction(RetirementAction.SetYears(31))
        assertEquals(31, person(PERSON_KELLY).retirementYears)
        assertIs<RetirementSheetUi.Years>(vm.state.value.sheet)
        vm.onAction(RetirementAction.CloseSheet) // editor -> settings
        vm.onAction(RetirementAction.CloseSheet) // settings -> closed
        assertEquals(UiText.Plain("Kelly's money now lasts 31 years"), vm.state.value.message!!.text)

        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.WithdrawalAge))
        val age = vm.state.value.sheet as RetirementSheetUi.WithdrawalAge
        assertTrue(age.canDecrease) // 56 at the stop date
        vm.onAction(RetirementAction.StepWithdrawalAge(1))
        assertEquals(61, person(PERSON_KELLY).withdrawalAge)
        assertIs<RetirementSheetUi.WithdrawalAge>(vm.state.value.sheet)
    }

    @Test fun `birth editor offers the one-tap fix when withdrawals land before the stop month`() = runVm {
        val kelly = backend.data.retirementKelly.copy(stopWorkMonth = YearMonth(2043, 7))
        backend.setRetirement(backend.data.retirement.copy(people = listOf(backend.data.retirementMatt, kelly)))
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Birth))
        assertEquals(62, (vm.state.value.sheet as RetirementSheetUi.Birth).fix!!.age)
        // Picking a month that still lands before the stop month keeps the editor open with the fix.
        vm.onAction(RetirementAction.PickBirth(YearMonth(1981, 8)))
        assertEquals(YearMonth(1981, 8), person(PERSON_KELLY).birthMonth)
        assertIs<RetirementSheetUi.Birth>(vm.state.value.sheet)
        vm.onAction(RetirementAction.FixWithdrawalAge)
        assertEquals(62, person(PERSON_KELLY).withdrawalAge)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
        vm.onAction(RetirementAction.CloseSheet)
        assertEquals(UiText.Plain("Kelly's withdrawals now start at 62"), vm.state.value.message!!.text)
    }

    @Test fun `name and pay validate, then save and go back to settings`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Name))
        vm.onAction(RetirementAction.NameText("  "))
        vm.onAction(RetirementAction.SaveName)
        assertEquals("Enter a name.", (vm.state.value.sheet as RetirementSheetUi.Name).error)
        vm.onAction(RetirementAction.NameText("Kel"))
        vm.onAction(RetirementAction.SaveName)
        assertEquals("Kel", person(PERSON_KELLY).name)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)

        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Pay))
        val form = (vm.state.value.sheet as RetirementSheetUi.Pay).form
        assertEquals("102,948", form.salaryText)
        assertEquals("75", form.matchText)
        vm.onAction(RetirementAction.PayChange(form.copy(matchText = "250")))
        vm.onAction(RetirementAction.SavePay)
        assertNotNull((vm.state.value.sheet as RetirementSheetUi.Pay).form.matchError)
        vm.onAction(RetirementAction.PayChange(form.copy(contributionText = "5.5", salaryText = "110,000")))
        assertEquals("\$9,350 a year goes in: \$6,050 contribution + \$3,300 match.", (vm.state.value.sheet as RetirementSheetUi.Pay).summary)
        vm.onAction(RetirementAction.SavePay)
        assertEquals(550, person(PERSON_KELLY).contributionBp)
        assertEquals(Money.dollars(110_000), person(PERSON_KELLY).salary)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
    }

    @Test fun `puts in switches to a monthly amount and back without losing the percent`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Pay))
        val form = (vm.state.value.sheet as RetirementSheetUi.Pay).form
        vm.onAction(RetirementAction.PayChange(form.copy(contributionKind = ContributionKind.Amount, contributionAmountText = "500")))
        assertEquals("\$9,088 a year goes in: \$6,000 contribution + \$3,088 match.", (vm.state.value.sheet as RetirementSheetUi.Pay).summary)
        vm.onAction(RetirementAction.SavePay)
        assertEquals(ContributionKind.Amount, person(PERSON_KELLY).contributionKind)
        assertEquals(Money.dollars(500), person(PERSON_KELLY).contributionMonthly)
        assertEquals(400, person(PERSON_KELLY).contributionBp)

        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Pay))
        val again = (vm.state.value.sheet as RetirementSheetUi.Pay).form
        assertEquals(ContributionKind.Amount, again.contributionKind)
        vm.onAction(RetirementAction.PayChange(again.copy(contributionKind = ContributionKind.Percent)))
        vm.onAction(RetirementAction.SavePay)
        assertEquals(ContributionKind.Percent, person(PERSON_KELLY).contributionKind)
        assertEquals(400, person(PERSON_KELLY).contributionBp)
        assertEquals(Money.dollars(500), person(PERSON_KELLY).contributionMonthly)
    }

    @Test fun `employer adds a monthly amount, keeping the percent and its cap`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Pay))
        val form = (vm.state.value.sheet as RetirementSheetUi.Pay).form
        vm.onAction(RetirementAction.PayChange(form.copy(matchKind = ContributionKind.Amount, matchAmountText = "200", matchUpToText = "")))
        assertEquals("\$6,518 a year goes in: \$4,118 contribution + \$2,400 match.", (vm.state.value.sheet as RetirementSheetUi.Pay).summary)
        vm.onAction(RetirementAction.SavePay)
        assertEquals(ContributionKind.Amount, person(PERSON_KELLY).matchKind)
        assertEquals(Money.dollars(200), person(PERSON_KELLY).matchMonthly)
        assertEquals(7_500, person(PERSON_KELLY).matchBp)
        assertEquals(400, person(PERSON_KELLY).matchUpToBp)
    }

    @Test fun `tax presets save in one tap, Other takes a typed rate`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenTax)
        val tax = vm.state.value.sheet as RetirementSheetUi.Tax
        assertEquals(2800, tax.presets.single { it.selected }.bp)
        vm.onAction(RetirementAction.PickTax(2500))
        assertEquals(2500, settings.taxRateBp)
        assertNull(vm.state.value.sheet)

        vm.onAction(RetirementAction.OpenTax)
        vm.onAction(RetirementAction.TaxOther)
        assertEquals("25", (vm.state.value.sheet as RetirementSheetUi.TaxOther).text)
        vm.onAction(RetirementAction.TaxText("150"))
        vm.onAction(RetirementAction.SaveTax)
        assertNotNull((vm.state.value.sheet as RetirementSheetUi.TaxOther).error)
        vm.onAction(RetirementAction.TaxText("27.5"))
        vm.onAction(RetirementAction.SaveTax)
        assertEquals(2750, settings.taxRateBp)
        assertTrue((vm.state.value.dock!!.value.income.taxLink).startsWith("27.5%"))
    }

    @Test fun `delete states the consequence and removes the person`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        vm.onAction(RetirementAction.AskDelete)
        val d = vm.state.value.confirmDelete!!
        assertEquals("Delete Matt?", d.title)
        assertTrue(d.body.startsWith("Household income drops to $"), d.body)
        vm.onAction(RetirementAction.ConfirmDelete)
        assertNull(vm.state.value.sheet)
        assertNull(vm.state.value.confirmDelete)
        assertEquals(listOf("Kelly"), vm.state.value.people.map { it.value.card.name })
        assertTrue(vm.state.value.canAddPerson)
        // The last person: "The plan will be empty."
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.AskDelete)
        assertEquals("The plan will be empty. This can't be undone.", vm.state.value.confirmDelete!!.body)
    }

    @Test fun `a failed edit rolls back and reports it`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Years))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.SetYears(25))
        assertEquals(40, person(PERSON_KELLY).retirementYears)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message!!.text)
    }

    // ---------- Failure paths ----------

    @Test fun `releasing a slider before anything loaded drops the drag value`() = runVm {
        val repo = NotLoadedRepository()
        val vm = RetirementViewModel(repo, backend.clock, com.qualityspend.app.feature.common.FakeHideBalances(false), backend.session, plaid(), TimeZone.UTC)
        collect(vm.state)
        vm.onAction(RetirementAction.DragReturnBefore(900))
        vm.onAction(RetirementAction.ReleaseReturns)
        assertEquals(0, repo.settingsSaves) // nothing to save into
        // Loads later: the screen shows what's saved (7%), not the phantom 9%.
        repo.state.value = Loadable(backend.data.retirement)
        assertEquals("7%", vm.state.value.dock!!.value.roiBeforeText)
    }

    /** Never loads on its own (refresh fails); counts settings saves. */
    private class NotLoadedRepository : RetirementRepository {
        val state = MutableStateFlow(Loadable<Retirement>())
        var settingsSaves = 0
        override val retirement: StateFlow<Loadable<Retirement>> = state
        override suspend fun refresh(): ApiResult<Retirement> = ApiResult.Err(AppError.Offline)
        override suspend fun updateSettings(settings: RetirementSettings): ApiResult<RetirementSettings> { settingsSaves++; return ApiResult.Ok(settings) }
        override suspend fun addPerson(draft: RetirementPersonDraft): ApiResult<RetirementPerson> = ApiResult.Err(AppError.Offline)
        override suspend fun updatePerson(id: String, draft: RetirementPersonDraft): ApiResult<RetirementPerson> = ApiResult.Err(AppError.Offline)
        override suspend fun setBalance(id: String, balance: Money): ApiResult<RetirementPerson> = ApiResult.Err(AppError.Offline)
        override suspend fun deletePerson(id: String): ApiResult<Unit> = ApiResult.Err(AppError.Offline)
        override suspend fun link(personId: String, accountId: String) = ApiResult.Err(AppError.Offline)
        override suspend fun unlink(personId: String, accountId: String) = ApiResult.Err(AppError.Offline)
    }

    @Test fun `a failed delete keeps the person and says so`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_MATT))
        vm.onAction(RetirementAction.AskDelete)
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.ConfirmDelete)
        assertEquals(listOf("Matt", "Kelly"), vm.state.value.people.map { it.value.card.name })
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message!!.text)
        assertNull(vm.state.value.message!!.undo)
    }

    @Test fun `a failed Undo leaves the change and says so`() = runVm {
        val vm = vm(); collect(vm.state)
        val undo = stopVisit(vm, YearMonth(2038, 7))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.Undo(undo))
        assertEquals(YearMonth(2038, 7), person(PERSON_KELLY).stopWorkMonth)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message!!.text)
    }

    @Test fun `Undo after the person was deleted does nothing`() = runVm {
        val vm = vm(); collect(vm.state)
        val undo = stopVisit(vm, YearMonth(2038, 7))
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.AskDelete)
        vm.onAction(RetirementAction.ConfirmDelete)
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.Undo(undo))
        assertNull(backend.retirement.person(PERSON_KELLY)) // not resurrected
        assertEquals(listOf("Matt"), vm.state.value.people.map { it.value.card.name })
        assertNull(vm.state.value.message) // no error either
    }

    @Test fun `two visits in a row, the second Undo restores only the second`() = runVm {
        val vm = vm(); collect(vm.state)
        stopVisit(vm, YearMonth(2038, 7))
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Years))
        vm.onAction(RetirementAction.SetYears(30))
        vm.onAction(RetirementAction.CloseSheet) // editor -> settings
        vm.onAction(RetirementAction.CloseSheet) // settings -> closed
        val second = vm.state.value.message!!
        assertEquals(UiText.Plain("Kelly's money now lasts 30 years"), second.text)
        vm.onAction(RetirementAction.Undo(second.undo!!))
        assertEquals(40, person(PERSON_KELLY).retirementYears)
        assertEquals(YearMonth(2038, 7), person(PERSON_KELLY).stopWorkMonth) // the first visit stays
    }

    @Test fun `a failed pick then closing the editor offers no Undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Stop))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.PickStop(YearMonth(2038, 7)))
        assertEquals(YearMonth(2037, 7), person(PERSON_KELLY).stopWorkMonth)
        assertIs<RetirementSheetUi.Settings>(vm.state.value.sheet)
        val msg = vm.state.value.message!!
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), msg.text)
        assertNull(msg.undo)
        // Same when the editor stays open (withdrawal age) and is closed afterwards.
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.WithdrawalAge))
        backend.failNext = AppError.Offline
        vm.onAction(RetirementAction.StepWithdrawalAge(1))
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.CloseSheet)
        assertNull(vm.state.value.message)
    }

    @Test fun `two editors in one settings visit give one Undo that keeps a saved name`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Stop))
        vm.onAction(RetirementAction.PickStop(YearMonth(2038, 7)))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Name))
        vm.onAction(RetirementAction.NameText("Kel"))
        vm.onAction(RetirementAction.SaveName)
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Years))
        vm.onAction(RetirementAction.SetYears(30))
        vm.onAction(RetirementAction.CloseSheet)
        assertNull(vm.state.value.message)
        vm.onAction(RetirementAction.CloseSheet)
        val msg = vm.state.value.message!!
        vm.onAction(RetirementAction.MessageShown)
        vm.onAction(RetirementAction.Undo(msg.undo!!))
        val k = person(PERSON_KELLY)
        assertEquals(YearMonth(2037, 7), k.stopWorkMonth)
        assertEquals(40, k.retirementYears)
        assertEquals("Kel", k.name)
    }

    @Test fun `a name change alone offers no Undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Name))
        vm.onAction(RetirementAction.NameText("Kel"))
        vm.onAction(RetirementAction.SaveName)
        vm.onAction(RetirementAction.CloseSheet)
        assertNull(vm.state.value.message)
    }

    /** Kelly's stop month changed in one editor visit; returns the snackbar's Undo token. */
    private fun stopVisit(vm: RetirementViewModel, month: YearMonth): Any {
        vm.onAction(RetirementAction.OpenSettings(PERSON_KELLY))
        vm.onAction(RetirementAction.OpenField(PERSON_KELLY, RetirementField.Stop))
        vm.onAction(RetirementAction.PickStop(month))
        vm.onAction(RetirementAction.CloseSheet)
        return vm.state.value.message!!.undo!!
    }
}
