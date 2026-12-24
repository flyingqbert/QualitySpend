package com.qualityspend.app.feature.common

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import kotlin.test.assertEquals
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

/** The walkthrough's pages: moving, leaving, what TalkBack hears and where it goes. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class GuideSheetTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private var closed = 0
    private val pages = listOf("One", "Two", "Three").map { GuidePage(it, "About $it.") { Text("Picture") } }

    private fun show(asSheet: Boolean = false) = compose.setContent {
        QualitySpendTheme { GuideSheet("Guide", pages, onClose = { closed++ }, asSheet = asSheet) }
    }

    private fun tap(text: String) { compose.onNodeWithText(text).performClick(); settle() }
    /** Past the slide and the moment in which Next ignores taps. */
    private fun settle() { compose.mainClock.advanceTimeBy(1_000); compose.waitForIdle() }
    private fun at(page: Int) {
        compose.onNodeWithText("$page of 3").assertIsDisplayed()
        // One stop for the page, and none for the others.
        val spoken = compose.onAllNodes(hasContentDescription("About", substring = true)).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() }
        assertEquals(listOf("$page of 3. ${pages[page - 1].title}. ${pages[page - 1].text}"), spoken)
    }

    @Test fun `Next, Back and Got it`() {
        show()
        at(1)
        compose.onNodeWithText("Back").assertDoesNotExist()
        tap("Next"); at(2)
        tap("Back"); at(1)
        tap("Next"); tap("Next"); at(3)
        compose.onNodeWithText("Next").assertDoesNotExist()
        assertEquals(0, closed)
        tap("Got it")
        assertEquals(1, closed)
    }

    @Test fun `a sideways swipe turns the page, and does nothing at the ends`() {
        show()
        val pager = compose.onNodeWithTag(GUIDE_PAGER_TAG)
        pager.performTouchInput { swipeRight() }; settle(); at(1)
        pager.performTouchInput { swipeLeft() }; settle(); at(2)
        pager.performTouchInput { swipeLeft() }; settle(); at(3)
        pager.performTouchInput { swipeLeft() }; settle(); at(3)
        pager.performTouchInput { swipeRight() }; settle(); at(2)
        assertEquals(0, closed)
    }

    @Test fun `a double tap on Next moves one page, and can't close the sheet`() {
        show()
        compose.mainClock.autoAdvance = false
        fun doubleTap() {
            compose.onNodeWithText("Next").performClick()
            compose.mainClock.advanceTimeBy(100)
            // On the way to the last page the button already says "Got it".
            (if (compose.onAllNodes(androidx.compose.ui.test.hasText("Next")).fetchSemanticsNodes().isEmpty()) compose.onNodeWithText("Got it") else compose.onNodeWithText("Next")).performClick()
            compose.mainClock.advanceTimeBy(1_500)
        }
        doubleTap(); at(2)
        doubleTap(); at(3)
        assertEquals(0, closed)
    }

    @Test fun `with animations off, Next switches at once`() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Next").performClick()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val page = compose.onNodeWithContentDescription("2 of 3. Two. About Two.").fetchSemanticsNode()
        assertEquals(compose.onNodeWithTag(GUIDE_PAGER_TAG).fetchSemanticsNode().positionInRoot.x, page.positionInRoot.x)
    }

    @Test fun `a page change moves TalkBack to the page`() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show()
        tap("Next")
        compose.onNodeWithContentDescription("2 of 3. Two. About Two.").assertIsFocused()
        tap("Back")
        compose.onNodeWithContentDescription("1 of 3. One. About One.").assertIsFocused()
    }

    @Test fun `the close button and the system Back leave from any page`() {
        show(asSheet = true)
        settle()
        compose.onNodeWithContentDescription("Close").performClick(); settle()
        assertEquals(1, closed)
        tap("Next"); tap("Next")
        compose.onNodeWithContentDescription("Close").performClick(); settle()
        assertEquals(2, closed)
        compose.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }; settle()
        assertEquals(3, closed)
    }

    @Test fun `it keeps its page over a rotation, and starts at the first when opened again`() {
        var open by mutableStateOf(true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { QualitySpendTheme { if (open) GuideSheet("Guide", pages, onClose = { open = false }, asSheet = false) } }
        tap("Next")
        restoration.emulateSavedInstanceStateRestore(); settle()
        at(2)
        compose.onNodeWithContentDescription("Close").performClick(); settle()
        open = true; settle()
        at(1)
    }

    private val shownPages = mutableListOf<Int>()
    private var finished = ""

    /** Getting started's header and footer: Skip jumps to the last page (or closes), the last page has its own buttons. */
    private fun showWithSkip(jump: Boolean = true) = compose.setContent {
        QualitySpendTheme {
            GuideSheet(
                "Guide", pages, onClose = { closed++ }, asSheet = false,
                skip = { page -> if (page < 2) GuideSkip("Skip to end", if (jump) "Skip to end" else "Skip the guide", jumpToPage = if (jump) 2 else null) else null },
                finish = GuideFinish(GuideButton("Turn on") { finished += "primary" }, GuideButton("Not now") { finished += "secondary" }),
                closeLabel = "Close guide",
                onPageShown = { shownPages += it },
            )
        }
    }

    @Test fun `Skip jumps to the last page and moves TalkBack there, and the last page has its own buttons and a labeled close`() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        showWithSkip()
        settle()
        compose.onNodeWithContentDescription("Close guide").assertDoesNotExist()
        tap("Skip to end"); at(3)
        compose.onNodeWithContentDescription("3 of 3. Three. About Three.").assertIsFocused()
        compose.onNodeWithText("Skip to end").assertDoesNotExist()
        compose.onNodeWithText("Back").assertDoesNotExist()
        compose.onNodeWithText("Got it").assertDoesNotExist()
        assertEquals(listOf(0, 2), shownPages)
        tap("Not now"); tap("Turn on")
        assertEquals("secondaryprimary", finished)
        compose.onNodeWithContentDescription("Close guide").performClick(); settle()
        assertEquals(1, closed)
    }

    @Test fun `a Skip without a page to jump to closes, and is read by its spoken label`() {
        showWithSkip(jump = false)
        settle()
        compose.onNodeWithContentDescription("Skip the guide").performClick(); settle()
        assertEquals(1, closed)
    }

    @Test fun `a double tap on Next into the last page can't hit its primary button`() {
        showWithSkip()
        compose.mainClock.autoAdvance = false
        tap("Next")
        compose.onNodeWithText("Next").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Turn on").performClick()
        compose.mainClock.advanceTimeBy(1_500)
        at(3)
        assertEquals("", finished)
    }

    /** WelcomeHost keys the sheet by its ViewModel instance: a process death (a new one) opens it at page 1 again. */
    @Test fun `a new instance key after a restore starts at the first page`() {
        var instance = 1
        val restoration = StateRestorationTester(compose)
        restoration.setContent { QualitySpendTheme { androidx.compose.runtime.key(instance) { GuideSheet("Guide", pages, onClose = {}, asSheet = false) } } }
        tap("Next"); at(2)
        instance = 2
        restoration.emulateSavedInstanceStateRestore(); settle()
        at(1)
    }
}
