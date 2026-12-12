package com.qualityspend.app.feature.upcoming

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.upcomingScreen
import com.qualityspend.shared.model.UpcomingList
import kotlinx.datetime.LocalDate

/*
 * Upcoming expenses on Android (design/upcoming-expenses/plan.md §3, §4): Overview's card, the Upcoming screen and the
 * series sheet. Which parts show in each state is decided in shared `display/UpcomingViews.kt` (iOS uses the same);
 * Android adds only Sync now, the open "Not recurring" group and snackbars.
 */

typealias UpcomingRowModel = com.qualityspend.shared.display.UpcomingRowModel
typealias UpcomingCardModel = com.qualityspend.shared.display.UpcomingCardModel
typealias UpcomingSectionModel = com.qualityspend.shared.display.UpcomingSectionModel
typealias DismissedRowModel = com.qualityspend.shared.display.DismissedRowModel
typealias UpcomingScreenModel = com.qualityspend.shared.display.UpcomingScreenModel
typealias UpcomingSheetUiState = com.qualityspend.shared.display.UpcomingSheetView

@Immutable
data class UpcomingUiState(
    /** What the list shows (shared `upcomingScreen`). */
    val content: UpcomingScreenModel = UpcomingScreenModel(loading = true),
    val dismissedOpen: Boolean = false,
    val syncing: Boolean = false,
    /** Sync now's result. Not recurring / Bring back messages come from [UpcomingSeriesController.message]. */
    val message: UiMessage? = null,
)

sealed interface UpcomingAction {
    data object Sync : UpcomingAction
    data object Retry : UpcomingAction
    /** The screen resumed: refetch when the list is from another day (§2.6). */
    data object Resumed : UpcomingAction
    data object ToggleDismissed : UpcomingAction
    data class OpenSeries(val id: String) : UpcomingAction
    data class BringBack(val id: String) : UpcomingAction
    data object MessageShown : UpcomingAction
}

/** Pure mapper: the repository's list → the screen. */
fun upcomingUiState(
    source: Loadable<UpcomingList>,
    localToday: LocalDate,
    dismissedOpen: Boolean = false,
    syncing: Boolean = false,
    message: UiMessage? = null,
) = UpcomingUiState(upcomingScreen(source, localToday), dismissedOpen, syncing, message)

/** The undo token "Not recurring" puts in its snackbar. */
data class UpcomingUndo(val id: String)
