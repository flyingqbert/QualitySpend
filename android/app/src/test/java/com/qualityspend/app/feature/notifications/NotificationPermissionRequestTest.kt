package com.qualityspend.app.feature.notifications

import com.qualityspend.shared.prefs.NotificationPermissionStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import org.junit.Test

/** requestedOnce is on disk before the system prompt launches (Accounts › Notifications and Getting started). */
class NotificationPermissionRequestTest {
    private val events = mutableListOf<String>()
    private val store = object : NotificationPermissionStore {
        override val requestedOnce = MutableStateFlow(false)
        override suspend fun setRequestedOnce() { events += "saved"; requestedOnce.value = true }
    }

    @Test fun `writes requestedOnce, then launches`() = runBlocking {
        requestNotificationPermission(store, runtime = true) { events += "launched" }
        assertEquals(listOf("saved", "launched"), events)
    }

    @Test fun `below Android 13 there's nothing to remember`() = runBlocking {
        requestNotificationPermission(store, runtime = false) { events += "no prompt" }
        assertEquals(listOf("no prompt"), events)
    }
}
