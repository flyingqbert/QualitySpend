package com.qualityspend.app.core.applock

import android.app.Application
import android.content.ComponentName
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.feature.transactions.DateRangeDialog
import com.qualityspend.app.ui.designsystem.components.QsBottomSheet
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockMethod
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals

/** Everything behind the lock is hidden, sheets and dialogs included, and nothing in it is lost (mobile.md §6.2). */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class AppLockWindowsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            // A phone in the hand: outside touch mode Android gives a cleared focus back to the first thing it finds.
            InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private val open = AppLock.Start.loaded(true).next.auth(true, true, AppLockMethod.Android).next.active().ask(AppLockAsk.Unlock)
        .let { it.answered(it.askId, AppLockAnswer.Verified).next }
    private val away = open.inactive().left(0)

    private lateinit var app: View
    private lateinit var windows: AppLockWindows
    private var sheet by mutableStateOf(false)
    private var dialog by mutableStateOf(false)
    private var dates by mutableStateOf(false)

    private fun start(lock: AppLock = open) {
        compose.runOnUiThread {
            val view = ComposeView(compose.activity)
            app = view
            windows = AppLockWindows(view).apply { render(lock) }
            view.setContent {
                QualitySpendTheme {
                    CompositionLocalProvider(LocalAppLockWindows provides windows) {
                        RegisterAppLockContent()
                        Column { Field("Search") }
                        if (sheet) QsBottomSheet("New label", onDismiss = {}) { Field("Name") }
                        if (dialog) QsConfirmDialog("Delete?", "Body", "Delete", {}, {})
                        if (dates) DateRangeDialog(null, null, {}, {})
                    }
                }
            }
            compose.activity.setContentView(view)
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Field(label: String) {
        var text by rememberSaveable { mutableStateOf("") }
        QsTextField(text, { text = it }, label = label)
    }

    private fun render(lock: AppLock) { compose.runOnUiThread { windows.render(lock) }; compose.waitForIdle() }
    private fun show(change: () -> Unit) { compose.runOnUiThread(change); compose.waitForIdle() }
    private fun window(): Int = ShadowDialog.getLatestDialog().window!!.decorView.visibility

    @Test fun `a sheet's window hides and comes back with its text and focus within the minute`() {
        start()
        show { sheet = true }
        val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
        field.performClick(); field.performTextInput("Cabin tri")
        render(away)
        assertEquals(View.INVISIBLE, window())
        assertEquals(0f, app.alpha)
        render(away.returned(59_999))
        assertEquals(View.VISIBLE, window())
        assertEquals(View.VISIBLE, app.visibility)
        assertEquals(1f, app.alpha)
        compose.onNode(hasText("Cabin tri")).assertIsFocused()
    }

    @Test fun `locking clears the focus and keeps the text, in the sheet and in the app`() {
        start()
        val search = compose.onNode(hasSetTextAction())
        search.performClick(); search.performTextInput("Tectra")
        search.assertIsFocused()
        render(away)
        search.assertIsFocused()
        val locked = away.returned(60_000)
        render(locked)
        assertEquals(View.INVISIBLE, app.visibility)
        render(locked.ask(AppLockAsk.Unlock).let { it.answered(it.askId, AppLockAnswer.Verified).next })
        assertEquals(View.VISIBLE, app.visibility)
        compose.onNode(hasText("Tectra")).assertIsNotFocused()

        show { sheet = true }
        val name = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
        name.performClick(); name.performTextInput("Cabin tri")
        render(away)
        render(locked)
        assertEquals(View.INVISIBLE, window())
        compose.onNode(hasText("Cabin tri")).assertIsNotFocused()
    }

    @Test fun `a window opened while locked starts hidden - sheet, dialog and date picker`() {
        val locked = away.returned(60_000)
        start(locked)
        assertEquals(View.INVISIBLE, app.visibility)
        for (change in listOf<(Boolean) -> Unit>({ sheet = it }, { dialog = it }, { dates = it })) {
            show { change(true) }
            assertEquals(View.INVISIBLE, window())
            render(open)
            assertEquals(View.VISIBLE, window())
            render(locked)
            show { change(false) }
        }
    }

    @Test fun `signed out behind the lock - the app shows only once Sign in has replaced it`() {
        start(away.returned(60_000))
        show { sheet = true }
        render(away.returned(60_000).auth(false, true, AppLockMethod.Android).next)
        assertEquals(View.INVISIBLE, app.visibility)
        assertEquals(View.INVISIBLE, window())
        show { sheet = false; windows.signInShown(true) }
        assertEquals(View.VISIBLE, app.visibility)
    }

    @Test fun `with App lock off nothing is ever hidden`() {
        val off = AppLock.Start.loaded(false).next.auth(true, true, AppLockMethod.Android).next.active()
        start(off)
        show { sheet = true }
        render(off.inactive().left(0))
        assertEquals(View.VISIBLE, window())
        assertEquals(View.VISIBLE, app.visibility)
    }
}
