package com.qualityspend.app.feature.upcoming

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Upcoming (pushed from Overview's card "See all"): every series by section, the hidden merchants, and the series sheet.
 * The list is the repository's (the same one Overview's card shows); [ticker] gives the device's date, so a list from
 * yesterday shows absolute dates and no totals until a refetch succeeds. Pull-to-refresh = Sync now, then a refetch.
 */
class UpcomingViewModel(
    private val upcoming: UpcomingRepository,
    private val connections: ConnectionsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    ticker: LocalDateTicker,
) : ViewModel() {
    private data class Local(val dismissedOpen: Boolean = false, val syncing: Boolean = false, val message: UiMessage? = null)

    private val local = MutableStateFlow(Local())
    private val today = ticker.dates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The series sheet, Not recurring, Undo and Bring back. */
    val series = UpcomingSeriesController(upcoming, viewModelScope)

    val state: StateFlow<UpcomingUiState> = combine(upcoming.list, today, local) { list, day, l ->
        day?.let { upcomingUiState(list, it, l.dismissedOpen, l.syncing, l.message) } ?: UpcomingUiState()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UpcomingUiState())

    val sheet: StateFlow<UpcomingSheetUiState?> = series.sheet(
        today.filterNotNull(),
        categories::nameOf, labels::nameOf, categories.categories, labels.labels,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { upcoming.refreshIfStale() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
    }

    fun onAction(action: UpcomingAction) {
        when (action) {
            UpcomingAction.Sync -> sync()
            UpcomingAction.Retry -> viewModelScope.launch { upcoming.refresh() }
            UpcomingAction.Resumed -> viewModelScope.launch { upcoming.refreshIfStale() }
            UpcomingAction.ToggleDismissed -> local.update { it.copy(dismissedOpen = !it.dismissedOpen) }
            is UpcomingAction.OpenSeries -> series.open(action.id)
            is UpcomingAction.BringBack -> series.bringBack(action.id)
            UpcomingAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun sync() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            upcoming.refresh()
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }
}
