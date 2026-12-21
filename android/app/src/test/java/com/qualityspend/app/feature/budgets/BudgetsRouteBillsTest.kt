package com.qualityspend.app.feature.budgets

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.bills.BillsViewModel
import com.qualityspend.app.feature.goals.GoalsViewModel
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeBillCard
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.model.Me
import kotlin.test.assertTrue
import kotlinx.coroutines.MainScope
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
import org.robolectric.annotation.GraphicsMode

/** Budgets › Bills in its real Route: leaving Bills ends editing, and the whole Edit button answers a tap. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w390dp-h800dp-xhdpi")
class BudgetsRouteBillsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() { shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java)) }
    }).around(compose)

    private fun settle() { compose.waitForIdle(); compose.mainClock.advanceTimeBy(1_000); compose.waitForIdle() }
    private fun tap(text: String) { compose.onNodeWithText(text).performClick(); settle() }

    private fun openBills() {
        val b = FakeBackend()
        b.billsServer = FakeBillsServer(listOf(FakeBillCard("p", "Phone", start = YearMonth(2026, 11))))
        b.setSeenGuides(listOf(Me.GUIDE_BILLS))
        val budgets = BudgetsViewModel(b.budgets, b.overview, b.connectionsRepo, b.clock, b.goals)
        val goals = GoalsViewModel(b.goals, b.connectionsRepo, b.clock, PlaidLinkController(b.connectionsRepo, MainScope()))
        val bills = BillsViewModel(b.bills, b.labelsRepo, b.session, b.clock)
        compose.setContent { QualitySpendTheme { BudgetsRoute({}, {}, {}, { _, _ -> }, budgets, goals, bills) } }
        settle()
        tap("Bills")
    }

    @Test fun `switching to Spending and back ends editing`() {
        openBills()
        compose.onNodeWithContentDescription("Edit bills").performClick()
        settle()
        compose.onNodeWithContentDescription("Done editing bills").assertExists()
        tap("Spending")
        tap("Bills")
        compose.onNodeWithContentDescription("Edit bills").assertExists()
        compose.onNodeWithText("Add a bill").assertDoesNotExist()
    }

    @Test fun `the whole Edit button answers a tap, at least 48dp of it`() {
        openBills()
        val dp = compose.density.density
        val b = compose.onNodeWithContentDescription("Edit bills").fetchSemanticsNode()
        val width = compose.onRoot().fetchSemanticsNode().size.width
        val y = b.positionInRoot.y + b.size.height / 2
        // Real touches, every 2dp in from the screen's edge.
        val hits = (0..40).map { width - 1 - it * 2 * dp }.filter { x ->
            compose.onRoot().performTouchInput { down(Offset(x, y)); up() }
            settle()
            val on = runCatching { compose.onNodeWithContentDescription("Done editing bills").assertExists() }.isSuccess
            if (on) { compose.onNodeWithContentDescription("Done editing bills").performClick(); settle() }
            on
        }
        val left = b.positionInRoot.x; val right = left + b.size.width
        val said = "screen ${width / dp}, button ${left / dp}..${right / dp}, tappable ${hits.lastOrNull()?.div(dp)}..${hits.firstOrNull()?.div(dp)}"
        assertTrue(hits.isNotEmpty() && hits.first() >= right - 3 * dp && hits.last() <= left + 3 * dp && right - left >= 48 * dp, said)
    }
}
