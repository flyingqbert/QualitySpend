package com.qualityspend.app.feature.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.core.push.NotificationDeviceRead
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.QuietEdge
import com.qualityspend.shared.prefs.NotificationPermissionStore
import com.qualityspend.shared.repo.NotificationSettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The notifications sheet, hosted by Accounts (its row's trailing `Off` reads the same state). Settings come from the
 * shared [NotificationSettingsRepository] (optimistic, per-key rollback); the permission from what the Route reads on
 * resume plus [permissionStore]'s `requestedOnce`, which the host's `rememberNotificationPermissionRequest` writes just
 * before the system request launches.
 */
class NotificationsViewModel(
    private val repo: NotificationSettingsRepository,
    private val permissionStore: NotificationPermissionStore,
) : ViewModel() {
    private data class Local(val open: Boolean = false, val timeEdge: QuietEdge? = null, val ask: Boolean = false, val message: UiMessage? = null)

    private val local = MutableStateFlow(Local())
    private val device = MutableStateFlow<NotificationDeviceRead?>(null)

    private val permission: StateFlow<NotificationPermission?> = combine(device, permissionStore.requestedOnce) { d, asked ->
        d?.let { NotificationPermission.from(it.inputs(asked)) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<NotificationsUiState> = combine(repo.settings, permission, device, local) { s, p, d, l ->
        notificationsUiState(s, p, d?.is24Hour ?: false, open = l.open, timeEdge = l.timeEdge, askPermission = l.ask, message = l.message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotificationsUiState())

    fun onAction(action: NotificationsAction) {
        when (action) {
            NotificationsAction.Open -> {
                local.update { it.copy(open = true, timeEdge = null) }
                viewModelScope.launch { repo.refreshIfStale() }
            }
            NotificationsAction.Close -> local.update { it.copy(open = false, timeEdge = null) }
            NotificationsAction.Retry -> viewModelScope.launch { repo.refresh() }
            NotificationsAction.Resumed -> viewModelScope.launch { repo.refreshIfStale() }
            is NotificationsAction.SetEnabled -> {
                // Turning one on before the OS was ever asked: the switch saves, then the system dialog shows.
                if (action.on && permission.value?.shouldAskOnSwitchOn == true) requestPermission()
                viewModelScope.launch { repo.setEnabled(action.switch, action.on).report() }
            }
            is NotificationsAction.OpenTime -> local.update { it.copy(timeEdge = action.edge) }
            NotificationsAction.BackToMain -> local.update { it.copy(timeEdge = null) }
            is NotificationsAction.PickTime -> {
                val edge = local.value.timeEdge ?: return
                local.update { it.copy(timeEdge = null) }
                viewModelScope.launch { repo.setQuietTime(edge, action.time).report() }
            }
            NotificationsAction.RequestPermission -> requestPermission()
            NotificationsAction.PermissionAsked -> local.update { it.copy(ask = false) }
            NotificationsAction.SwitchTurnedOnElsewhere -> if (permission.value?.shouldAskOnSwitchOn == true) requestPermission()
            is NotificationsAction.DeviceRead -> device.value = action.read
            NotificationsAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun requestPermission() {
        if (!NotificationDeviceRead.hasRuntimePermission) return
        // The host's rememberNotificationPermissionRequest writes requestedOnce before the prompt launches.
        local.update { it.copy(ask = true) }
    }

    /** Saves report `.message` (the repository already rolled back). */
    private fun ApiResult<Unit>.report() {
        if (this is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(error)) }
    }
}
