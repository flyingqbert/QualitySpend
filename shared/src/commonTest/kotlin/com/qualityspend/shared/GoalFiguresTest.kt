package com.qualityspend.shared

import com.qualityspend.shared.api.GoalDerivedDto
import com.qualityspend.shared.api.NextContributionDto
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.nextContribution
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.AutoIncrease
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.GoalStatusKey
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.goalPreviewDto
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.model.withDerived
import com.qualityspend.shared.model.withSaved
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Goals' server-computed values (web/PLAN.md §9 gaps 3–4): the server fills `derived` with the same goal math and
 * display the apps run, and the display uses them while the goal is still the one they were worked out for.
 */
class GoalFiguresTest {
    private val data = FakeQualitySpendData()
    private val today = data.today
    private val accounts = data.connections.flatMap { it.accounts }

    /** What a device gets back from the server for [goal]. */
    private fun fromServer(goal: SavingsGoal, accountCanHold: Boolean = true, asOf: LocalDate = today): SavingsGoal =
        goal.toDto().withDerived(asOf, accountCanHold).toDomain()

    private val paycheckGoal = data.couch.copy(
        id = "pay", paycheck = PaycheckSchedule("acme", "Acme Corp Payroll", every = 2, counted = 1, lastOn = LocalDate(2026, 11, 27), cadenceDays = 14),
        increase = AutoIncrease(IncreasePlan(IncreaseKind.Percent, 500, 3), LocalDate(2026, 12, 1)),
    )

    @Test fun `the server's goal values are the shared math`() {
        val d = data.couch.toDto().withDerived(today, accountCanHold = true).derived!!
        assertEquals(
            GoalDerivedDto(
                asOf = "2026-11-28", leftCents = 330_000, percent = 34, effectiveContributionCents = 20_000,
                nextContribution = NextContributionDto("2026-12-01", 20_000, null, "Next: \$200 on Dec 1"),
                increaseNextOn = null, projectedReachMonth = "2028-04", projectionText = "Reaches \$5,000 by Apr 2028",
                pausedByAccount = false, canPause = true, canWithdraw = true, canPayFrom = true,
                statusKey = "schedule", statusText = "\$200 on the 1st", scheduleText = "\$200 on the 1st",
                progressText = "\$3,300 to go · next \$200 on Dec 1", increaseText = null,
            ),
            d,
        )
        // Reached: nothing scheduled, nothing projected, still holds money.
        data.trip.toDto().withDerived(today, accountCanHold = true).derived!!.let {
            assertEquals(listOf<Any?>("reached", "Goal reached", "Goal reached", null, null, false), listOf(it.statusKey, it.statusText, it.progressText, it.nextContribution, it.projectedReachMonth, it.canPause))
            assertTrue(it.canWithdraw && it.canPayFrom)
        }
    }

    @Test fun `paychecks and auto increases`() {
        val d = paycheckGoal.toDto().withDerived(today, accountCanHold = true).derived!!
        // counted 1 of every 2: the paycheck after next (Dec 25) saves; the 5% increase on Dec 1 is applied by then.
        assertEquals(NextContributionDto("2026-12-25", 21_000, 2, "Next: \$210 around Dec 25"), d.nextContribution)
        assertEquals(20_000L, d.effectiveContributionCents)
        assertEquals("2026-12-01", d.increaseNextOn)
        assertEquals("\$200 every other paycheck", d.scheduleText)
        assertEquals("Increases 5% every 3 months · next on Dec 1", d.increaseText)
        // Past the increase date the contribution is the increased one.
        val later = paycheckGoal.toDto().withDerived(LocalDate(2026, 12, 2), accountCanHold = true).derived!!
        assertEquals(21_000L, later.effectiveContributionCents)
        assertEquals("2027-03-01", later.increaseNextOn)
    }

