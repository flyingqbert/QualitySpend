package com.qualityspend.shared.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Per device (design/push-notifications/settings.md §2.7): whether this install has asked the OS for notification
 * permission ([requestedOnce]), the one bit `NotificationPermission.from` needs on Android to tell "never asked" from
 * "denied for good". Set (and written) **just before** the system request launches. Sign-out keeps it (the OS
 * permission survives sign-out); excluded from backup and device transfer, so a reinstall starts at false.
 * Android: `AppPreferences` (DataStore boolean under [PREF_KEY]); iOS: `UserDefaults`, same key.
 * [MemoryNotificationPermissionStore] for tests and previews.
 */
interface NotificationPermissionStore {
    val requestedOnce: Flow<Boolean>
    suspend fun setRequestedOnce()

    companion object {
        const val PREF_KEY = "notification_permission_requested"
    }
}

/** In-memory [NotificationPermissionStore] (tests, previews). */
class MemoryNotificationPermissionStore(initial: Boolean = false) : NotificationPermissionStore {
    override val requestedOnce = MutableStateFlow(initial)
    override suspend fun setRequestedOnce() { requestedOnce.value = true }
}
