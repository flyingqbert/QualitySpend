package com.qualityspend.app.feature.overview

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalStatus
import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals

/** The Saving card's rows come only from the goals repository (P8); the mapper decides which and how they read. */
class OverviewUiStateTest {
    private val data = FakeQualitySpendData()
    private val backend = FakeBackend(data)
    private val overview = Loadable(backend.overview.overview(data.month).value.value)

    private fun state(goals: List<com.qualityspend.shared.model.SavingsGoal>?, month: YearMonth = data.month) =
        overviewUiState(overview, month, data.today, data.now, backend.categories::nameOf, goals = goals)

    @Test fun `no card until goals load`() {
        assertEquals(emptyList(), state(goals = null).goals)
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
}