    @Test fun `paused by account, auto save off, saving paused, closed`() {
        data.couch.toDto().withDerived(today, accountCanHold = false).derived!!.let {
            assertEquals(listOf<Any?>("needs_account", "Paused: pick an account", "\$3,300 to go", null, null, true, false),
                listOf(it.statusKey, it.statusText, it.progressText, it.nextContribution, it.projectedReachMonth, it.pausedByAccount, it.canPause))
        }
        data.couch.copy(autoSave = false).toDto().withDerived(today, true).derived!!.let {
            assertEquals(listOf<Any?>("auto_save_off", "Auto save off", null, null, false), listOf(it.statusKey, it.statusText, it.scheduleText, it.nextContribution, it.canPause))
        }
        data.couch.copy(savingPaused = true).toDto().withDerived(today, true).derived!!.let {
            assertEquals(listOf<Any?>("saving_paused", "Paused", null, null, true), listOf(it.statusKey, it.statusText, it.nextContribution, it.projectedReachMonth, it.canPause))
        }
        data.couch.copy(status = GoalStatus.Completed).toDto().withDerived(today, false).derived!!.let {
            // Paused-by-account is only for an active goal; a closed one can't be withdrawn from or paid from.
            assertEquals(listOf<Any?>("completed", "Completed", false, false, false, false), listOf(it.statusKey, it.statusText, it.pausedByAccount, it.canWithdraw, it.canPayFrom, it.canPause))
        }
        data.trip.copy(kept = true, saved = Money(15_000)).toDto().withDerived(today, true).derived!!.let {
            assertEquals(listOf("kept", "Kept · not saving"), listOf(it.statusKey, it.statusText))
        }
    }

    @Test fun `a device shows exactly what it would work out itself`() {
        for (goal in listOf(data.couch, data.trip, paycheckGoal, data.couch.copy(savingPaused = true), data.couch.copy(autoSave = false))) {
            val server = fromServer(goal)
            assertNotNull(server.figures)
            assertEquals(goal.display(today, accounts), server.display(today, accounts))
            assertEquals(goal.display(today, null), server.display(today, null))
            assertEquals(goal.nextContribution(today, accounts), server.nextContribution(today, accounts))
        }
    }

    @Test fun `without accounts, the server's paused-by-account beats a guess`() {
        val server = fromServer(data.couch, accountCanHold = false)
        val d = server.display(today, accounts = null)
        assertEquals(listOf<Any?>("Paused: pick an account", true, false, GoalStatusKey.NeedsAccount), listOf(d.statusText, d.paused, d.canPause, d.statusKey))
        assertNull(server.nextContribution(today))
        // The device alone (no accounts loaded) can't tell: it only calls a goal with no account paused.
        assertFalse(data.couch.display(today, null).paused)
    }

    @Test fun `figures are dropped once they no longer describe the goal`() {
        val server = fromServer(data.couch, accountCanHold = false)
        // Accounts on screen that disagree (the account is usable here): worked out locally.
        assertEquals(data.couch.display(today, accounts), server.display(today, accounts))
        // An optimistic edit (money added, not refreshed): the copy keeps the stale figures but works it out locally.
        val added = fromServer(data.couch).withSaved(Money(50_000), today)
        assertEquals("\$2,800 to go · next \$200 on Dec 1", added.display(today, accounts).progressLine)
        // Another day: local.
        val tomorrow = LocalDate(2026, 11, 29)
        assertEquals(data.couch.display(tomorrow, null), fromServer(data.couch, accountCanHold = false).display(tomorrow, null))
        // An unknown status key (a newer server): no figures at all.
        val dto = data.couch.toDto().withDerived(today, true)
        assertNull(dto.copy(derived = dto.derived!!.copy(statusKey = "something_new")).toDomain().figures)
    }

    @Test fun `the server's preview is the editor's local preview`() {
        val draft = GoalDraft("Couch", Money(500_000), null, Money(30_000), 15, increase = IncreasePlan(IncreaseKind.Amount, 2_500, 6))
        val edited = goalPreviewDto(data.couch.toDto(), draft, today, accountCanHold = true).toDomain()
        val local = data.couch.edited(draft, today)
        assertEquals(local.copy(figures = null), edited.copy(figures = null))
        assertEquals(local.display(today), edited.display(today))
        assertEquals(local.nextContribution(today), edited.nextContribution(today))
        assertEquals("Next: \$300 on Dec 15", edited.figures!!.next!!.text)

        val newDraft = draft.copy(name = "Car", goal = Money(1_000_000), accountId = FakeQualitySpendData.ACCOUNT_SAMPLE)
        val created = goalPreviewDto(null, newDraft, today, accountCanHold = true)
        assertEquals("preview", created.id)
        assertEquals(newDraft.newGoal(today, "preview").display(today), created.toDomain().display(today))
        assertEquals("2026-12-15", created.derived!!.nextContribution!!.date)
        assertNotNull(created.derived!!.projectedReachMonth)
    }
}
