package com.qualityspend.shared.display

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.NotificationChannelId
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.NotificationSettings
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.model.NotificationSwitch
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.model.QuietEdge

/** What the permission banner's button does. */
enum class PermissionBannerAction {
    /** Show the system dialog (Android `POST_NOTIFICATIONS`, iOS `requestAuthorization`). */
    Request,
    /** Open the app's notification settings page. */
    OpenSettings,
}

/** The neutral banner above the cards when this device can't (fully) show notifications (settings.md §3.2). */
data class PermissionBanner(val title: String, val body: String, val actionLabel: String, val action: PermissionBannerAction)

/** One event row in the sheet's first card. */
sealed interface NotificationEventRow {
    val switch: NotificationSwitch
    val title: String

    /** A switch: [accessibilityLabel] is the spoken name ("Over budget alerts"); TalkBack adds the state and [description]. */
    data class Toggle(
        override val switch: NotificationSwitch,
        override val title: String,
        val description: String,
        val checked: Boolean,
        val accessibilityLabel: String,
    ) : NotificationEventRow

    /**
     * Android: the app is allowed but this event's channel is off in the phone's settings. A navigation row (subtitle,
     * trailing [trailing]) that opens [channel]'s system page.
     */
    data class ChannelOff(
        override val switch: NotificationSwitch,
        override val title: String,
        val subtitle: String,
        val trailing: String,
        val channel: NotificationChannelId,
        val accessibilityLabel: String,
        val actionLabel: String,
    ) : NotificationEventRow
}

/** Starts / Ends: a value row that swaps the sheet to the time list. */
data class QuietTimeRow(val edge: QuietEdge, val title: String, val value: String, val accessibilityLabel: String, val actionLabel: String)

/** The quiet-hours card: its switch and, while it's on, the two times. */
data class QuietHoursCard(
    val title: String,
    val description: String,
    val checked: Boolean,
    val accessibilityLabel: String,
    val times: List<QuietTimeRow>,
)

/** The sheet's main content. */
data class NotificationsContent(val banner: PermissionBanner?, val events: List<NotificationEventRow>, val quietHours: QuietHoursCard)

/**
 * The Accounts › Notifications sheet in one state (settings-sheet.md): [loading] (nothing cached: a skeleton), [error]
 * (nothing cached: `ErrorState`, title [NotificationSettingsDisplay.LOAD_ERROR_TITLE]), else [content], with
 * [staleError] above it when a refresh failed (`InlineErrorBanner`).
 */
data class NotificationsSheetView(
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val content: NotificationsContent? = null,
)

/** The time list that replaces the sheet's content (settings.md §2.5): [title], back to the main content, 48 options. */
data class QuietTimeList(val edge: QuietEdge, val title: String, val backLabel: String, val options: List<PickerOption<String>>, val selectedIndex: Int)

/**
 * Every word and state of the notifications settings UI (design/push-notifications/settings-sheet.md and settings.md
 * §4), shared by Android and iOS. Platform code collects the raw inputs (settings, [NotificationPermission]) and renders.
 */
object NotificationSettingsDisplay {
    const val ENTRY_TITLE = "Notifications"
    const val OFF = "Off"
    const val SHEET_TITLE = "Notifications"
    const val LOAD_ERROR_TITLE = "Couldn't load notifications"
    const val TRY_AGAIN = "Try again"
    const val OWNER_ONLY = "Only the family owner gets bank alerts."
    const val CHANNEL_OFF = "Off in this phone's settings"
    const val OPEN_SETTINGS = "Open settings"
    const val CHANGE = "Change"
    const val BACK = "Back"
    const val QUIET_START_TITLE = "Quiet hours start"
    const val QUIET_END_TITLE = "Quiet hours end"
    const val QUIET_END_THEN = "Quiet hours end then"
    const val QUIET_START_THEN = "Quiet hours start then"

    fun title(switch: NotificationSwitch): String = when (switch) {
        NotificationSwitch.OverBudget -> "Over budget"
        NotificationSwitch.Reauth -> "Bank needs re-auth"
        NotificationSwitch.CreditLimit -> "Near credit limit"
        NotificationSwitch.LowBalance -> "Low balance"
        NotificationSwitch.Upcoming -> "Upcoming charges"
        NotificationSwitch.ReviewDigest -> "Purchases to review"
        NotificationSwitch.QuietHours -> "Quiet hours"
    }

    fun description(switch: NotificationSwitch): String = when (switch) {
        NotificationSwitch.OverBudget -> "When a category goes over its budget this month."
        NotificationSwitch.Reauth -> "When a bank stops syncing until you sign in again."
        NotificationSwitch.CreditLimit -> "When a card passes the alert level in its settings."
        NotificationSwitch.LowBalance -> "When checking or savings drops below its alert level."
        NotificationSwitch.Upcoming -> "A reminder before a recurring charge is due."
        NotificationSwitch.ReviewDigest -> "A daily note when new purchases are waiting."
        NotificationSwitch.QuietHours -> "Alerts wait until quiet hours end."
    }

    /** The spoken name where the visible label is short (settings.md §5). */
    fun spokenName(switch: NotificationSwitch): String = when (switch) {
        NotificationSwitch.OverBudget -> "Over budget alerts"
        NotificationSwitch.Reauth -> "Bank needs re-auth alerts"
        NotificationSwitch.CreditLimit -> "Near credit limit alerts"
        NotificationSwitch.LowBalance -> "Low balance alerts"
        NotificationSwitch.Upcoming -> "Upcoming charge reminders"
        NotificationSwitch.ReviewDigest -> "Daily review reminder"
        NotificationSwitch.QuietHours -> "Quiet hours"
    }

