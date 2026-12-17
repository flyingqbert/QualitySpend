package com.qualityspend.shared

import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardAction.BalanceText
import com.qualityspend.shared.model.RetirementWizardAction.Back
import com.qualityspend.shared.model.RetirementWizardAction.FixWithdrawalAge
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
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Add person wizard's state machine. Today is the wireframe's (Dec 2026). */
class RetirementWizardTest {
    private val today = YearMonth(2026, 12)
    private val kellyPay = RetirementWizardAnswers.DEFAULT_PAY.copy(salaryText = "102,948", contributionText = "4", matchText = "75", matchUpToText = "4")

    private fun RetirementWizardAnswers.run(vararg actions: RetirementWizardAction) = actions.fold(this) { a, x -> RetirementWizard.reduce(a, x, today) }

    /** Kelly's answers (the wireframe's), up to the review. */
    private fun kellyAtReview() = RetirementWizardAnswers().run(
        NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next,
        PayChange(kellyPay), Next,
        BalanceText("416,672.81"), Next,
        PickStop(YearMonth(2037, 7)), Next,
        SetYears(40), Next,
    )

    @Test fun `each step checks its answers before moving on`() {
        var a = RetirementWizardAnswers().run(Next)
        assertEquals(RetirementWizardStep.Who, a.step)
        assertEquals("Enter a name.", a.nameError)
        assertEquals(RetirementInput.BIRTH_PROBLEM, a.birthError)

        a = a.run(NameText("Kelly"), PickBirth(YearMonth(1981, 7)))
        assertNull(a.nameError)
        assertNull(a.birthError)
        a = a.run(Next)
        assertEquals(RetirementWizardStep.Pay, a.step)
        a = a.run(Next)
        assertEquals(RetirementInput.AMOUNT_PROBLEM, a.pay.salaryError)
        assertEquals(RetirementWizardStep.Pay, a.step)
        a = a.run(PayChange(kellyPay), Next)
        assertEquals(RetirementWizardStep.Balance, a.step)
        a = a.run(Back)
        assertEquals(RetirementWizardStep.Pay, a.step)
        assertEquals("102,948", a.pay.salaryText)
        a = a.run(Next, Next)
        assertEquals(RetirementInput.AMOUNT_PROBLEM, a.balanceError)
        a = a.run(BalanceText("416,672.81"), Next, Next, Next)
        assertEquals(RetirementWizardStep.Review, a.step)
        // Back on the first step is the app's (it closes the wizard).
        assertEquals(RetirementWizardStep.Who, RetirementWizardAnswers().run(Back).step)
    }

    @Test fun `draft counts amounts not typed yet as zero and saves only when every step is valid`() {
        val partial = RetirementWizardAnswers().run(NameText(" Kelly "), PickBirth(YearMonth(1981, 7)))
        val d = RetirementWizard.draft(partial, today)!!
        assertEquals("Kelly", d.name)
        assertEquals(Money.ZERO, d.salary)
        assertEquals(Money.ZERO, d.balance)
        assertNull(RetirementWizard.readyToSave(partial, today))
        assertEquals(RetirementWizardStep.Pay, RetirementWizard.firstInvalid(partial, today))
        assertNull(RetirementWizard.draft(RetirementWizardAnswers(), today))

        val kelly = FakeQualitySpendData().retirementKelly
        assertEquals(kelly.toDraft(), RetirementWizard.readyToSave(kellyAtReview(), today))
    }

