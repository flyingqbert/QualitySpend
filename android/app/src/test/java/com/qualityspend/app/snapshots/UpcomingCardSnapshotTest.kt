package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.upcoming.UpcomingCard
import com.qualityspend.app.feature.upcoming.UpcomingCardModel
import com.qualityspend.app.feature.upcoming.previewUpcomingCard
import com.qualityspend.shared.display.upcomingCard
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.UpcomingSection
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertNotNull

/** Overview › Upcoming on its own (so it's whole at 150%); Overview's own snapshot shows it in place. */
class UpcomingCardSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()

    private fun all(name: String, card: UpcomingCardModel?) {
        val model = assertNotNull(card)
        for (look in Look.entries) paparazzi.snap(name, look) { Box(Modifier.padding(16.dp)) { UpcomingCard(model, {}, {}, {}) } }
    }

    /** Spotify late (at most 1 Late, first), then the next three by date; "About $2,356 in the next 30 days". */
    @Test fun default() = all("upcoming_card", previewUpcomingCard(data))

    /** Series exist but nothing is due in 30 days: the Late row stays, then the one muted line. */
    @Test fun nothingIn30Days() {
        val list = data.upcoming.let { l -> l.copy(items = l.items.filterNot { it.section == UpcomingSection.Next30 }) }
        all("upcoming_card_nothing_due", upcomingCard(Loadable(list), data.today, isCurrentMonth = true))
    }

    /** First load failed, nothing cached: the read error and "Try again". */
    @Test fun loadError() = all("upcoming_card_error", upcomingCard(Loadable(error = AppError.Offline), data.today, isCurrentMonth = true))

    /** Yesterday's list after midnight with the refetch failing: no rows, no total, the error and "Try again". */
    @Test fun stale() = all(
        "upcoming_card_stale",
        upcomingCard(Loadable(data.upcoming, error = AppError.Offline), data.today.plus(DatePeriod(days = 1)), isCurrentMonth = true),
    )

    /** Yesterday's list while its refetch is in flight: one placeholder row, never a header-only card. */
    @Test fun staleRefetching() = all(
        "upcoming_card_stale_refetching",
        upcomingCard(Loadable(data.upcoming, loading = true), data.today.plus(DatePeriod(days = 1)), isCurrentMonth = true),
    )
}
