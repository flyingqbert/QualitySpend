package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.upcoming.UpcomingSeriesSheet
import com.qualityspend.app.feature.upcoming.UpcomingSheetUiState
import com.qualityspend.app.feature.upcoming.previewUpcomingSheet
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertNotNull

/** The series sheet, from a card or screen row. */
class UpcomingSheetSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()

    private fun tall(look: Look) = Phone.copy(screenHeight = if (look == Look.LargeFont) 3500 else 2500)

    private fun all(name: String, state: UpcomingSheetUiState?) {
        val s = assertNotNull(state)
        for (look in Look.entries) paparazzi.snap(name, look, tall(look)) {
            SheetFrame { UpcomingSeriesSheet(s, {}, {}, {}, {}, asSheet = false) }
        }
    }

    /** Xcel Energy: a date range, "about $84" and the range note over the last 6 charges. */
    @Test fun varies() = all("upcoming_sheet_varies", previewUpcomingSheet(FakeUpcoming.XCEL, data))

    /** Spotify: Next charge "Late" and when it leaves the list. */
    @Test fun late() = all("upcoming_sheet_late", previewUpcomingSheet(FakeUpcoming.SPOTIFY, data))

    /** Costco Membership: labeled Recurring by hand, no cadence yet. */
    @Test fun dateUnknown() = all("upcoming_sheet_unknown", previewUpcomingSheet(FakeUpcoming.COSTCO, data))

    /** Netflix whose newest charge is still pending: "Charged Nov 1 · pending". */
    @Test fun pendingLast() {
        val list = data.upcoming.copy(items = data.upcoming.items.map { if (it.id == FakeUpcoming.NETFLIX) it.copy(lastPending = true) else it })
        all("upcoming_sheet_pending", previewUpcomingSheet(FakeUpcoming.NETFLIX, data, list))
    }

    /** The charges still loading, and failed to load. */
    @Test fun chargesLoading() = all("upcoming_sheet_charges_loading", previewUpcomingSheet(FakeUpcoming.NETFLIX, data, charges = Loadable(loading = true)))

    @Test fun chargesError() = all("upcoming_sheet_charges_error", previewUpcomingSheet(FakeUpcoming.NETFLIX, data, charges = Loadable(error = AppError.Offline)))
}
