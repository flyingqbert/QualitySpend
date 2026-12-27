package com.qualityspend.app.feature.notifications

import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.shared.display.NotificationsSheetView
import com.qualityspend.shared.display.QuietTimeList
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.QuietEdge

/**
 * The Accounts › Notifications sheet (design/push-notifications/settings-sheet.md) and the Accounts row's trailing.
 * [timeList] non-null: the sheet's content is swapped to that time list (never a second sheet).
 * [askPermission]: a one-shot; the Route launches the system request and sends [NotificationsAction.PermissionAsked].
 */
data class NotificationsUiState(
    val open: Boolean = false,
    val view: NotificationsSheetView = NotificationsSheetView(loading = true),
    val timeList: QuietTimeList? = null,
    val entryTrailing: String? = null,
    val askPermission: Boolean = false,
    val message: UiMessage? = null,
)

sealed interface NotificationsAction {
    data object Open : NotificationsAction
    data object Close : NotificationsAction
    data object Retry : NotificationsAction
    /** Accounts (and the sheet) came back to the front: refetch if stale. */
    data object Resumed : NotificationsAction
    data class SetEnabled(val switch: NotificationSwitch, val on: Boolean) : NotificationsAction
    data class OpenTime(val edge: QuietEdge) : NotificationsAction
    data object BackToMain : NotificationsAction
    data class PickTime(val time: String) : NotificationsAction
    /** The banner's Turn on: show the system dialog. */
    data object RequestPermission : NotificationsAction
    data object PermissionAsked : NotificationsAction
    /**
     * A switch turned on somewhere else (a balance alert list's Turn on, which saves through the same repository): ask
     * for the OS permission if it was never asked, like a switch turned on here.
     */
    data object SwitchTurnedOnElsewhere : NotificationsAction
    data class DeviceRead(val read: com.qualityspend.app.core.push.NotificationDeviceRead) : NotificationsAction
    data object MessageShown : NotificationsAction
}

/** Pure mapper: previews and Paparazzi build the exact state from it. [timeEdge]: the time list showing, if any. */
fun notificationsUiState(
    settings: Loadable<NotificationSettings>,
    permission: NotificationPermission?,
    is24Hour: Boolean,
    open: Boolean = true,
    timeEdge: QuietEdge? = null,
    askPermission: Boolean = false,
    message: UiMessage? = null,
): NotificationsUiState {
    // Before the first read (a frame at most) the sheet shows no banner rather than a wrong one.
    val shown = permission ?: NotificationPermission.Granted
    val value = settings.value
    return NotificationsUiState(
        open = open,
        view = NotificationSettingsDisplay.sheet(settings, shown, is24Hour),
        timeList = if (timeEdge != null && value != null) NotificationSettingsDisplay.timeList(value, timeEdge, is24Hour) else null,
        entryTrailing = NotificationSettingsDisplay.entryTrailing(value, permission),
        askPermission = askPermission,
        message = message,
    )
}
