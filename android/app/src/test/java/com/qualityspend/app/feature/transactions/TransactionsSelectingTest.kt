package com.qualityspend.app.feature.transactions

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.navigation.LocalSnackbarHostState
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Selecting on the real screen: nothing above or in the list moves, and rows read as checkboxes (plan §2.2, §3.9, §5). */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h1600dp")
// Real text sizes: with the stub fonts "Select" wraps.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransactionsSelectingTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private var state by mutableStateOf(previewTransactionsState())
    private val actions = mutableListOf<TransactionsAction>()
    private val opened = mutableListOf<String>()

    private fun show(fontScale: Float = 1f) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            QualitySpendTheme { TransactionsScreen(state, { actions += it }, { id, _ -> opened += id }) }
        }
    }

    private val merchants = listOf("Cub Foods", "Holiday Station", "Chipotle", "Target", "Costco", "Amazon")
    private fun places() = merchants.mapNotNull { m ->
        compose.onAllNodes(hasText(m)).fetchSemanticsNodes().firstOrNull()?.let { Triple(m, it.positionInRoot.y, it.size.height) }
    }

    private fun assertNothingMoves(view: TxnView, fontScale: Float, matching: Int? = null) {
        state = previewTransactionsState(view)
        show(fontScale)
        compose.waitForIdle()
        val before = places()
        assertTrue(before.size >= 2, "$before")
        state = previewTransactionsState(view, ticked = state.groups.flatMap { g -> g.rows.map { it.id } }.toSet(), matching = matching)
        compose.waitForIdle()
        assertEquals(before, places())
    }

    @Test fun `rows stay where they are`() = assertNothingMoves(TxnView.All, 1f)
    @Test fun `rows stay where they are under the review intro`() = assertNothingMoves(TxnView.NeedsReview, 1f)
    @Test fun `rows stay where they are at 125 percent`() = assertNothingMoves(TxnView.All, 1.25f)
    @Test fun `rows stay where they are at 150 percent`() = assertNothingMoves(TxnView.All, 1.5f)
    @Test fun `rows stay where they are at 150 percent under the review intro`() = assertNothingMoves(TxnView.NeedsReview, 1.5f)
    @Test fun `rows stay where they are over 1,000`() = assertNothingMoves(TxnView.All, 1f, matching = 1214)
    @Test fun `rows stay where they are over 1,000 at 150 percent`() = assertNothingMoves(TxnView.All, 1.5f, matching = 1214)

    @Test fun `a long press selects, a tap opens`() {
        show()
        compose.onNodeWithText("Chipotle").performTouchInput { longClick() }
        assertEquals(listOf<TransactionsAction>(TransactionsAction.StartSelecting("txn-chipotle")), actions.toList())
        assertTrue(opened.isEmpty())
        compose.onNodeWithText("Chipotle").performClick()
        assertEquals(listOf("txn-chipotle"), opened)
        // TalkBack: the long press by name, and as an action next to Mark reviewed.
        val spoken = compose.onNodeWithText("Chipotle").fetchSemanticsNode().config
        assertEquals("Select", spoken[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("Mark reviewed", "Select"), spoken[SemanticsActions.CustomActions].map { it.label })
        assertEquals(listOf("Select"), compose.onNodeWithText("Cub Foods").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun `while selecting a row is a checkbox that neither opens nor swipes`() {
        state = previewTransactionsState(ticked = setOf("txn-chipotle"))
        show()
        val row = compose.onNodeWithText("Chipotle").fetchSemanticsNode().config
        assertEquals(Role.Checkbox, row[SemanticsProperties.Role])
        assertEquals(ToggleableState.On, row[SemanticsProperties.ToggleableState])
        assertNull(row.getOrNull(SemanticsActions.CustomActions))
        compose.onNodeWithText("Chipotle").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertTrue(actions.none { it is TransactionsAction.MarkReviewed })
        actions.clear()
        compose.onNodeWithText("Cub Foods").performClick()
        assertEquals(listOf<TransactionsAction>(TransactionsAction.ToggleRow("txn-cub")), actions.toList())
        assertTrue(opened.isEmpty())
        assertNotNull(compose.onNodeWithText("1 selected").fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        compose.onNodeWithContentDescription("Cancel selection").performClick()
        assertEquals(TransactionsAction.CancelSelecting, actions.last())
    }

    @Test fun `with nothing ticked the buttons are disabled`() {
        state = previewTransactionsState(ticked = emptySet())
        show()
        compose.onNodeWithText("Set category").assertIsNotEnabled()
        compose.onNodeWithText("Labels").assertIsNotEnabled()
    }

    @Test fun `Select hides without rows`() {
        state = previewTransactionsState(items = emptyList(), filters = TxnFilters(search = "pizza"))
        show()
        compose.onNodeWithText("Select").assertDoesNotExist()
    }

    @Test fun `a label in both lists says which it is`() {
        state = previewTransactionsState(ticked = setOf("txn-cub", "txn-target"))
        compose.setContent { QualitySpendTheme { BulkSheetContent(state, BulkSheet.Labels, { actions += it }, asSheet = false) } }
        compose.onNodeWithContentDescription("Add label Kids").assertExists()
        compose.onNodeWithContentDescription("Remove label Kids").performClick()
        assertTrue(actions.single() is TransactionsAction.ApplyBulk)
    }

    @Test fun `the message goes away when its Undo closes`() {
        val snackbar = SnackbarHostState()
        val closed = CompletableDeferred<Unit>()
        var message by mutableStateOf<UiMessage?>(UiMessage(UiText.Plain("Filed 2 as Groceries."), undo = "undo", until = { closed.await() }))
        val undone = mutableListOf<Any>()
        compose.setContent {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
                Box(Modifier.fillMaxSize()) { MessageEffect(message, onShown = { message = null }, onUndo = { undone += it }) }
            }
        }
        compose.waitForIdle()
        assertEquals("Filed 2 as Groceries.", snackbar.currentSnackbarData?.visuals?.message)
        closed.complete(Unit)
        compose.waitForIdle()
        assertNull(snackbar.currentSnackbarData)
        assertTrue(undone.isEmpty())
        // While it's open, Undo works.
        message = UiMessage(UiText.Plain("Filed 1 as Groceries."), undo = "second", until = { CompletableDeferred<Unit>().await() })
        compose.waitForIdle()
        compose.runOnIdle { snackbar.currentSnackbarData!!.performAction() }
        compose.waitForIdle()
        assertEquals(listOf<Any>("second"), undone)
    }
}
