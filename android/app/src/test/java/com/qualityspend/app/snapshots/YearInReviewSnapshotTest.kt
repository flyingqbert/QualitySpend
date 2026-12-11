package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.yearreview.ShownYear
import com.qualityspend.app.feature.yearreview.YearInReviewScreen
import com.qualityspend.app.feature.yearreview.YearInReviewUiState
import com.qualityspend.app.feature.yearreview.previewYearInReviewState
import com.qualityspend.app.feature.yearreview.yearInReviewUiState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/** Year in review, opened from Overview's calendar button. */
class YearInReviewSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val today = FakeQualitySpendData().today

    private fun all(name: String, state: YearInReviewUiState) {
        for (look in Look.entries) paparazzi.snap(name, look) { YearInReviewScreen(state, {}, {}, {}) }
    }

    /** November "so far", December not started; the next arrow is off. */
    @Test fun currentYear() = all("year_current", previewYearInReviewState(2026))

    /** The first year with spending (it began in March): the previous arrow is off. */
    @Test fun firstYear() = all("year_first", previewYearInReviewState(2025))

    @Test fun empty() = all("year_empty", previewYearInReviewState(2024))

    /** Six-figure months and a month with more refunds than purchases. */
    @Test fun longAmounts() {
        val months = (1..12).map { SpendingMonth(YearMonth(2026, it), Money(if (it == 2) -12_345_678L else if (it > 11) 0 else 98_765_432L)) }
        all("year_long_amounts", yearInReviewUiState(ShownYear(2026, Loadable(SpendingYear(2026, months, Money(months.sumOf { it.total.cents }), 2024))), today))
    }

    @Test fun loading() = all("year_loading", yearInReviewUiState(ShownYear(2025, firstYear = 2024), today))

    @Test fun error() = all("year_error", yearInReviewUiState(ShownYear(2026, Loadable(error = AppError.Offline)), today))

    @Test fun staleError() = all("year_stale_error", previewYearInReviewState(2026).copy(staleError = AppError.Offline.readMessage))
}