    @Test fun `the stop month follows birth and withdrawal age until it's tapped`() {
        var a = RetirementWizardAnswers().run(PickBirth(YearMonth(1981, 7)))
        assertEquals(YearMonth(2041, 7), RetirementWizard.stopMonth(a, today))
        // Lowering the withdrawal age moves the untouched stop month with it: no "Start at 60" fix.
        a = a.run(StepWithdrawalAge(-5))
        assertEquals(55, a.withdrawalAge)
        assertEquals(YearMonth(2036, 7), RetirementWizard.stopMonth(a, today))
        assertNull(RetirementWizard.withdrawalFixAge(a, today))
        a = a.run(PickBirth(YearMonth(1982, 1)))
        assertEquals(55, a.withdrawalAge) // set by hand: kept
        assertEquals(YearMonth(2037, 1), RetirementWizard.stopMonth(a, today))
        // Once tapped, it stays put.
        a = a.run(PickStop(YearMonth(2038, 1)))
        assertEquals(56, RetirementWizard.withdrawalFixAge(a, today))
        a = a.run(StepWithdrawalAge(1))
        assertEquals(YearMonth(2038, 1), RetirementWizard.stopMonth(a, today))
        assertNull(RetirementWizard.withdrawalFixAge(a, today))
    }

    @Test fun `withdrawals before the stop month block the dates step until the fix`() {
        var a = kellyAtReview().run(GoTo(RetirementWizardStep.Dates), PickStop(YearMonth(2043, 7)))
        assertEquals(62, RetirementWizard.withdrawalFixAge(a, today))
        assertFalse(RetirementWizard.isValid(a, RetirementWizardStep.Dates, today))
        a = a.run(Next)
        assertEquals(RetirementWizardStep.Dates, a.step)
        a = a.run(FixWithdrawalAge)
        assertEquals(62, a.withdrawalAge)
        assertTrue(RetirementWizard.isValid(a, RetirementWizardStep.Dates, today))
        assertEquals(RetirementWizardStep.Review, a.run(Next).step)
    }

    @Test fun `review rows jump to their step and come back, or stop where an answer is needed`() {
        var a = kellyAtReview().run(GoTo(RetirementWizardStep.Balance))
        assertEquals(RetirementWizardStep.Balance, a.step)
        assertTrue(a.fromReview)
        a = a.run(BalanceText("500,000"), Next)
        assertEquals(RetirementWizardStep.Review, a.step)
        // An earlier birth month puts withdrawals at 60 (Jan 2035) before the tapped stop (Jul 2037): Next stops at the dates.
        a = a.run(GoTo(RetirementWizardStep.Who), PickBirth(YearMonth(1975, 1)), Next)
        assertEquals(RetirementWizardStep.Dates, a.step)
        // Next on the review re-checks every step.
        val broken = kellyAtReview().copy(balanceText = "")
        assertEquals(RetirementWizardStep.Balance, broken.run(Next).step)
        assertEquals(RetirementWizardStep.Review, kellyAtReview().run(Next).step)
    }

    @Test fun `an older person starts withdrawals at today's age`() {
        // Born Jan 1955: 71 today, past the default 60.
        var a = RetirementWizardAnswers().run(PickBirth(YearMonth(1955, 1)))
        assertEquals(71, a.withdrawalAge)
        assertEquals(71..120, RetirementInput.wizardAgeRange(YearMonth(1955, 1), today))
        assertEquals(today, RetirementWizard.stopMonth(a, today))
        assertTrue(RetirementWizard.isValid(a, RetirementWizardStep.Dates, today))
        assertEquals(71, a.run(StepWithdrawalAge(-1)).withdrawalAge)
        // Not set by hand: a younger birth month goes back to the default.
        assertEquals(60, a.run(PickBirth(YearMonth(1981, 7))).withdrawalAge)
        a = a.run(StepWithdrawalAge(1))
        assertEquals(72, a.withdrawalAge)
        assertEquals(72, a.run(PickBirth(YearMonth(1981, 7))).withdrawalAge)
    }

    @Test fun `years stay in range and read as yr or yrs`() {
        assertEquals(1, RetirementWizardAnswers().run(SetYears(0)).years)
        assertEquals(80, RetirementWizardAnswers().run(SetYears(99)).years)
        assertEquals("1 yr", RetirementDisplay.yearsShort(1))
        assertEquals("40 yrs", RetirementDisplay.yearsShort(40))
        assertEquals(listOf(25, 30, 35, 40), RetirementInput.YEARS_PRESETS)
    }