    fun edgeTitle(edge: QuietEdge): String = if (edge == QuietEdge.Start) "Starts" else "Ends"
    fun listTitle(edge: QuietEdge): String = if (edge == QuietEdge.Start) QUIET_START_TITLE else QUIET_END_TITLE

    /** "22:00" → "10:00 PM", or "22:00" when the phone uses 24-hour time. */
    fun timeLabel(time: String, is24Hour: Boolean): String {
        val (h, m) = time.split(":").let { it[0].toInt() to it[1] }
        if (is24Hour) return "${if (h < 10) "0$h" else "$h"}:$m"
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$h12:$m ${if (h < 12) "AM" else "PM"}"
    }

    /** settings.md §3.2: no banner when granted (an Android channel off shows on its row instead). */
    fun banner(permission: NotificationPermission): PermissionBanner? = when (permission.status) {
        PermissionStatus.Granted -> null
        PermissionStatus.NotAsked, PermissionStatus.CanAskAgain -> PermissionBanner(
            "Turn on notifications", "QualitySpend needs your OK to send the alerts below.", "Turn on", PermissionBannerAction.Request,
        )
        PermissionStatus.Blocked -> PermissionBanner(
            "Notifications are off", "Turn them on in this phone's settings to get the alerts below.", OPEN_SETTINGS, PermissionBannerAction.OpenSettings,
        )
        PermissionStatus.Quiet -> PermissionBanner(
            "Alerts arrive quietly", "They go to Notification Center without a sound or banner.", "Turn on alerts", PermissionBannerAction.Request,
        )
    }

    /** The sheet's main content. A member's re-auth row is left out (`reauthEnabled` is null for them; §3.3). */
    fun content(settings: NotificationSettings, permission: NotificationPermission, is24Hour: Boolean): NotificationsContent {
        val blocked = permission.blockedChannels
        val events = NotificationSwitch.events.mapNotNull { sw ->
            val on = sw.read(settings) ?: return@mapNotNull null
            val off = sw.channels.filter { it in blocked }
            when {
                off.isNotEmpty() && off.size == sw.channels.size -> NotificationEventRow.ChannelOff(
                    sw, title(sw), CHANNEL_OFF, OFF, off.first(),
                    accessibilityLabel = "${spokenName(sw)}, ${CHANNEL_OFF.lowercase()}", actionLabel = OPEN_SETTINGS,
                )
                // Bank: one of its two channels is off. The switch stays; the description says which.
                off.isNotEmpty() -> NotificationEventRow.Toggle(
                    sw, title(sw), "\"${NotificationCopy.channelNames[off.first().id]}\" is off in this phone's settings.", on, spokenName(sw),
                )
                else -> NotificationEventRow.Toggle(sw, title(sw), description(sw), on, spokenName(sw))
            }
        }
        val quiet = NotificationSwitch.QuietHours
        val times = if (!settings.quietHoursEnabled) emptyList() else QuietEdge.entries.map { e ->
            val value = timeLabel(e.read(settings), is24Hour)
            QuietTimeRow(e, edgeTitle(e), value, "${edgeTitle(e)}, $value", CHANGE)
        }
        return NotificationsContent(
            banner(permission), events,
            QuietHoursCard(title(quiet), description(quiet), settings.quietHoursEnabled, spokenName(quiet), times),
        )
    }

    fun sheet(settings: Loadable<NotificationSettings>, permission: NotificationPermission, is24Hour: Boolean): NotificationsSheetView {
        val value = settings.value ?: return when {
            settings.error != null && !settings.loading -> NotificationsSheetView(error = settings.error.readMessage)
            else -> NotificationsSheetView(loading = true)
        }
        return NotificationsSheetView(staleError = settings.error?.readMessage, content = content(value, permission, is24Hour))
    }

    /**
     * The 48 half-hour times for [edge], the current one selected. The other edge's time is disabled with why ("Quiet
     * hours end then"): quiet hours can't start and end at the same time. [QuietTimeList.selectedIndex]: scroll there.
     */
    fun timeList(settings: NotificationSettings, edge: QuietEdge, is24Hour: Boolean): QuietTimeList {
        val current = edge.read(settings)
        val other = edge.other.read(settings)
        val why = if (edge == QuietEdge.Start) QUIET_END_THEN else QUIET_START_THEN
        val options = NotificationSettingsRules.halfHourTimes.map { t ->
            PickerOption(t, timeLabel(t, is24Hour), selected = t == current, subtitle = if (t == other) why else null, enabled = t != other)
        }
        return QuietTimeList(edge, listTitle(edge), BACK, options, NotificationSettingsRules.halfHourTimes.indexOf(current).coerceAtLeast(0))
    }

    /**
     * The Accounts row's trailing (settings.md §2.1): "Off" only when this device can't show any of them (permission not
     * granted, app blocked, or every event off here or in the phone's settings); otherwise none. Settings not loaded yet:
     * decided by the permission alone.
     */
    fun entryTrailing(settings: NotificationSettings?, permission: NotificationPermission?): String? {
        if (permission != null && !permission.canShow) return OFF
        if (settings == null) return null
        val blocked = permission?.blockedChannels.orEmpty()
        val anyReaches = NotificationSwitch.events.any { sw -> sw.read(settings) == true && sw.channels.any { it !in blocked } }
        return if (anyReaches) null else OFF
    }
}
