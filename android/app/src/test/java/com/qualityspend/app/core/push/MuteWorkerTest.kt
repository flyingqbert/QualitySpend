package com.qualityspend.app.core.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.qualityspend.app.RobolectricTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.model.NotificationMutes
import com.qualityspend.shared.prefs.MemoryPushTokenStore
import com.qualityspend.shared.prefs.PushTokenRegistration
import com.qualityspend.shared.prefs.PushTokenStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Mute, Mute all and Undo as WorkManager jobs (delivery.md §6.1): retry, the posted outcome, and Undo replacing a mute. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class MuteWorkerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val calls = mutableListOf<String>()
    private var answer: (String) -> ApiResult<Unit> = { ApiResult.Ok(Unit) }
    private val store = MemoryPushTokenStore(PushTokenRegistration("tok", Instant.fromEpochMilliseconds(0), "row-1"))
    private val one = MuteRequest("nid-1", listOf("c1"), "2026-12", "Groceries")
    private val three = MuteRequest("nid-3", listOf("c1", "c2", "c3"), "2026-12")

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PushNotifier.createChannels(app)
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        startKoin {
            modules(module {
                single<CategoryMuter> {
                    CategoryMuter { id, month, muted -> calls += "${if (muted) "PUT" else "DELETE"} $id $month"; answer(id) }
                }
                single<PushTokenStore> { store }
            })
        }
    }

    @After fun tearDown() = stopKoin()

    private fun run(req: MuteRequest, undo: Boolean, tappedAt: Long = System.currentTimeMillis()): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<MuteWorker>(app).setInputData(MuteWorker.data(req, undo, tappedAt)).build().doWork() }

    private fun shown(tag: String): Notification? = shadowOf(manager).getNotification(tag, PushNotifier.ID)

    @Test fun `a mute that works posts the confirmation with Undo`() {
        assertEquals(ListenableWorker.Result.success(), run(one, undo = false))
        assertEquals(listOf("PUT c1 2026-12"), calls)
        val n = assertNotNull(shown("nid-1"))
        assertEquals("Groceries muted for December", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(NotificationCopy.UNDO, n.actions.single().title)
    }

    @Test fun `offline retries inside the hour, then posts the save message`() {
        answer = { ApiResult.Err(AppError.Offline) }
        assertEquals(ListenableWorker.Result.retry(), run(one, undo = false))
        assertNull(shown("nid-1"))
        assertEquals(ListenableWorker.Result.success(), run(one, undo = false, tappedAt = System.currentTimeMillis() - NotificationMutes.RETRY_WINDOW_MS))
        val n = assertNotNull(shown("nid-1"))
        assertEquals("Couldn't mute Groceries", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(AppError.Offline.message, n.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test fun `undo unmutes every category and removes the notification`() {
        PushNotifier(app).post(com.qualityspend.shared.display.PushNotifications.unmuting(three))
        assertEquals(ListenableWorker.Result.success(), run(three, undo = true))
        assertEquals(listOf("DELETE c1 2026-12", "DELETE c2 2026-12", "DELETE c3 2026-12"), calls)
        assertNull(shown("nid-3"))
    }

    @Test fun `signed out meanwhile - nothing is sent and the notification goes`() {
        runBlocking { store.clearRegistration() }
        PushNotifier(app).post(com.qualityspend.shared.display.PushNotifications.muting(one))
        assertEquals(ListenableWorker.Result.success(), run(one, undo = false))
        assertTrue(calls.isEmpty())
        assertNull(shown("nid-1"))
    }

    @Test fun `the receiver shows Muting at once and queues the job, and an Undo replaces a mute still waiting`() {
        val receiver = NotificationActionReceiver()
        receiver.onReceive(app, Intent(NotificationActionReceiver.ACTION_MUTE).putExtras(NotificationIntents.muteExtras(three)))
        assertEquals("Muting 3 categories…", shown("nid-3")!!.extras.getString(Notification.EXTRA_TITLE))
        val wm = WorkManager.getInstance(app)
        // No network in the test driver: the mute waits (as it does offline, or between retries).
        val mute = wm.getWorkInfosForUniqueWork(MuteWorker.uniqueName("nid-3")).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, mute.state)

        receiver.onReceive(app, Intent(NotificationActionReceiver.ACTION_UNDO).putExtras(NotificationIntents.muteExtras(three)))
        assertEquals("Unmuting 3 categories…", shown("nid-3")!!.extras.getString(Notification.EXTRA_TITLE))
        // REPLACE cancels the waiting mute (and drops its record): the one job left under the name is the undo.
        val old = wm.getWorkInfoById(mute.id).get()
        assertTrue(old == null || old.state == WorkInfo.State.CANCELLED)
        val undo = wm.getWorkInfosForUniqueWork(MuteWorker.uniqueName("nid-3")).get().single()
        assertNotEquals(mute.id, undo.id)
        assertEquals(WorkInfo.State.ENQUEUED, undo.state)
        assertTrue(MuteWorker.TAG in undo.tags)
    }

    @Test fun `the job is expedited, needs a network, and backs off exponentially`() {
        val spec = MuteWorker.request(one, undo = false, tappedAt = 0).workSpec
        assertTrue(spec.expedited)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(MuteWorker.BACKOFF_SECONDS), spec.backoffDelayDuration)
        assertEquals(androidx.work.ExistingWorkPolicy.REPLACE, MuteWorker.POLICY)
    }
}
