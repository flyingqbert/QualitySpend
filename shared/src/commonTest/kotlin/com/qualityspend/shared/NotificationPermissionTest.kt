package com.qualityspend.shared

import com.qualityspend.shared.model.IosAuthorization
import com.qualityspend.shared.model.NotificationChannelId
import com.qualityspend.shared.model.NotificationPermission
import com.qualityspend.shared.model.PermissionInputs
import com.qualityspend.shared.model.PermissionStatus
import com.qualityspend.shared.prefs.MemoryNotificationPermissionStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** settings.md §3.2's table, rows 1–16. */
class NotificationPermissionTest {
    private fun android(
        sdk: Int = 34, granted: Boolean = true, rationale: Boolean = false, requested: Boolean = false,
        app: Boolean = true, channels: Set<String> = emptySet(),
    ) = NotificationPermission.from(PermissionInputs.Android(sdk, granted, rationale, requested, app, channels))

    private fun ios(status: IosAuthorization, alerts: Boolean = true) = NotificationPermission.from(PermissionInputs.Ios(status, alerts)).status

    @Test fun `android 12 and below`() {
        assertEquals(PermissionStatus.Granted, android(sdk = 32, granted = false).status) // 1: granted at install
        assertEquals(PermissionStatus.Blocked, android(sdk = 32, granted = false, app = false).status) // 2
    }

    @Test fun `android 13 and up`() {
        assertEquals(PermissionStatus.Granted, android().status) // 3
        assertEquals(PermissionStatus.Blocked, android(app = false).status) // 4
        assertEquals(PermissionStatus.NotAsked, android(granted = false, app = false).status) // 5
        assertEquals(PermissionStatus.CanAskAgain, android(granted = false, requested = true, rationale = true, app = false).status) // 6
        assertEquals(PermissionStatus.Blocked, android(granted = false, requested = true, app = false).status) // 7
    }

    @Test fun `blocked channels`() {
        assertEquals(NotificationPermission(PermissionStatus.Granted, setOf(NotificationChannelId.OverBudget)), android(channels = setOf("over_budget"))) // 8
        assertEquals(setOf(NotificationChannelId.BankSoon), android(channels = setOf("bank_soon", "unknown")).blockedChannels) // 9
        assertEquals(NotificationPermission(PermissionStatus.Blocked), android(app = false, channels = setOf("over_budget", "review"))) // 10
    }

    @Test fun ios() {
        assertEquals(PermissionStatus.NotAsked, ios(IosAuthorization.NotDetermined)) // 11
        assertEquals(PermissionStatus.Blocked, ios(IosAuthorization.Denied)) // 12
        assertEquals(PermissionStatus.Granted, ios(IosAuthorization.Authorized)) // 13
        assertEquals(PermissionStatus.Quiet, ios(IosAuthorization.Authorized, alerts = false)) // 14
        assertEquals(PermissionStatus.Quiet, ios(IosAuthorization.Provisional)) // 15
        assertEquals(PermissionStatus.Granted, ios(IosAuthorization.Ephemeral)) // 16
    }

    @Test fun `can show and asks on switch on`() {
        assertTrue(android().canShow)
        assertTrue(NotificationPermission(PermissionStatus.Quiet).canShow)
        assertFalse(android(granted = false).canShow)
        assertTrue(android(granted = false).shouldAskOnSwitchOn)
        assertFalse(android(granted = false, requested = true, rationale = true).shouldAskOnSwitchOn)
    }

    @Test fun `memory store remembers the ask`() = runTest {
        val store = MemoryNotificationPermissionStore()
        assertFalse(store.requestedOnce.first())
        store.setRequestedOnce()
        assertTrue(store.requestedOnce.first())
    }
}