    @Test fun `withdrawal fix display`() {
        val kelly = FakeQualitySpendData().retirementKelly.copy(stopWorkMonth = YearMonth(2043, 7))
        val fix = RetirementDisplay.withdrawalFix(kelly, today)!!
        assertEquals(62, fix.age)
        assertEquals("Start at 62", fix.button)
        assertNull(RetirementDisplay.withdrawalFix(kelly.copy(withdrawalAge = 62), today))
        assertNotNull(fix.text)
    }

    @Test fun `ticked accounts replace the typed balance, and the view offers them to the owner`() {
        val data = FakeQualitySpendData()
        val r = data.retirement
        val accounts = r.eligibleAccounts
        var a = RetirementWizardAnswers().run(NameText("Kelly"), PickBirth(YearMonth(1981, 7)), Next, PayChange(kellyPay), Next, Next)
        assertEquals(RetirementWizardStep.Balance, a.step, "nothing typed or ticked: stays")
        a = a.run(RetirementWizardAction.ToggleAccount(FakeQualitySpendData.ACCOUNT_401K), RetirementWizardAction.ToggleAccount(FakeQualitySpendData.ACCOUNT_ROTH))
        assertNull(a.balanceError)
        assertEquals(Money(100_770_058), RetirementWizard.tickedTotal(a, accounts))
        // Worked out from the plan as it is now: a sync mid-wizard moves the total.
        assertEquals(Money(41_667_281 + 39_530_046), RetirementWizard.tickedTotal(a, accounts.map { if (it.accountId == FakeQualitySpendData.ACCOUNT_401K) it.copy(balance = Money(41_667_281)) else it }))
        val view = com.qualityspend.shared.display.retirementWizardView(a, r.settings, today, r, canLink = true, now = data.now, zone = kotlinx.datetime.TimeZone.UTC)
        val balance = view.content as com.qualityspend.shared.display.RetirementWizardContent.Balance
        assertTrue(balance.accountsFirst)
        assertEquals("Tick the accounts to sync, or type the total.", balance.body)
        assertEquals(listOf(true, true, false), balance.sections.first().rows.map { it.checked })
        assertEquals("$1,007,700.58", balance.total!!.amount)
        // A member (or no accounts) gets today's step.
        val member = com.qualityspend.shared.display.retirementWizardView(a, r.settings, today, r, canLink = false, now = data.now, zone = kotlinx.datetime.TimeZone.UTC)
        assertFalse((member.content as com.qualityspend.shared.display.RetirementWizardContent.Balance).accountsFirst)

        a = a.run(Next, PickStop(YearMonth(2037, 7)), Next, SetYears(40), Next)
        val draft = assertNotNull(RetirementWizard.readyToSave(a, today, accounts))
        assertEquals(Money(100_770_058), draft.balance)
        assertEquals(listOf(FakeQualitySpendData.ACCOUNT_401K, FakeQualitySpendData.ACCOUNT_ROTH), draft.accountIds)
        val review = com.qualityspend.shared.display.retirementWizardView(a, r.settings, today, r, canLink = true, now = data.now, zone = kotlinx.datetime.TimeZone.UTC)
        val row = (review.content as com.qualityspend.shared.display.RetirementWizardContent.Review).rows.first { it.step == RetirementWizardStep.Balance }
        assertEquals("$1,007,700.58 · synced from 2 accounts", row.value)

        // Unticking both brings the typed field back (and its check).
        val back = a.run(GoTo(RetirementWizardStep.Balance))
            .run(RetirementWizardAction.ToggleAccount(FakeQualitySpendData.ACCOUNT_401K), RetirementWizardAction.ToggleAccount(FakeQualitySpendData.ACCOUNT_ROTH), Next)
        assertEquals(RetirementInput.AMOUNT_PROBLEM, back.balanceError)
    }
}
