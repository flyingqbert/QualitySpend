package com.qualityspend.app.feature.bills

import android.app.Application
import android.content.ComponentName
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.ui.designsystem.components.LocalSnackbarClearance
import com.qualityspend.app.ui.designsystem.components.QsSnackbarHost
import com.qualityspend.app.ui.designsystem.components.SnackbarClearance
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillSuggestion
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Bills' Edit and Done, and the page going to a card that was just added (design/bills-setup/edit-mode.md §4, §6). */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w390dp-h700dp")
class BillsEditModeTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() { shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java)) }
    }).around(compose)

    private val december = YearMonth(2026, 12)
    private fun card(id: String, name: String = id) =
        BillCard(id, name, BillKind.Bill, null, null, paid = false, fromLabel = false, labelId = null, labelName = null)

    private val scroll = ScrollState(0)
    private val snackbar = SnackbarHostState()
    private var cards by mutableStateOf((1..11).map { card("Bill $it") })
    private var suggestions by mutableStateOf(listOf("tv" to "TV", "gas" to "Gas", "water" to "Water", "phone" to "Phone").map { BillSuggestion(it.first, it.second) })
    private var local by mutableStateOf(BillsLocal(editing = BillsEditing(december)))
    private var text by mutableStateOf<String?>(null)

    private fun show(fontScale: Float = 1f) = compose.setContent {
        val clearance = SnackbarClearance()
        val density = LocalDensity.current
        CompositionLocalProvider(LocalSnackbarClearance provides androidx.compose.runtime.remember { clearance }, LocalDensity provides Density(density.density, fontScale)) {
            QualitySpendTheme {
                LaunchedEffect(text) { text?.let { snackbar.showSnackbar(it, duration = SnackbarDuration.Indefinite) } }
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(scroll)) {
                        BillsContent(billsUiState(Loadable(BillMonth(december, cards, null, suggestions = suggestions)), emptyList(), local, december, december), ::on)
                    }
                    QsSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    private fun on(a: BillsAction) {
        when (a) {
            is BillsAction.ToggleEditing -> local = local.copy(editing = local.editing!!.on(com.qualityspend.shared.display.BillsEditingEvent.Toggled(a.kind)))
            is BillsAction.CardRevealed -> local = local.copy(revealCard = null)
            BillsAction.FocusMoved -> local = local.copy(focus = null)
            else -> {}
        }
    }

    private fun talkBack() = shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
    /** Idle first: a delay only starts once the new state is composed. */
    private fun settle() { compose.waitForIdle(); compose.mainClock.advanceTimeBy(2_000); compose.waitForIdle() }
    private fun node(name: String) = compose.onNode(hasContentDescription("$name, No label yet", substring = true))
    private fun editing() { local = local.copy(editing = BillsEditing(december, setOf(BillKind.Bill))) }

    /** Lists a card as an add does, then closes its sheet. */
    private fun add(id: String, name: String, message: String? = null) = compose.runOnIdle {
        cards = cards + card(id, name)
        local = local.copy(revealCard = id)
        text = message
    }

    /** All of it is on screen, above the snackbar. */
    private fun assertInView(name: String) {
        val r = node(name).fetchSemanticsNode()
        val top = r.positionInRoot.y
        val screen = compose.onRoot().fetchSemanticsNode().size.height
        val limit = text?.let { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y } ?: screen.toFloat()
        assertTrue(top >= 0f && top + r.size.height <= limit + 1, "$name: $top to ${top + r.size.height}, limit $limit")
    }

    // ---------- Edit and Done

    @Test fun `the button says what it does, is announced, and keeps the focus and its place`() {
        talkBack()
        show()
        compose.onNodeWithText("Suggested").assertDoesNotExist()
        val edit = compose.onNodeWithContentDescription("Edit bills").assertHeightIsAtLeast(48.dp)
        assertEquals(LiveRegionMode.Polite, edit.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        val at = edit.fetchSemanticsNode().let { it.id to (it.positionInRoot.x + it.size.width) }
        edit.performSemanticsAction(SemanticsActions.RequestFocus)
        edit.performClick()
        settle()
        val done = compose.onNodeWithContentDescription("Done editing bills")
        done.assertIsFocused()
        assertEquals(at, done.fetchSemanticsNode().let { it.id to (it.positionInRoot.x + it.size.width) })
        compose.onNodeWithText("Suggested").assertExists()
        compose.onNodeWithText("Tap a card to rename or remove it.").assertExists()
        done.performClick()
        settle()
        compose.onNodeWithText("Suggested").assertDoesNotExist()
        compose.onNodeWithText("Add a bill").assertDoesNotExist()
    }

    @Test fun `the tools take 200 ms, and none with animations off`() {
        show()
        fun top() = node("Bill 1").fetchSemanticsNode().positionInRoot.y
        val closed = top()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { editing(); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(100)
        val half = top()
        compose.mainClock.advanceTimeBy(200)
        val open = top()
        assertTrue(half > closed && half < open, "$closed, $half, $open")
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(open, top())
    }

    @Test fun `with animations off the tools and the scroll switch at once`() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        fun top() = node("Bill 1").fetchSemanticsNode().positionInRoot.y
        val closed = top()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { editing(); Snapshot.sendApplyNotifications() }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val open = top()
        assertTrue(open > closed)
        repeat(20) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(open, top())
    }

    // ---------- The new card

    @Test fun `the page scrolls to an off-screen card once, above the snackbar`() {
        editing()
        show()
        add("new", "Lawn care", message = "Lawn care added. Now put \"Bill: Lawn care\" on its transactions.")
        settle()
        assertTrue(scroll.value > 0)
        assertInView("Lawn care")
        // Used: scrolling away stays away, also when the month refreshes.
        assertEquals(null, local.revealCard)
        compose.runOnIdle { scroll.dispatchRawDelta(-10_000f); cards = cards.toList() + card("x", "Someone else's") }
        settle()
        assertEquals(0, scroll.value)
    }

    @Test fun `at 150 percent too`() {
        editing()
        show(fontScale = 1.5f)
        add("new", "Lawn care", message = "Lawn care added. Now put \"Bill: Lawn care\" on its transactions.")
        settle()
        assertTrue(scroll.value > 0)
        assertInView("Lawn care")
    }

    @Test fun `tools that are still opening don't stop the scroll short`() {
        cards = (1..6).map { card("Bill $it") }
        suggestions = suggestions + (1..6).map { BillSuggestion("s$it", "More $it") }
        show()
        compose.runOnIdle { editing(); cards = cards + card("new", "Lawn care"); local = local.copy(revealCard = "new") }
        settle()
        assertInView("Lawn care")
    }

    @Test fun `a card in view only takes the focus`() {
        talkBack()
        cards = emptyList()
        suggestions = suggestions.take(1)
        show()
        add("new", "Lawn care")
        settle()
        assertEquals(0, scroll.value)
        node("Lawn care").assertIsFocused()
    }

    @Test fun `a card that's saved keeps the focus, and the page doesn't move again`() {
        talkBack()
        editing()
        show()
        add("pending-1", "TV")
        settle()
        assertInView("TV")
        node("TV").assertIsFocused()
        val at = scroll.value
        compose.runOnIdle {
            cards = cards.map { if (it.typeId == "pending-1") it.copy(typeId = "t") else it }
            local = local.copy(pendingIds = mapOf("t" to "pending-1"))
        }
        settle()
        assertEquals(at, scroll.value)
        node("TV").assertIsFocused()
    }

    @Test fun `a card that's saved before the scroll is still scrolled to, once`() {
        editing()
        show()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { cards = cards + card("pending-1", "Lawn care"); local = local.copy(revealCard = "pending-1") }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnUiThread {
            cards = cards.map { if (it.typeId == "pending-1") it.copy(typeId = "t") else it }
            local = local.copy(pendingIds = mapOf("t" to "pending-1"), revealCard = "t")
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.mainClock.autoAdvance = true
        settle()
        assertInView("Lawn care")
    }

    @Test fun `a failed add's focus goes to its suggestion, or to Add a bill`() {
        talkBack()
        editing()
        show()
        val at = scroll.value
        compose.runOnIdle { local = local.copy(focus = BillsFocus.Suggestion("gas")) }
        settle()
        compose.onNodeWithContentDescription("Gas, suggested bill").assertIsFocused()
        compose.runOnIdle { local = local.copy(focus = BillsFocus.Suggestion("gone")) }
        settle()
        compose.onNodeWithText("Add a bill").assertIsFocused()
        assertEquals(at, scroll.value)
    }

    @Test fun `Show suggestions moves to the heading once they're there`() {
        talkBack()
        val all = suggestions
        suggestions = emptyList()
        editing()
        local = local.copy(focus = BillsFocus.Suggested)
        show()
        settle()
        assertEquals(BillsFocus.Suggested, local.focus)
        compose.runOnIdle { suggestions = all }
        settle()
        compose.onNodeWithText("Suggested").assertIsFocused()
        assertEquals(null, local.focus)
    }

    @Test fun `a sheet's snackbar host that goes away leaves the app's snackbar counted`() {
        val clearance = SnackbarClearance()
        val sheet = SnackbarHostState()
        var open by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalSnackbarClearance provides clearance) {
                QualitySpendTheme {
                    LaunchedEffect(Unit) { snackbar.showSnackbar("App", duration = SnackbarDuration.Indefinite) }
                    LaunchedEffect(Unit) { sheet.showSnackbar("Sheet", duration = SnackbarDuration.Indefinite) }
                    QsSnackbarHost(snackbar)
                    if (open) QsSnackbarHost(sheet)
                }
            }
        }
        settle()
        val both = clearance.covered
        assertTrue(both > 0)
        compose.runOnIdle { open = false }
        settle()
        assertEquals(both, clearance.covered)
        compose.runOnIdle { snackbar.currentSnackbarData!!.dismiss() }
        settle()
        assertEquals(0, clearance.covered)
    }

    // ---------- Leaving

    @Test fun `leaving Bills is reported, but not a rotation`() {
        var left = 0
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) BillsVisit { left++ } }
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        assertEquals(1, left)
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
        compose.activityRule.scenario.recreate()
        assertEquals(1, left)
    }
}
