package com.qualityspend.app.feature.yearreview

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.OverviewRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Year in review: what each month of one calendar year spent. Opens on Overview's year; the arrows move between years. */
@OptIn(ExperimentalCoroutinesApi::class)
class YearInReviewViewModel(
    savedStateHandle: SavedStateHandle,
    private val overview: OverviewRepository,
    private val connections: ConnectionsRepository,
    private val clock: AppClock,
) : ViewModel() {
    private data class Local(val syncing: Boolean = false, val message: UiMessage? = null)

    private val year = MutableStateFlow(savedStateHandle.get<Int>("year") ?: clock.today().year)
    private val local = MutableStateFlow(Local())

    /**
     * Eager: watched as long as the screen exists, so an edit made on another tab reloads the year instead of dropping it
     * (`OverviewRepository.spendingYear`). The first year with spending carries over while the next year loads.
     */
    private val shown: StateFlow<ShownYear> = year
        .flatMapLatest { y -> overview.spendingYear(y).map { ShownYear(y, it) } }
        .scan(ShownYear(year.value)) { before, now -> now.copy(firstYear = now.firstYear ?: before.firstYear) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ShownYear(year.value))

    val state: StateFlow<YearInReviewUiState> = combine(shown, local) { s, l -> yearInReviewUiState(s, clock.today(), l.syncing, l.message) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), yearInReviewUiState(shown.value, clock.today()))

    init { refresh() }

    private fun refresh() {
        viewModelScope.launch { overview.refreshSpendingYear(year.value) }
    }

    fun onAction(action: YearInReviewAction) {
        when (action) {
            YearInReviewAction.PreviousYear -> state.value.switcher.previousYear?.let(::show)
            YearInReviewAction.NextYear -> state.value.switcher.nextYear?.let(::show)
            YearInReviewAction.Sync -> sync()
            YearInReviewAction.Retry -> refresh()
            YearInReviewAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun show(y: Int) {
        year.value = y
        refresh()
    }

    private fun sync() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            overview.refreshSpendingYear(year.value)
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }
}
