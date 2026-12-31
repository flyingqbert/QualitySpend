package com.qualityspend.app.feature.applock

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.MainActivity
import com.qualityspend.app.R
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.core.applock.AppLifecycle
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.FakeScreenLockPrompts
import com.qualityspend.app.core.applock.ScreenLockPrompts
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.auth.AuthState
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.core.push.NotificationIntents
import com.qualityspend.app.core.push.NotificationOpens
import com.qualityspend.app.core.push.PushTokenSync
import com.qualityspend.app.core.settings.AppPreferences
import com.qualityspend.app.di.AppScope
import com.qualityspend.app.di.appModule
import com.qualityspend.app.di.viewModelsModule
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockView
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.fakeSharedModule
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.prefs.AppLockStore
import com.qualityspend.shared.prefs.MemoryAppLockStore
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenSyncResult
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.java.KoinJavaComponent.get
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The real MainActivity with fake data and a fake system prompt: what shows, what waits, and what counts as leaving. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class, shadows = [RecentsShadow::class])
class AppLockActivityTest {
    /** Another Activity of ours on top, like Plaid Link's. */
    class OnTop : Activity()

    private companion object {
        /** The pushed Upcoming screen's own back button. */
        const val UPCOMING = "Back to Overview"
    }

    private val folder = TemporaryFolder()
    private val compose = createEmptyComposeRule()
    private val backend = FakeBackend()
    private val prompts = FakeScreenLockPrompts()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private var secure = true
    private var time = 1_000L
    private var signOuts = 0
    private val lifecycle = AppLifecycle { lock }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(folder).around(object : ExternalResource() {
        override fun before() {
            val prefs = AppPreferences(PreferenceDataStoreFactory.create { folder.root.resolve("qualityspend.preferences_pb") })
            runBlocking { prefs.setDevUser("matt") }
            startKoin {
                androidContext(app)
                modules(appModule, viewModelsModule, fakeSharedModule(backend), module {
                    single { prefs }
                    single<AppLockStore> { MemoryAppLockStore(true) }
                    single { AuthManager(get(), null, get(AppScope)) }
                    single {
                        val auth = get<AuthManager>()
                        AppLockController(get(), auth.state.map { if (it == AuthState.Unknown) null else it is AuthState.SignedIn }, get(AppScope), { secure }, { time })
                    }
                    single<ScreenLockPrompts> { prompts }
                    single { PushTokenSync(NoPush, null, get(AppScope), logLine = {}) }
                    single<SignOutThisDevice> { SignOutThisDevice { signOuts++; get<AuthManager>().signOutLocally() } }
                })
            }
            app.registerActivityLifecycleCallbacks(lifecycle)
        }
        override fun after() {
            app.unregisterActivityLifecycleCallbacks(lifecycle)
            stopKoin()
        }
    }).around(compose)

    private object NoPush : PushTokenRegistrar {
        override suspend fun sync(token: String, deviceId: String) = PushTokenSyncResult.Registered
        override suspend fun tokenRefreshed(token: String) = PushTokenSyncResult.Registered
        override suspend fun unregister(): ApiResult<Unit>? = null
        override suspend fun signedOut() = Unit
    }

    private val lock get() = get<AppLockController>(AppLockController::class.java)
    private lateinit var main: ActivityController<MainActivity>
    private val appView get() = main.get().findViewById<View>(R.id.app_content)
    private val lockView get() = main.get().findViewById<View>(R.id.app_lock)

    /** Cold start, up to the prompt. */
    private fun launch(intent: Intent = Intent(Intent.ACTION_MAIN)) {
        main = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        until { lock.state.value.view != AppLockView.Waiting }
        compose.waitForIdle()
    }

