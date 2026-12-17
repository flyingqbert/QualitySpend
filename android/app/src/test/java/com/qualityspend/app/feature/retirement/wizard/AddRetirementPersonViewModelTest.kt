package com.qualityspend.app.feature.retirement.wizard

import com.qualityspend.shared.display.RetirementWizardContent
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardAction.BalanceText
import com.qualityspend.shared.model.RetirementWizardAction.Back
import com.qualityspend.shared.model.RetirementWizardAction.GoTo
import com.qualityspend.shared.model.RetirementWizardAction.NameText
import com.qualityspend.shared.model.RetirementWizardAction.Next
import com.qualityspend.shared.model.RetirementWizardAction.PayChange
import com.qualityspend.shared.model.RetirementWizardAction.PickBirth
import com.qualityspend.shared.model.RetirementWizardAction.PickStop
import com.qualityspend.shared.model.RetirementWizardAction.SetYears
import com.qualityspend.shared.model.RetirementWizardAction.StepWithdrawalAge
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.repo.RetirementRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The wizard VM: UI mapping and the save. The step logic itself is tested in shared (RetirementWizardTest). The fake
 * backend's today is Nov 2026; Matt is already in the plan, so Kelly is the second person.
 */
class AddRetirementPersonViewModelTest : VmTest() {
    private val backend = FakeBackend().apply { setRetirement(Retirement(RetirementSettings(), listOf(data.retirementMatt))) }
    private val people get() = backend.retirement.retirement.value.value!!.people

    private fun TestScope.vm(repo: RetirementRepository = backend.retirement) =
        AddRetirementPersonViewModel(repo, backend.clock, backend.session, kotlinx.datetime.TimeZone.UTC).also { collect(it.state) }
    private fun AddRetirementPersonViewModel.act(vararg actions: RetirementWizardAction) = actions.forEach(::onAction)
    private val AddRetirementPersonViewModel.s get() = state.value

    /** Kelly's answers (the wireframe's), up to the review. */
    private fun AddRetirementPersonViewModel.toReview() = act(
        NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next,
        PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948", contributionText = "4", matchText = "75", matchUpToText = "4")), Next,
        BalanceText("416,672.81"), Next,
        PickStop(YearMonth(2037, 7)), Next,
        SetYears(40), Next,
    )

