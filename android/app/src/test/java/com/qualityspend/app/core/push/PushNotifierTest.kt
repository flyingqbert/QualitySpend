package com.qualityspend.app.core.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.model.PushPayload
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What Android actually posts (delivery.md §6.1): channels, tag, lock-screen version, intents and actions. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class PushNotifierTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before fun grant() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PushNotifier.createChannels(app)
    }

    private fun posted(tag: String): Notification =
        assertNotNull(shadowOf(manager).getNotification(tag, PushNotifier.ID))

    @Test fun `every shared channel with its name and importance`() {
        PushNotifier.createChannels(app) // idempotent
        val channels = manager.notificationChannels.associateBy { it.id }
        assertEquals(PushPayload.CHANNELS, channels.keys)
        assertEquals("Bank stopped syncing", channels.getValue("bank_stopped").name)
        assertEquals(NotificationCopy.channelDescriptions["upcoming"], channels.getValue("upcoming").description)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channels.getValue("bank_stopped").importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channels.getValue("review").importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channels.getValue("over_budget").importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channels.getValue("credit_limit").importance)
        assertEquals("Low balance", channels.getValue("low_balance").name)
    }

    @Test fun `an over-budget alert - private with a public version, a tap into the app and Mute as a broadcast`() {
        val payload = checkNotNull(PushPayload.parse(mapOf(
            "v" to "1", "type" to "over_budget", "nid" to "nid-1", "to" to "row-1", "channel" to "over_budget",
            "title" to "Groceries is over by $42.18", "body" to "$642.18 spent of $600.00 in December.", "publicTitle" to "Over budget",
            "categoryId" to "c1", "categoryName" to "Groceries", "month" to "2026-12",
            "action" to "Mute Groceries for this month", "actionKind" to "mute", "sentAt" to "1797000000000",
        )))
        PushNotifier(app).post(PushNotifications.fromPayload(payload))
        val n = posted("nid-1")
        assertEquals("over_budget", n.channelId)
        assertEquals(1_797_000_000_000, n.`when`)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("Over budget", n.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Groceries is over by $42.18", n.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)

        val tap = shadowOf(n.contentIntent).savedIntent
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), NotificationIntents.route(tap.extras))
        assertTrue(shadowOf(n.contentIntent).isActivityIntent)

        val action = n.actions.single()
        assertEquals("Mute Groceries for this month", action.title)
        assertTrue(shadowOf(action.actionIntent).isBroadcastIntent)
        val mute = shadowOf(action.actionIntent).savedIntent
        assertEquals(NotificationActionReceiver.ACTION_MUTE, mute.action)
        assertEquals(MuteRequest("nid-1", listOf("c1"), "2026-12", "Groceries"), NotificationIntents.muteRequest(mute.extras))
    }

    @Test fun `Mute replaces the alert with Muting, on the same tag`() {
        val req = MuteRequest("nid-2", listOf("c1", "c2"), "2026-12")
        PushNotifier(app).post(PushNotifications.fromPayload(checkNotNull(PushPayload.parse(mapOf(
            "v" to "1", "type" to "over_budget_many", "nid" to "nid-2", "to" to "row-1", "channel" to "over_budget",
            "title" to "2 categories went over budget", "body" to "Groceries and Gas.", "publicTitle" to "Over budget",
            "categoryIds" to "c1,c2", "month" to "2026-12", "action" to "Mute all for this month", "actionKind" to "mute_all", "sentAt" to "1",
        )))))
        val intent = shadowOf(posted("nid-2").actions.single().actionIntent).savedIntent
        // The receiver's first step, without WorkManager: the progress state.
        PushNotifier(app).post(PushNotifications.muting(assertNotNull(NotificationIntents.muteRequest(intent.extras))))
        val n = posted("nid-2")
        assertEquals("Muting 2 categories…", n.extras.getString(Notification.EXTRA_TITLE))
        assertNull(n.actions)
        assertEquals(0, n.flags and Notification.FLAG_AUTO_CANCEL)
        assertEquals(req, NotificationIntents.muteRequest(intent.extras))
    }

    @Test fun `Fix connection opens the app with the item, and the confirmation's Undo times out`() {
        PushNotifier(app).post(PushNotifications.fromPayload(checkNotNull(PushPayload.parse(mapOf(
            "v" to "1", "type" to "reauth", "nid" to "nid-3", "to" to "row-1", "channel" to "bank_stopped",
            "title" to "BCU needs re-auth", "body" to "Sign in to your bank again so purchases keep syncing.",
            "publicTitle" to "Bank connection", "publicBody" to "A bank needs re-auth.",
            "itemId" to "i1", "action" to "Fix connection", "actionKind" to "fix", "sentAt" to "1",
        )))))
        val fix = posted("nid-3").actions.single()
        assertTrue(shadowOf(fix.actionIntent).isActivityIntent)
        assertEquals(NotificationRoute.Accounts("i1"), NotificationIntents.route(shadowOf(fix.actionIntent).savedIntent.extras))

        val req = MuteRequest("nid-4", listOf("c1"), "2026-12", "Groceries")
        PushNotifier(app).post(PushNotifications.muteDone(req))
        val done = posted("nid-4")
        assertEquals(PushNotifications.UNDO_TIMEOUT_MS, done.timeoutAfter)
        assertEquals("Undo", done.actions.single().title)
        assertEquals(NotificationActionReceiver.ACTION_UNDO, shadowOf(done.actions.single().actionIntent).savedIntent.action)
    }

    @Test fun `pending intents - immutable, one request code per notification and kind`() {
        fun post(nid: String) = PushNotifier(app).post(PushNotifications.fromPayload(checkNotNull(PushPayload.parse(mapOf(
            "v" to "1", "type" to "over_budget", "nid" to nid, "to" to "row-1", "channel" to "over_budget",
            "title" to "t", "body" to "b", "publicTitle" to "Over budget", "categoryId" to "c1", "categoryName" to "Groceries",
            "month" to "2026-12", "action" to "Mute Groceries for this month", "actionKind" to "mute", "sentAt" to "1",
        )))))
        post("nid-a"); post("nid-b")
        val a = posted("nid-a"); val b = posted("nid-b")
        val codes = listOf(a.contentIntent, a.actions.single().actionIntent, b.contentIntent, b.actions.single().actionIntent)
            .map { shadowOf(it).requestCode }
        assertEquals(4, codes.toSet().size)
        listOf(a.contentIntent, a.actions.single().actionIntent).forEach {
            assertTrue(shadowOf(it).flags and android.app.PendingIntent.FLAG_IMMUTABLE != 0)
        }
        // Each notification's tap still opens its own route (intents don't overwrite each other).
        assertEquals(MuteRequest("nid-a", listOf("c1"), "2026-12", "Groceries"),
            NotificationIntents.muteRequest(shadowOf(a.actions.single().actionIntent).savedIntent.extras))
        assertEquals(MuteRequest("nid-b", listOf("c1"), "2026-12", "Groceries"),
            NotificationIntents.muteRequest(shadowOf(b.actions.single().actionIntent).savedIntent.extras))

        // The confirmation's Undo has its own code, apart from the Mute it replaces.
        val req = MuteRequest("nid-a", listOf("c1"), "2026-12", "Groceries")
        PushNotifier(app).post(PushNotifications.muteDone(req))
        val undo = shadowOf(posted("nid-a").actions.single().actionIntent)
        assertEquals(PushNotifier.requestCode("nid-a", 2), undo.requestCode)
        assertTrue(undo.requestCode !in codes)
    }

    @Test fun `without the permission nothing is posted`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PushNotifier(app).post(PushNotifications.muting(MuteRequest("nid-5", listOf("c1"), "2026-12", "Groceries")))
        assertNull(shadowOf(manager).getNotification("nid-5", PushNotifier.ID))
    }
}
