package com.qualityspend.shared

import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.PaycheckScheduleDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.increaseText
import com.qualityspend.shared.display.nextContribution
import com.qualityspend.shared.display.percentText
import com.qualityspend.shared.display.projectionText
import com.qualityspend.shared.display.scheduleText
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.display.text
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.model.AutoIncrease
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.ScheduleEdit
import com.qualityspend.shared.model.ScheduleSide
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.repo.changesFrom
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Savings goals, phase 4: paychecks and auto increase (maths, text, the fake). */
class GoalPaychecksTest {
    private val data = FakeQualitySpendData()
    /** Sat, Nov 28, 2026. */
    private val today = data.today
    private val acme = PaycheckSchedule("acme", "Acme Corp Payroll", every = 1, counted = 0, lastOn = LocalDate(2026, 11, 27), cadenceDays = 14)

    private fun goal(saved: Long = 170_000, paycheck: PaycheckSchedule? = null, increase: AutoIncrease? = null, contribution: Long = 20_000) =
        SavingsGoal("g1", "Couch", 0, Money(500_000), "acc", Money(contribution), 1, GoalStatus.Active, Money(saved), LocalDate(2026, 5, 20),
            LocalDate(2026, 11, 1), paycheck, increase)

    private fun pct(bp: Long, months: Int, next: LocalDate) = AutoIncrease(IncreasePlan(IncreaseKind.Percent, bp, months), next)

    // ---------- maths ----------

    @Test fun `increases round half up to the cent and are skipped before the schedule start`() {
        val plan = IncreasePlan(IncreaseKind.Percent, 500, 3)
        assertEquals(Money(35_000), GoalMath.increased(Money(33_333), plan)) // + 1,666.65 cents
        assertEquals(Money(21_000), GoalMath.increased(Money(20_000), plan))
        assertEquals(Money(22_500), GoalMath.increased(Money(20_000), IncreasePlan(IncreaseKind.Amount, 2_500, 1)))
        assertEquals(Money(GoalMath.MAX_CENTS), GoalMath.increased(Money(GoalMath.MAX_CENTS), plan))

        val inc = AutoIncrease(plan, LocalDate(2027, 3, 1))
        assertEquals(Money(20_000) to LocalDate(2027, 3, 1), GoalMath.applyIncreases(Money(20_000), inc, LocalDate(2026, 5, 20), LocalDate(2027, 2, 28)))
        assertEquals(Money(21_000) to LocalDate(2027, 6, 1), GoalMath.applyIncreases(Money(20_000), inc, LocalDate(2026, 5, 20), LocalDate(2027, 3, 1)))
        assertEquals(Money(22_050) to LocalDate(2027, 9, 1), GoalMath.applyIncreases(Money(20_000), inc, LocalDate(2026, 5, 20), LocalDate(2027, 6, 30)))
        // Back to saving on Jun 10: the Mar 1 and Jun 1 increases aren't caught up.
        assertEquals(Money(20_000) to LocalDate(2027, 9, 1), GoalMath.applyIncreases(Money(20_000), inc, LocalDate(2027, 6, 10), LocalDate(2027, 6, 30)))
        assertEquals(LocalDate(2027, 2, 28), GoalMath.plusMonths(LocalDate(2026, 11, 30), 3))
        // Anchored: Jan 31 → Feb 28 → Mar 31 (no drift to the 28th).
        val monthEnd = AutoIncrease(IncreasePlan(IncreaseKind.Amount, 100, 1), LocalDate(2027, 2, 28), anchor = LocalDate(2027, 1, 31))
        assertEquals(Money(10_100) to LocalDate(2027, 3, 31), GoalMath.applyIncreases(Money(10_000), monthEnd, LocalDate(2026, 5, 20), LocalDate(2027, 3, 1)))
        assertEquals(LocalDate(2027, 4, 30), GoalMath.applyIncreases(Money(10_000), monthEnd, LocalDate(2026, 5, 20), LocalDate(2027, 3, 31)).second)
    }