    /** Idles between looks: storage answers on another thread and comes back through the main looper. */
    private fun until(condition: () -> Boolean) = compose.waitUntil(5_000) { compose.waitForIdle(); condition() }
    private fun answer(a: AppLockAnswer) { compose.runOnUiThread { prompts.answer(a) }; compose.waitForIdle() }
    private fun leave() { main.pause().stop() }
    private fun comeBack(afterMillis: Long) { time += afterMillis; main.restart().resume(); compose.waitForIdle() }
    private fun exists(text: String) = compose.onAllNodes(hasText(text) or hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = until { exists(text) }

    @Test fun `a cold start shows only the lock, asks once, and builds the app after unlocking`() {
        launch()
        assertEquals(listOf(AppLockAsk.Unlock), prompts.shown.map { it.second })
        compose.onNode(hasContentDescription("QualitySpend, locked")).assertIsDisplayed()
        assertEquals("QualitySpend, locked", main.get().title.toString()) // so TalkBack skips it and starts on Unlock
        assertEquals(View.INVISIBLE, appView.visibility)
        assertFalse(exists("Overview"))
        answer(AppLockAnswer.Verified)
        waitFor("Overview")
        assertEquals(View.VISIBLE, appView.visibility)
        assertEquals(View.GONE, lockView.visibility)
        assertEquals("QualitySpend", main.get().title.toString())
        assertEquals(1, prompts.shown.size)
    }

    @Test fun `within the minute nothing is asked, after it the app is hidden and asked once`() {
        launch(); answer(AppLockAnswer.Verified)
        leave()
        assertEquals(0f, appView.alpha)
        comeBack(59_999)
        assertEquals(1f, appView.alpha)
        assertEquals(1, prompts.shown.size)
        leave(); comeBack(60_000)
        assertEquals(View.INVISIBLE, appView.visibility)
        assertEquals(View.VISIBLE, lockView.visibility)
        assertEquals(2, prompts.shown.size)
    }

    @Test fun `closing the prompt leaves Unlock, which asks again`() {
        launch(); answer(AppLockAnswer.Cancelled)
        assertEquals(1, prompts.shown.size)
        compose.onNodeWithText("Unlock").performClick()
        assertEquals(2, prompts.shown.size)
        answer(AppLockAnswer.LockedOut)
        compose.onNodeWithText("Too many tries. Tap Unlock and use your screen lock.").assertIsDisplayed()
    }

    @Test fun `rotation isn't leaving - one prompt, and unlocked stays unlocked`() {
        launch()
        time += 120_000
        main.recreate(); compose.waitForIdle()
        assertEquals(1, prompts.shown.size)
        answer(AppLockAnswer.Verified)
        time += 120_000
        main.recreate(); compose.waitForIdle()
        assertTrue(lock.open.value)
        assertEquals(1, prompts.shown.size)
    }

    @Test fun `our own Activity on top isn't leaving, and its trip away asks only once MainActivity resumes`() {
        launch(); answer(AppLockAnswer.Verified)
        main.pause()
        val link = Robolectric.buildActivity(OnTop::class.java).setup()
        main.stop()
        time += 120_000
        assertTrue(lock.open.value)
        // Link opens the bank's app, for over a minute.
        link.pause().stop()
        time += 60_000
        link.restart().resume()
        assertEquals(AppLockView.Locked, lock.state.value.view)
        assertEquals(1, prompts.shown.size)
        link.pause()
        main.restart()
        assertEquals(1, prompts.shown.size)
        main.resume()
        link.stop().destroy()
        assertEquals(2, prompts.shown.size)
    }

    @Test fun `finishing the Activity locks at once`() {
        launch(); answer(AppLockAnswer.Verified)
        main.get().finish()
        main.pause().stop().destroy()
        assertFalse(lock.state.value.unlocked)
    }

    @Test fun `Back on the lock screen leaves the app and doesn't pop the hidden screen`() {
        launch(Intent(app, MainActivity::class.java).putExtras(NotificationIntents.routeExtras(NotificationRoute.Upcoming("x"))))
        answer(AppLockAnswer.Verified)
        waitFor(UPCOMING)
        leave(); comeBack(60_000)
        answer(AppLockAnswer.Cancelled)
        compose.runOnUiThread { main.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(main.get().isFinishing)
        compose.onNodeWithText("Unlock").performClick()
        answer(AppLockAnswer.Verified)
        assertTrue(exists(UPCOMING))
        // Unlocked, the same Back belongs to the screens again.
        compose.runOnUiThread { main.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(exists(UPCOMING))
    }

    @Test fun `a notification tapped before onStart waits, then opens once`() {
        launch(); answer(AppLockAnswer.Verified)
        leave()
        time += 60_000
        val opens = get<NotificationOpens>(NotificationOpens::class.java)
        main.newIntent(Intent(app, MainActivity::class.java).putExtras(NotificationIntents.routeExtras(NotificationRoute.Upcoming("x"))))
        compose.waitForIdle()
        assertNotNull(opens.pending.value)
        main.restart().resume(); compose.waitForIdle()
        assertNotNull(opens.pending.value)
        answer(AppLockAnswer.Verified)
        waitFor(UPCOMING)
        assertNull(opens.pending.value)
    }

    @Test fun `a join link waits, then opens its sheet`() {
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://qualityspend.web.app/join?code=K7MP2QXR")))
        val requests = get<FamilyJoinRequests>(FamilyJoinRequests::class.java)
        assertEquals("K7MP2QXR", requests.pending.value?.code)
        answer(AppLockAnswer.Verified)
        until { requests.pending.value == null }
        // Again with the app already built behind the lock.
        leave()
        main.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://qualityspend.web.app/join?code=K7MP2QXR")))
        comeBack(60_000)
        assertNotNull(requests.pending.value)
        answer(AppLockAnswer.Verified)
        assertNull(requests.pending.value)
    }

    @Test fun `Getting started doesn't open ahead of a held notification`() {
        backend.setSeenGuides(emptyList())
        launch(Intent(app, MainActivity::class.java).putExtras(NotificationIntents.routeExtras(NotificationRoute.Upcoming("x"))))
        answer(AppLockAnswer.Verified)
        waitFor(UPCOMING)
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle()
        assertFalse(compose.onAllNodes(hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun `with nothing held, Getting started opens after unlocking and not before`() {
        backend.setSeenGuides(emptyList())
        launch()
        fun sheetOpen() = compose.onAllNodes(hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
        compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle()
        assertFalse(sheetOpen())
        answer(AppLockAnswer.Verified)
        until { sheetOpen() }
    }

    @Test fun `no screen lock - Sign out asks over the lock, its dialog visible, and signs out`() {
        secure = false
        launch()
        assertEquals(0, prompts.shown.size)
        compose.onNodeWithText("Open Settings").assertIsDisplayed()
        compose.onNodeWithText("Sign out").performClick()
        compose.waitForIdle()
        val dialog = ShadowDialog.getLatestDialog()
        assertEquals(View.VISIBLE, dialog.window!!.decorView.visibility)
        compose.onNode(hasText("Sign out") and hasAnyAncestor(isDialog())).performClick()
        until { lock.state.value.view == AppLockView.SignedOut }
        waitFor("Continue with Google")
        assertEquals(1, signOuts)
        assertEquals(View.VISIBLE, appView.visibility)
        assertEquals(View.GONE, lockView.visibility)
    }

    @Test fun `Open Settings leaves for the phone's screen lock settings`() {
        secure = false
        launch()
        compose.onNodeWithText("Open Settings").performClick()
        assertEquals(android.app.admin.DevicePolicyManager.ACTION_SET_NEW_PASSWORD, shadowOf(main.get()).nextStartedActivity.action)
    }

    @Test @Config(sdk = [32]) fun `before API 33 the window is secure only while App lock is on`() {
        launch(); answer(AppLockAnswer.Verified)
        fun flag() = main.get().window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE
        assertTrue(flag() != 0)
        compose.runOnUiThread { lock.setOn(false) }
        answer(AppLockAnswer.Verified)
        assertEquals(0, flag())
    }

    @Test fun `from API 33 Recents gets no picture, only while App lock is on`() {
        launch(); answer(AppLockAnswer.Verified)
        val shadow = org.robolectric.shadow.api.Shadow.extract<RecentsShadow>(main.get())
        assertEquals(false, shadow.recentsScreenshot)
        compose.runOnUiThread { lock.setOn(false) }
        answer(AppLockAnswer.Verified)
        assertEquals(true, shadow.recentsScreenshot)
    }

    private fun sheetWindow() = ShadowDialog.getLatestDialog().window!!.decorView.visibility

    /** The real Join a family sheet, over the real app. */
    private fun openJoinSheet() {
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://qualityspend.web.app/join?code=K7MP2QXR")))
        answer(AppLockAnswer.Verified)
        waitFor("K7MP-2QXR")
        assertEquals(View.VISIBLE, sheetWindow())
    }

    @Test fun `a sheet open in the app hides when locked and is back after unlocking`() {
        openJoinSheet()
        leave(); comeBack(60_000)
        assertEquals(View.INVISIBLE, sheetWindow())
        answer(AppLockAnswer.Verified)
        assertEquals(View.VISIBLE, sheetWindow())
        assertTrue(exists("K7MP-2QXR"))
    }

    @Test fun `an open sheet survives the Activity being recreated while locked`() {
        openJoinSheet()
        leave(); comeBack(60_000)
        main.recreate(); compose.waitForIdle()
        assertFalse(exists("K7MP-2QXR"))
        assertEquals(View.INVISIBLE, appView.visibility)
        answer(AppLockAnswer.Verified)
        waitFor("K7MP-2QXR")
        assertEquals(View.VISIBLE, sheetWindow())
    }

    @Test fun `the sign out question survives rotation`() {
        secure = false
        launch()
        compose.onNodeWithText("Sign out").performClick(); compose.waitForIdle()
        main.recreate(); compose.waitForIdle()
        assertTrue(exists("Sign out of this device?"))
    }
}

/** Remembers what Robolectric's own shadow doesn't. */
@Implements(Activity::class)
class RecentsShadow : ShadowActivity() {
    var recentsScreenshot: Boolean? = null

    @Implementation(minSdk = 33)
    fun setRecentsScreenshotEnabled(enabled: Boolean) { recentsScreenshot = enabled }
}