    @Test fun `maps each step with errors, defaults and the review`() = runVm {
        val vm = vm()
        assertEquals(RetirementWizardStep.Who, vm.s.step)
        assertTrue(vm.s.closes)
        assertEquals("Step 1 of 5", vm.s.view.stepLabel)
        vm.act(Next)
        val who = assertIs<RetirementWizardContent.Who>(vm.s.content)
        assertEquals("Enter a name.", who.nameError)
        assertEquals("Pick the birth month.", who.birthError)
        assertEquals(1986, who.startYear)

        vm.act(NameText("Kelly"), PickBirth(YearMonth(1981, 7)))
        assertEquals("45 today. The day isn't needed.", (vm.s.content as RetirementWizardContent.Who).help)
        vm.act(Next)
        assertFalse(vm.s.closes)
        vm.act(Next)
        assertEquals("Enter an amount.", (vm.s.content as RetirementWizardContent.Pay).form.salaryError)
        vm.act(PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102948")), Next, BalanceText("1"), Next)

        val dates = assertIs<RetirementWizardContent.Dates>(vm.s.content)
        assertEquals(YearMonth(2041, 7), dates.stop)
        assertEquals(60, dates.age)
        assertEquals(YearMonth(2026, 11), dates.earliest)
        assertEquals("Stops at 60 in Jul 2041 · withdrawals start Jul 2041 at 60", dates.summary)
        assertTrue(vm.s.view.primaryEnabled)
        // Lowering the age moves the untouched stop month too: no fix.
        vm.act(StepWithdrawalAge(-5))
        assertNull((vm.s.content as RetirementWizardContent.Dates).fix)
        assertEquals(YearMonth(2036, 7), (vm.s.content as RetirementWizardContent.Dates).stop)
        // A stop month after withdrawals start: the fix, and Next is off.
        vm.act(PickStop(YearMonth(2038, 7)))
        assertEquals("Start at 57", (vm.s.content as RetirementWizardContent.Dates).fix!!.button)
        assertFalse(vm.s.view.primaryEnabled)
        vm.act(RetirementWizardAction.FixWithdrawalAge, Next)
        assertEquals(30, (vm.s.content as RetirementWizardContent.Years).years)
        vm.act(Next)

        assertEquals(RetirementWizardStep.Review, vm.s.step)
        assertEquals("Review", vm.s.view.stepLabel)
        assertEquals("Save", vm.s.view.primary)
        val review = assertIs<RetirementWizardContent.Review>(vm.s.content)
        assertEquals(RetirementWizardStep.entries.take(5), review.rows.map { it.step })
        assertEquals("Jul 2038 · withdrawals Jul 2038 at 57", review.rows[3].value)
        vm.act(GoTo(RetirementWizardStep.Balance))
        assertEquals(RetirementWizardStep.Balance, vm.s.step)
        vm.act(Back)
        assertEquals(RetirementWizardStep.Pay, vm.s.step)
    }

    @Test fun `save creates the person and finishes`() = runVm {
        val vm = vm()
        vm.toReview()
        vm.act(Next)
        assertTrue(vm.s.done)
        assertNull(vm.s.message)
        val kelly = people.single { it.name == "Kelly" }
        assertEquals(1, kelly.position)
        assertEquals(YearMonth(1981, 7), kelly.birthMonth)
        assertEquals(Money(10_294_800), kelly.salary)
        assertEquals(400, kelly.contributionBp)
        assertEquals(7_500, kelly.matchBp)
        assertEquals(Money(41_667_281), kelly.balance)
        assertEquals(YearMonth(2037, 7), kelly.stopWorkMonth)
        assertEquals(60, kelly.withdrawalAge)
        assertEquals(40, kelly.retirementYears)
    }

    @Test fun `a double-tapped Save adds the person once`() = runVm {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val slow = object : RetirementRepository by backend.retirement {
            override suspend fun addPerson(draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
                calls++
                gate.await()
                return backend.retirement.addPerson(draft)
            }
        }
        val vm = vm(slow)
        vm.toReview()
        vm.act(Next)
        assertTrue(vm.s.saving)
        vm.act(Next, Next)
        gate.complete(Unit)
        assertEquals(1, calls)
        assertTrue(vm.s.done)
        assertEquals(2, people.size)
    }

    @Test fun `a failed save stays on the review and says why`() = runVm {
        val vm = vm()
        vm.toReview()
        backend.failNext = AppError.Offline
        vm.act(Next)
        assertFalse(vm.s.done)
        assertFalse(vm.s.saving)
        assertEquals(RetirementWizardStep.Review, vm.s.step)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.s.message!!.text)
        assertEquals(1, people.size)
        vm.onMessageShown()
        assertNull(vm.s.message)
    }

    @Test fun `a second person added elsewhere while the wizard is open fails the save without leaving`() = runVm {
        val vm = vm()
        vm.toReview()
        // Another device added Kelly meanwhile: the plan is full.
        backend.setRetirement(backend.data.retirement)
        vm.act(Next)
        assertFalse(vm.s.done)
        assertFalse(vm.s.saving)
        assertEquals(RetirementWizardStep.Review, vm.s.step)
        assertEquals(UiText.Plain("Two people max."), vm.s.message!!.text)
        assertEquals(2, people.size)
    }

    /** Hide balances: the wizard is an editor (a deliberate reveal), so its review is always real: its VM doesn't take the pref at all. */
    @Test fun `review amounts stay real with Hide balances on`() = runVm {
        val vm = vm()
        vm.toReview()
        val review = assertIs<RetirementWizardContent.Review>(vm.s.content)
        val amount = Regex("""\$\d""")
        assertTrue(amount.containsMatchIn(review.rows.first { it.step == RetirementWizardStep.Balance }.value))
        assertTrue(amount.containsMatchIn(review.rows.first { it.step == RetirementWizardStep.Pay }.value))
        assertTrue(amount.containsMatchIn(review.projection), review.projection)
        assertTrue(review.rows.none { "•" in it.value } && "•" !in review.projection)
    }

