package com.qualityspend.app.feature.devoptions

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.core.settings.DevOptionsStore
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.DevOptionsUnlock
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.RulesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [optedIn]: this device turned Developer options on (production builds; debug builds always show them). [billsGuide]:
 * How to use Bills is open over the screen (a replay: nothing is marked seen). [closed]: the switch was turned off, so
 * the screen goes back to Accounts (once).
 */
@Immutable
data class DevOptionsUiState(
    val optedIn: Boolean = false,
    val billsGuide: Boolean = false,
    val devReset: DevResetForm? = null,
    val message: UiMessage? = null,
    val closed: Boolean = false,
)

sealed interface DevOptionsAction {
    /** A tap on Accounts' version line at [atMillis] (monotonic), production builds only. */
    data class VersionTapped(val atMillis: Long) : DevOptionsAction
    /** Accounts went away: the count starts again. */
    data object ResetTaps : DevOptionsAction
    data object ShowBillsGuide : DevOptionsAction
    data object CloseBillsGuide : DevOptionsAction
    /** The screen's Show developer options switch (production builds). Off hides the screen again. */
    data class SetShown(val on: Boolean) : DevOptionsAction
    data object ClosedHandled : DevOptionsAction
    /** Debug builds: "Remove all transactions" and its sheet. */
    data object OpenDevReset : DevOptionsAction
    data object CloseDevReset : DevOptionsAction
    data class EditDevReset(val form: DevResetForm) : DevOptionsAction
    data object ConfirmDevReset : DevOptionsAction
    data object MessageShown : DevOptionsAction
}

/**
 * Accounts › Developer options (design/onboarding/plan.md §9) and its 7-tap opt-in on Accounts' version line (shared
 * [DevOptionsUnlock]). Nothing here changes what the person has seen: the walkthroughs open as replays.
 */
class DevOptionsViewModel(
    private val connections: ConnectionsRepository,
    private val rules: RulesRepository,
    private val store: DevOptionsStore,
) : ViewModel() {
    private val local = MutableStateFlow(DevOptionsUiState())
    private var unlock = DevOptionsUnlock()

    val state: StateFlow<DevOptionsUiState> = combine(local, store.devOptionsOn) { l, on -> l.copy(optedIn = on) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DevOptionsUiState())

    fun onAction(action: DevOptionsAction) {
        when (action) {
            is DevOptionsAction.VersionTapped -> viewModelScope.launch {
                val tap = unlock.tap(action.atMillis, alreadyOn = store.devOptionsOn.first())
                unlock = tap.next
                if (tap.turnOn) store.setDevOptionsOn(true)
                tap.snackbar?.let { text -> local.update { it.copy(message = UiMessage(UiText.Plain(text))) } }
            }
            DevOptionsAction.ResetTaps -> unlock = DevOptionsUnlock()
            DevOptionsAction.ShowBillsGuide -> local.update { it.copy(billsGuide = true) }
            DevOptionsAction.CloseBillsGuide -> local.update { it.copy(billsGuide = false) }
            is DevOptionsAction.SetShown -> viewModelScope.launch {
                store.setDevOptionsOn(action.on)
                if (!action.on) local.update { it.copy(closed = true) }
            }
            DevOptionsAction.ClosedHandled -> local.update { it.copy(closed = false) }
            DevOptionsAction.OpenDevReset -> local.update { it.copy(devReset = DevResetForm()) }
            DevOptionsAction.CloseDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = null) }
            is DevOptionsAction.EditDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = action.form) }
            DevOptionsAction.ConfirmDevReset -> devReset()
            DevOptionsAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun devReset() {
        val form = local.value.devReset ?: return
        if (form.running) return
        local.update { it.copy(devReset = form.copy(running = true)) }
        viewModelScope.launch {
            val r = connections.devResetAndResync(form.removeRules, form.removeLabels)
            if (r is ApiResult.Ok && form.removeRules) rules.refresh()
            local.update {
                when (r) {
                    is ApiResult.Err -> it.copy(devReset = form, message = UiMessage.error(r.error.message))
                    is ApiResult.Ok -> it.copy(
                        devReset = null,
                        message = UiMessage(
                            r.value.run {
                                if (failedConnections > 0) UiText.Plural(R.plurals.accounts_dev_reset_failed, failedConnections, listOf(removed, added, failedConnections))
                                else UiText.res(R.string.accounts_dev_reset_done, removed, added)
                            },
                        ),
                    )
                }
            }
        }
    }
}
