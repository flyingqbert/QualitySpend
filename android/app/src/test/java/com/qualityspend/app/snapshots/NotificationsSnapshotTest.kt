package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.notifications.NotificationsSheet
import com.qualityspend.app.feature.notifications.NotificationsUiState
import com.qualityspend.app.feature.notifications.notificationsUiState
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.NotificationChannelId
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.model.QuietEdge
import org.junit.Rule
import org.junit.Test

/** Accounts › Notifications sheet (design/push-notifications/settings-sheet.md §Snapshots), each light, dark and 150%. */
class NotificationsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val owner = NotificationSettingsRules.defaults(isOwner = true, mutesMonth = "2026-11")
    private val member = NotificationSettingsRules.defaults(isOwner = false, mutesMonth = "2026-11")
    private val granted = NotificationPermission.Granted

    private fun all(name: String, state: () -> NotificationsUiState) {
        for (look in Look.entries) {
            paparazzi.snap(name, look) { SheetFrame { NotificationsSheet(state(), {}, {}, asSheet = false) } }
        }
    }

    @Test fun ownerDefaults() = all("notifications_owner_defaults") { notificationsUiState(Loadable(owner), granted, is24Hour = false) }

    /** 150% on a taller phone, so the stacked Starts / Ends rows (value under the title) are in the picture. */
    @Test fun ownerDefaultsLargeFontWhole() = paparazzi.snap("notifications_owner_defaults_whole", Look.LargeFont, Phone.copy(screenHeight = 3200)) {
        SheetFrame { NotificationsSheet(notificationsUiState(Loadable(owner), NotificationPermission(PermissionStatus.Blocked), is24Hour = false), {}, {}, asSheet = false) }
    }

    @Test fun member() = all("notifications_member") { notificationsUiState(Loadable(member), granted, is24Hour = false) }

    @Test fun everythingOn() = all("notifications_everything_on") {
        notificationsUiState(Loadable(owner.copy(reviewDigestEnabled = true)), granted, is24Hour = false)
    }

    @Test fun quietHoursOff() = all("notifications_quiet_off") {
        notificationsUiState(Loadable(owner.copy(quietHoursEnabled = false)), granted, is24Hour = false)
    }

    @Test fun timeList() = all("notifications_time_list") {
        notificationsUiState(Loadable(owner), granted, is24Hour = false, timeEdge = QuietEdge.Start)
    }

    @Test fun permissionBanner() = all("notifications_permission_not_asked") {
        notificationsUiState(Loadable(owner), NotificationPermission(PermissionStatus.NotAsked), is24Hour = false)
    }

    /** Blocked app-wide: "Open settings". */
    @Test fun permissionBlocked() = all("notifications_permission_blocked") {
        notificationsUiState(Loadable(owner), NotificationPermission(PermissionStatus.Blocked), is24Hour = false)
    }

    /** One channel off in the phone's settings: its row opens that channel's page; Bank's partial note. */
    @Test fun channelOff() = all("notifications_channel_off") {
        notificationsUiState(
            Loadable(owner), NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.OverBudget, NotificationChannelId.BankSoon)), is24Hour = false,
        )
    }

    @Test fun loading() = all("notifications_loading") { notificationsUiState(Loadable(loading = true), granted, is24Hour = false) }

    @Test fun loadError() = all("notifications_error") { notificationsUiState(Loadable(error = AppError.Offline), granted, is24Hour = false) }
}