    @Test fun `the owner ticks accounts on the balance step, and save creates the person, then links each`() = runVm {
        backend.setRetirement(Retirement(RetirementSettings(), listOf(backend.data.retirementMatt), eligibleAccounts = backend.data.retirementAccounts))
        val vm = vm()
        vm.act(
            NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next,
            PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948")), Next,
        )
        val step = assertIs<RetirementWizardContent.Balance>(vm.s.content)
        assertTrue(step.accountsFirst)
        assertNull(step.total)
        vm.act(RetirementWizardAction.ToggleAccount(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_IRA))
        assertEquals("$416,672.81", assertIs<RetirementWizardContent.Balance>(vm.s.content).total!!.amount)
        vm.act(Next, PickStop(YearMonth(2037, 7)), Next, SetYears(40), Next)
        val review = assertIs<RetirementWizardContent.Review>(vm.s.content)
        assertEquals("$416,672.81 · synced from IRA ••5521", review.rows.first { it.step == RetirementWizardStep.Balance }.value)
        vm.act(Next)
        assertTrue(vm.s.done)
        val kelly = people.single { it.name == "Kelly" }
        assertEquals(listOf(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_IRA), kelly.accountIds)
        assertEquals(com.qualityspend.shared.model.RetirementBalanceSource.Linked, kelly.balanceSource)
        assertNull(vm.s.message)
        assertNull(vm.s.notice, "a plain link says nothing")
    }

    @Test fun `a link that fails after create keeps the person typed at the ticked sum and says why`() = runVm {
        backend.setRetirement(Retirement(RetirementSettings(), listOf(backend.data.retirementMatt), eligibleAccounts = backend.data.retirementAccounts))
        val failing = object : RetirementRepository by backend.retirement {
            override suspend fun link(personId: String, accountId: String) =
                com.qualityspend.shared.core.ApiResult.Err(com.qualityspend.shared.core.AppError.Offline)
        }
        val vm = vm(failing)
        vm.act(
            NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next,
            PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948")), Next,
            RetirementWizardAction.ToggleAccount(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_IRA), Next,
            PickStop(YearMonth(2037, 7)), Next, SetYears(40), Next, Next,
        )
        assertTrue(vm.s.done)
        val kelly = people.single { it.name == "Kelly" }
        assertEquals(com.qualityspend.shared.model.Money(41_667_281), kelly.balance)
        assertTrue(kelly.accountIds.isEmpty())
        // Handed to Retirement (this screen pops), not shown here.
        assertNull(vm.s.message)
        assertEquals(com.qualityspend.shared.model.RetirementLinkOutcome(com.qualityspend.shared.core.AppError.Offline.message, null), vm.s.notice)
    }

    @Test fun `a sync mid-wizard moves the ticked total, it isn't stored`() = runVm {
        backend.setRetirement(Retirement(RetirementSettings(), listOf(backend.data.retirementMatt), eligibleAccounts = backend.data.retirementAccounts))
        val vm = vm()
        vm.act(
            NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next,
            PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948")), Next,
            RetirementWizardAction.ToggleAccount(com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_IRA),
        )
        backend.setRetirement(Retirement(
            RetirementSettings(), listOf(backend.data.retirementMatt),
            eligibleAccounts = backend.data.retirementAccounts.map {
                if (it.accountId == com.qualityspend.shared.fake.FakeQualitySpendData.ACCOUNT_IRA) it.copy(balance = com.qualityspend.shared.model.Money(50_000_00)) else it
            },
        ))
        assertEquals("$50,000.00", assertIs<RetirementWizardContent.Balance>(vm.s.content).total!!.amount)
    }

    @Test fun `a member types the balance as before`() = runVm {
        backend.setRetirement(Retirement(RetirementSettings(), listOf(backend.data.retirementMatt), eligibleAccounts = backend.data.retirementAccounts))
        backend.setFamily(backend.data.memberFamily)
        val vm = vm()
        vm.act(NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next, PayChange(RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "1")), Next)
        assertFalse(assertIs<RetirementWizardContent.Balance>(vm.s.content).accountsFirst)
    }
}
