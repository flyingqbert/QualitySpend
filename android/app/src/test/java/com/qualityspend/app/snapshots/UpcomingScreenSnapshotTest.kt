package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.upcoming.UpcomingScreen
import com.qualityspend.app.feature.upcoming.UpcomingUiState
import com.qualityspend.app.feature.upcoming.previewUpcomingState
import com.qualityspend.app.feature.upcoming.upcomingUiState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.Test

/** The Upcoming screen (Overview's card "See all"). */
class UpcomingScreenSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()

    /** Tall enough for every section, the hidden merchants and the note (taller at 150%). */
    private fun tall(look: Look) = Phone.copy(screenHeight = if (look == Look.LargeFont) 4700 else 2900)

    private fun all(name: String, state: UpcomingUiState, long: Boolean = false) {
        for (look in Look.entries) {
            if (long) paparazzi.snap(name, look, tall(look)) { UpcomingScreen(state, {}, {}) }
            else paparazzi.snap(name, look) { UpcomingScreen(state, {}, {}) }
        }
    }

    /** Late, Next 30 days with its total, Later, Date unknown, "Not recurring · 2" opened, the note. */
    @Test fun full() = all("upcoming_screen", previewUpcomingState(data, dismissedOpen = true), long = true)

    @Test fun empty() = all(
        "upcoming_screen_empty",
        upcomingUiState(Loadable(data.upcoming.copy(items = emptyList(), dismissed = emptyList())), data.today),
    )

    @Test fun loading() = all("upcoming_screen_loading", upcomingUiState(Loadable(loading = true), data.today))

    @Test fun error() = all("upcoming_screen_error", upcomingUiState(Loadable(error = AppError.Offline), data.today))

    /** Today's list kept while offline: the banner with "Try again" above it. */
    @Test fun offline() = all("upcoming_screen_offline", previewUpcomingState(data, Loadable(data.upcoming, error = AppError.Offline)), long = true)

    /** Yesterday's list after midnight, refetch failing: absolute dates ("Sun, Nov 29"), no total. */
    @Test fun stale() = all(
        "upcoming_screen_stale",
        upcomingUiState(Loadable(data.upcoming, error = AppError.Offline), data.today.plus(DatePeriod(days = 1))),
        long = true,
    )
}