    @Test fun `one rule decides what an edit resets`() {
        val acmeEvery2 = ScheduleSide("acme", 2, 3)
        assertEquals(ScheduleEdit(false, false, false), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2, accountChanged = false))
        assertEquals(ScheduleEdit(true, true, false), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2, accountChanged = true))
        assertEquals(ScheduleEdit(false, true, false), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2.copy(every = 3), false))
        assertEquals(ScheduleEdit(true, true, false), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2.copy(payer = "venmo"), false))
        assertEquals(ScheduleEdit(true, false, false), GoalMath.scheduleEdit(acmeEvery2, ScheduleSide(null, 1, 3), false))
        assertEquals(ScheduleEdit(true, true, false), GoalMath.scheduleEdit(ScheduleSide(null, 1, 3), acmeEvery2, false))
        // A monthly goal moving accounts keeps its schedule.
        assertEquals(ScheduleEdit(false, false, false), GoalMath.scheduleEdit(ScheduleSide(null), ScheduleSide(null), true))
        assertEquals(ScheduleEdit(false, false, true), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2.copy(increaseMonths = 6), false))
        assertEquals(ScheduleEdit(false, false, true), GoalMath.scheduleEdit(ScheduleSide(null), ScheduleSide(null, increaseMonths = 12), false))
        assertEquals(ScheduleEdit(false, false, false), GoalMath.scheduleEdit(acmeEvery2, acmeEvery2.copy(increaseMonths = null), false))
    }

    @Test fun `every Nth paycheck, starting with the first`() {
        assertEquals(listOf(true, false, true, false), (0..3).map { GoalMath.paycheckSaves(it, 2) })
        assertEquals(listOf(true, true), (0..1).map { GoalMath.paycheckSaves(it, 1) })
        assertEquals(listOf(1, 3, 2, 1), (0..3).map { GoalMath.paychecksUntilNext(it, 3) })
        // Last Nov 27, every 14 days: Dec 11, then Dec 25.
        assertEquals(LocalDate(2026, 12, 11), GoalMath.expectedPaycheck(acme, today))
        assertEquals(LocalDate(2026, 12, 25), GoalMath.expectedPaycheck(acme, today, 2))
        // A late paycheck rolls forward to today or later.
        assertEquals(LocalDate(2027, 1, 8), GoalMath.expectedPaycheck(acme, LocalDate(2026, 12, 26)))
        assertNull(GoalMath.expectedPaycheck(acme.copy(cadenceDays = null), today))
    }

    @Test fun `projection follows paychecks and increases`() {
        // $3,300 to go at $200 every 2 weeks from Dec 11: 17 paychecks (the last cut to $100) → Jul 23, 2027.
        assertEquals(LocalDate(2027, 7, 23), GoalMath.projectedReachDate(goal(paycheck = acme), today))
        // Every other paycheck: twice as long (the 17th, 448 days after Dec 11).
        assertEquals("Reaches \$5,000 by Mar 2028", goal(paycheck = acme.copy(every = 2)).projectionText(today))
        assertNull(goal(paycheck = acme.copy(cadenceDays = null)).projectionText(today))
        // Monthly $200 with +50% every month from Jan 1: 200 (Dec), 300, 450, 675, 1012.50, 1518.75 → May 2027.
        assertEquals("Reaches \$5,000 by May 2027", goal(increase = pct(5_000, 1, LocalDate(2027, 1, 1))).projectionText(today))
    }

    // ---------- display ----------

    @Test fun `schedule, next and increase text`() {
        assertEquals("\$200 every paycheck", goal(paycheck = acme).scheduleText())
        assertEquals("\$200 every other paycheck", goal(paycheck = acme.copy(every = 2)).scheduleText())
        assertEquals("\$200 every 3 paychecks", goal(paycheck = acme.copy(every = 3)).scheduleText())
        assertEquals("Next: \$200 around Dec 11", goal(paycheck = acme).nextContribution(today)!!.text)
        // Every other, one counted: the one after next.
        assertEquals("Next: \$200 around Dec 25", goal(paycheck = acme.copy(every = 2, counted = 1)).nextContribution(today)!!.text)
        assertEquals("Next: \$200 on the next paycheck", goal(paycheck = acme.copy(cadenceDays = null)).nextContribution(today)!!.text)
        assertEquals("Next: \$200 in 2 paychecks", goal(paycheck = acme.copy(every = 2, counted = 1, lastOn = null)).nextContribution(today)!!.text)
        assertEquals("\$3,300 to go · next \$200 around Dec 11", goal(paycheck = acme).display(today).progressLine)

        // An increase due on the next date applies to it.
        val rising = goal(increase = pct(500, 3, LocalDate(2026, 12, 1)))
        assertEquals("Next: \$210 on Dec 1", rising.nextContribution(today)!!.text)
        assertEquals("Increases 5% every 3 months · next on Dec 1", rising.increaseText(today))
        assertEquals("Increases 5% every 3 months · next on Dec 1", rising.display(today).increaseText)
        // Already due yesterday (the job hasn't run yet): counted in, and the next one shown.
        val due = goal(increase = pct(250, 1, LocalDate(2026, 11, 1)))
        assertEquals("\$205 on the 1st", due.scheduleText(today))
        assertEquals("Increases 2.5% every month · next on Dec 1", due.increaseText(today))
        // Due today: counted in, like the job's first run today.
        val dueToday = goal(increase = pct(500, 12, today))
        assertEquals("\$210 on the 1st", dueToday.scheduleText(today))
        // A year out shows the year, so it never reads as today.
        assertEquals("Increases 5% every 12 months · next on Nov 28, 2027", dueToday.increaseText(today))
        assertEquals("Next: \$200 around Nov 26, 2027", goal(paycheck = acme.copy(every = 26, counted = 1)).nextContribution(today)!!.text)
        assertEquals(
            "Increases \$25 every month · next on Mar 1",
            goal(increase = AutoIncrease(IncreasePlan(IncreaseKind.Amount, 2_500, 1), LocalDate(2027, 3, 1))).increaseText(today),
        )
        assertNull(goal(saved = 500_000, increase = pct(500, 3, LocalDate(2027, 3, 1))).copy(status = GoalStatus.Reached).increaseText(today))
        assertEquals(listOf("5%", "2.5%", "0.25%", "100%"), listOf(500L, 250L, 25L, 10_000L).map(::percentText))

        val candidates = data.paycheckCandidates.getValue(ACCOUNT_SAMPLE)
        assertEquals("Every 2 weeks · last \$2,150 on Nov 27", candidates[0].subtitle())
        assertEquals("2 deposits · last \$40 on Nov 3", candidates[1].subtitle())
        assertEquals("Paycheck", data.couchEntries.first().copy(fromPaycheck = true).display(today).title)
    }

    // ---------- drafts and the wire ----------

    @Test fun `edits restart the paycheck count and move the next increase like the server`() {
        val base = goal(paycheck = acme.copy(every = 2, counted = 3), increase = pct(500, 3, LocalDate(2027, 2, 1)))
        fun draft(paycheck: PaycheckSchedule? = base.paycheck, increase: IncreasePlan? = base.increase?.plan) =
            GoalDraft("Couch", Money(500_000), "acc", Money(20_000), 1, paycheck, increase)

        assertEquals(base.paycheck, base.edited(draft(), today).paycheck)
        assertEquals(0, base.edited(draft(acme.copy(every = 3)), today).paycheck!!.counted)
        val newPayer = base.edited(draft(acme.copy(payer = "other")), today)
        assertEquals(today, newPayer.scheduleStart)
        // Another account for the same payer: restarts too.
        val moved = base.edited(draft().copy(accountId = "acc-2"), today)
        assertEquals(today, moved.scheduleStart)
        assertEquals(0, moved.paycheck!!.counted)
        val monthly = base.edited(draft(paycheck = null), today)
        assertEquals(GoalSchedule.DayOfMonth, monthly.schedule)
        assertEquals(today, monthly.scheduleStart)

        assertEquals(LocalDate(2027, 2, 1), base.edited(draft(increase = IncreasePlan(IncreaseKind.Amount, 1_000, 3)), today).increase!!.nextOn)
        assertEquals(LocalDate(2027, 5, 28), base.edited(draft(increase = IncreasePlan(IncreaseKind.Percent, 500, 6)), today).increase!!.nextOn)
        assertNull(base.edited(draft(increase = null), today).increase)
        assertEquals(LocalDate(2026, 12, 28), draft(increase = IncreasePlan(IncreaseKind.Amount, 1_000, 1)).newGoal(today).increase!!.nextOn)

        // Only what changed goes on the wire; turning the increase off sends "off".
        assertEquals(UpdateGoalRequest(), draft().changesFrom(base))
        assertEquals(UpdateGoalRequest(paycheckEvery = 3), draft(acme.copy(every = 3)).changesFrom(base))
        assertEquals(UpdateGoalRequest(schedule = "day_of_month"), draft(paycheck = null).changesFrom(base))
        assertEquals("off", draft(increase = null).changesFrom(base).autoIncrease!!.kind)
        assertEquals(AutoIncreaseDto("amount", 1_000, 3), draft(increase = IncreasePlan(IncreaseKind.Amount, 1_000, 3)).changesFrom(base).autoIncrease)
    }

    @Test fun `the wire maps to the model`() {
        val dto = SavingsGoalDto(
            "g", "Couch", 0, 500_000, "acc", 20_000, "paycheck", 1, "active", 0, "2026-11-28", null,
            paycheck = PaycheckScheduleDto("acme", "Acme Corp Payroll", 2, 1, "2026-11-27", 14),
            autoIncrease = AutoIncreaseDto("percent", 500, 3, "2027-02-28"),
        )
        val g = dto.toDomain()
        assertEquals(PaycheckSchedule("acme", "Acme Corp Payroll", 2, 1, LocalDate(2026, 11, 27), 14), g.paycheck)
        assertEquals(pct(500, 3, LocalDate(2027, 2, 28)), g.increase)
        // An unknown kind from a newer server reads as no increase.
        assertNull(dto.copy(autoIncrease = AutoIncreaseDto("compound", 1, 1, "2027-01-01")).toDomain().increase)
    }

    @Test fun `the fake lists paychecks and creates paycheck goals`() = runTest {
        val b = FakeBackend()
        val candidates = (b.goals.paycheckCandidates(ACCOUNT_SAMPLE) as ApiResult.Ok).value
        assertEquals("Acme Corp Payroll", candidates.first().name)
        val draft = GoalDraft("Bike", Money(120_000), ACCOUNT_SAMPLE, Money(10_000), 1, candidates.first().schedule(2), IncreasePlan(IncreaseKind.Amount, 500, 6))
        val created = assertIs<ApiResult.Ok<SavingsGoal>>(b.goals.create(draft)).value
        assertEquals(2, created.paycheck!!.every)
        assertEquals(LocalDate(2027, 5, 28), created.increase!!.nextOn)
        assertEquals(Money.ZERO, created.saved) // no paycheck today
    }
}
