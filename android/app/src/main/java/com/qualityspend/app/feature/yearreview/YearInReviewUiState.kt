package com.qualityspend.app.feature.yearreview

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.display.YearReviewModel
import com.qualityspend.shared.display.YearSwitcherModel
import com.qualityspend.shared.model.SpendingYear
import kotlinx.datetime.LocalDate

@Immutable
data class YearInReviewUiState(
    /** Stays while a year loads or fails, so the arrows always lead somewhere. */
    val switcher: YearSwitcherModel,
    /** Null until the year has loaded. */
    val review: YearReviewModel? = null,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val message: UiMessage? = null,
) {
    val loading: Boolean get() = review == null && error == null
}

sealed interface YearInReviewAction {
    data object PreviousYear : YearInReviewAction
    data object NextYear : YearInReviewAction
    data object Sync : YearInReviewAction
    data object Retry : YearInReviewAction
    data object MessageShown : YearInReviewAction
}

/** The year on screen and what's loaded of it. */
data class ShownYear(
    val year: Int,
    val data: Loadable<SpendingYear> = Loadable(),
    /** The first year with spending, from whichever year loaded last; null until one has. */
    val firstYear: Int? = data.value?.firstYear,
)

/** Pure mapper: the year shown → the screen. */
fun yearInReviewUiState(shown: ShownYear, today: LocalDate, syncing: Boolean = false, message: UiMessage? = null): YearInReviewUiState {
    val loaded = shown.data.value
    val error = shown.data.error?.readMessage
    return YearInReviewUiState(
        switcher = YearReviewDisplay.switcher(shown.year, shown.firstYear, today),
        review = loaded?.let { YearReviewDisplay.model(it, today) },
        error = if (loaded == null) error else null,
        staleError = if (loaded != null) error else null,
        syncing = syncing,
        message = message,
    )
}
