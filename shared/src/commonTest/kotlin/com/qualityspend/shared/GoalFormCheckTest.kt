package com.qualityspend.shared

import com.qualityspend.shared.display.GoalFormField
import com.qualityspend.shared.display.GoalFormInput
import com.qualityspend.shared.display.GoalFormProblem
import com.qualityspend.shared.display.check
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The goal editor's Save check (shared by Android, iOS and the web's golden port). */
class GoalFormCheckTest {
    private val couch = FakeQualitySpendData().couch

    @Test fun `an empty form says what's missing, in form order`() {
        val c = GoalFormInput().check()
        assertEquals(
            listOf(GoalFormField.Name, GoalFormField.Goal, GoalFormField.Account, GoalFormField.Amount),
            c.problems.keys.toList(),
        )
        assertEquals(GoalFormProblem.AmountMissing, c.problems[GoalFormField.Amount])
        assertNull(c.draft)
    }

    @Test fun `a valid form gives the draft`() {
        val c = GoalFormInput("  Couch ", "5,000", "acc", amountText = "200", dayText = "1").check()
        assertEquals(emptyMap(), c.problems)
        val d = assertNotNull(c.draft)
        assertEquals("Couch", d.name)
        assertEquals(Money(500_000), d.goal)
        assertEquals(Money(20_000), d.contribution)
        assertEquals(1, d.scheduleDay)
    }

    @Test fun `auto save off checks only the name, goal and account`() {
        val c = GoalFormInput("Gift", "100", "acc", autoSave = false, amountText = "", dayText = "", increaseOn = true).check()
        assertEquals(emptyMap(), c.problems)
        assertEquals(Money.ZERO, c.draft!!.contribution)
        assertNull(c.draft!!.increase)
    }

    @Test fun `paychecks need a payer and a sensible every`() {
        val c = GoalFormInput("Trip", "100", "acc", amountText = "10", schedule = GoalSchedule.Paycheck, dayText = "", everyText = "99").check()
        assertEquals(GoalFormProblem.PaycheckMissing, c.problems[GoalFormField.Paycheck])
        assertEquals(GoalFormProblem.EveryInvalid, c.problems[GoalFormField.Every])
        assertNull(c.problems[GoalFormField.Day])
        val ok = c.let { GoalFormInput("Trip", "100", "acc", amountText = "10", schedule = GoalSchedule.Paycheck, paycheck = PaycheckSchedule("acme", "Acme"), everyText = "2").check() }
        assertEquals(2, ok.draft!!.paycheck!!.every)
    }

    @Test fun `increase problems depend on its kind`() {
        val base = GoalFormInput("Trip", "100", "acc", amountText = "10", increaseOn = true, increaseText = "150", increaseMonthsText = "0")
        assertEquals(GoalFormProblem.IncreasePercentInvalid, base.check().problems[GoalFormField.Increase])
        assertEquals(GoalFormProblem.IncreaseMonthsInvalid, base.check().problems[GoalFormField.IncreaseMonths])
        val amount = base.copy(increaseKind = IncreaseKind.Amount, increaseMonthsText = "6").check()
        assertEquals(IncreasePlan(IncreaseKind.Amount, 15_000, 6), amount.draft!!.increase)
    }

    @Test fun `an edit without an account can still be saved, and the form reads back a goal`() {
        assertNull(GoalFormInput("Couch", "10", amountText = "1").check(accountRequired = false).problems[GoalFormField.Account])
        val f = GoalFormInput.from(couch.copy(scheduleDay = GoalMath.LAST_DAY))
        assertEquals("5000", f.goalText)
        assertEquals("28", f.dayText)
        assertEquals(true, f.lastDay)
    }
}
