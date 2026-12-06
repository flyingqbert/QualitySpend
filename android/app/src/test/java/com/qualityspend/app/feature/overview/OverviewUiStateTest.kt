package com.qualityspend.app.feature.overview

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalStatus
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.qualityspend.shared.model.Retirement

/** The Saving card: `/v1/overview`'s goals, or the goals repository's once loaded; the mapper decides which and how they read. */
class OverviewUiStateTest {
    private val data = FakeQualitySpendData()
    private val backend = FakeBackend(data)
    private val overview = Loadable(backend.overview.overview(data.month).value.value)

    private fun state(goals: List<com.qualityspend.shared.model.SavingsGoal>?, month: YearMonth = data.month) =
        overviewUiState(overview, month, data.today, data.now, backend.categories::nameOf, goals = goals)

    @Test fun `without loaded goals the card comes from the overview call, and none there means no card`() {
        assertEquals(listOf("Couch", "Summer trip"), state(goals = null).goals.map { it.model.categoryName })
        val none = overview.copy(value = overview.value!!.copy(goalsSummary = com.qualityspend.shared.model.GoalsSummary()))
        assertEquals(emptyList(), overviewUiState(none, data.month, data.today, data.now, backend.categories::nameOf).goals)
    }

    @Test fun `the card's total line is the server's totals, recomputed once goals are live`() {
        val sent = overview.copy(value = overview.value!!.copy(goalsSummary = overview.value!!.goalsSummary.copy(count = 2, totalSaved = com.qualityspend.shared.model.Money(1_000_00), totalGoal = com.qualityspend.shared.model.Money(5_000_00))))
        assertEquals("$1,000 saved of $5,000", overviewUiState(sent, data.month, data.today, data.now, backend.categories::nameOf).savingTotal)
        val live = data.goals.map { it.copy(saved = com.qualityspend.shared.model.Money(100_00), goal = com.qualityspend.shared.model.Money(200_00)) }
        assertEquals("$200 saved of $400", state(live).savingTotal)
        assertEquals(null, state(live, month = YearMonth(2025, 1)).savingTotal)
    }

    @Test fun `active and reached goals only, completed ones dropped`() {
        val goals = data.goals + data.trip.copy(id = "goal-bike", name = "Bike", position = 2, status = GoalStatus.Completed)
        assertEquals(listOf("Couch", "Summer trip"), state(goals).goals.map { it.model.categoryName })
    }

    @Test fun `a goal whose account is gone reads as paused`() {
        val rows = state(listOf(data.couch.copy(accountId = "gone"), data.trip)).goals
        assertEquals("Paused: pick an account", rows.first().model.status)
        assertEquals("Goal reached", rows[1].model.status)
    }

    @Test fun `the card is about now, so it is hidden on other months`() {
        assertEquals(emptyList(), state(data.goals, month = YearMonth(2026, 10)).goals)
    }

    @Test fun `Retirement card is hidden until loaded, set-up with nobody, else the household`() {
        assertNull(state(goals = null).retirement)
        val empty = overviewUiState(overview, data.month, data.today, data.now, backend.categories::nameOf, retirement = Retirement())
        assertEquals(RetirementCardModel.SetUp, empty.retirement)
        val full = overviewUiState(overview, data.month, data.today, data.now, backend.categories::nameOf, retirement = data.retirement)
        val card = assertIs<RetirementCardModel.Summary>(full.retirement).overview.value
        assertEquals("\$1,424,373.39", card.balance)
        assertTrue(card.description.startsWith("Retirement savings today \$1,424,373.39. "), card.description)
        assertTrue(card.description.endsWith(" a month after tax starting in 2041. Open Retirement"), card.description)
    }
}
