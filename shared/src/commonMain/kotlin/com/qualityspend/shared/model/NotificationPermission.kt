package com.qualityspend.shared.model

/**
 * Android's notification channels (design/push-notifications/events.md §4.4), by [id]. iOS has none: its
 * [NotificationPermission.blockedChannels] is always empty.
 */
enum class NotificationChannelId(val id: String) {
    OverBudget("over_budget"),
    BankStopped("bank_stopped"),
    BankSoon("bank_soon"),
    Upcoming("upcoming"),
    Review("review"),
    CreditLimit("credit_limit"),
    LowBalance("low_balance"),
    ;

    companion object {
        fun of(id: String): NotificationChannelId? = entries.firstOrNull { it.id == id }
    }
}

/** This device's notification permission, one state for both platforms (settings.md §3.2). */
enum class PermissionStatus {
    Granted,
    /** Never asked (Android 13+, iOS `.notDetermined`): **Turn on** shows the system dialog. */
    NotAsked,
    /** Android 13+, denied once: the system dialog can show again. */
    CanAskAgain,
    /** Denied for good or the app's notifications are off: only the phone's settings can turn them on. */
    Blocked,
    /** iOS `.provisional` or Deliver Quietly: allowed, but no sound or banner. */
    Quiet,
}

/** The iOS `UNAuthorizationStatus` values, as the app reads them. */
enum class IosAuthorization { NotDetermined, Denied, Authorized, Provisional, Ephemeral }

/** What each platform reads from the OS; [NotificationPermission.from] decides the state. */
sealed interface PermissionInputs {
    /**
     * [runtimeGranted]: `POST_NOTIFICATIONS` granted (ignored below 33, where it's granted at install).
     * [shouldShowRationale]: `shouldShowRequestPermissionRationale`. [requestedOnce]: `NotificationPermissionStore`.
     * [appNotificationsEnabled]: `NotificationManagerCompat.areNotificationsEnabled()`. [blockedChannels]: channel ids
     * at `IMPORTANCE_NONE`.
     */
    data class Android(
        val sdkInt: Int,
        val runtimeGranted: Boolean,
        val shouldShowRationale: Boolean,
        val requestedOnce: Boolean,
        val appNotificationsEnabled: Boolean,
        val blockedChannels: Set<String> = emptySet(),
    ) : PermissionInputs

    /** [alertsEnabled]: `alertSetting == .enabled` (false for Deliver Quietly). */
    data class Ios(val status: IosAuthorization, val alertsEnabled: Boolean) : PermissionInputs
}

/**
 * [status] plus the Android channels the person turned off in the phone's settings ([blockedChannels]; only while the
 * app itself is allowed: app-level [PermissionStatus.Blocked] wins and lists none).
 */
data class NotificationPermission(val status: PermissionStatus, val blockedChannels: Set<NotificationChannelId> = emptySet()) {
    /** This device can show notifications (it may still drop single channels). */
    val canShow: Boolean get() = status == PermissionStatus.Granted || status == PermissionStatus.Quiet

    /** Turning a switch on asks the OS first (settings.md §3.2 "When the app asks", case 2). */
    val shouldAskOnSwitchOn: Boolean get() = status == PermissionStatus.NotAsked

    companion object {
        /** Android 13: the first release with the `POST_NOTIFICATIONS` runtime permission. */
        const val RUNTIME_PERMISSION_SDK = 33

        val Granted = NotificationPermission(PermissionStatus.Granted)

        /**
         * The permission state machine (settings.md §3.2, test table rows 1–16; design/onboarding/plan.md §2.2.1, which
         * Getting started's last page reads). Android's Blocked comes from the platform signal (no rationale after a
         * request), not from `requestedOnce` alone; below Android 13 there's no prompt (Granted, or Blocked when off).
         */
        fun from(inputs: PermissionInputs): NotificationPermission = when (inputs) {
            is PermissionInputs.Android -> with(inputs) {
                when {
                    sdkInt >= RUNTIME_PERMISSION_SDK && !runtimeGranted -> NotificationPermission(
                        when {
                            !requestedOnce -> PermissionStatus.NotAsked
                            shouldShowRationale -> PermissionStatus.CanAskAgain
                            else -> PermissionStatus.Blocked
                        },
                    )
                    !appNotificationsEnabled -> NotificationPermission(PermissionStatus.Blocked)
                    else -> NotificationPermission(PermissionStatus.Granted, blockedChannels.mapNotNull { NotificationChannelId.of(it) }.toSet())
                }
            }
            is PermissionInputs.Ios -> NotificationPermission(
                when (inputs.status) {
                    IosAuthorization.NotDetermined -> PermissionStatus.NotAsked
                    IosAuthorization.Denied -> PermissionStatus.Blocked
                    IosAuthorization.Provisional -> PermissionStatus.Quiet
                    IosAuthorization.Ephemeral -> PermissionStatus.Granted
                    IosAuthorization.Authorized -> if (inputs.alertsEnabled) PermissionStatus.Granted else PermissionStatus.Quiet
                },
            )
        }
    }
}
