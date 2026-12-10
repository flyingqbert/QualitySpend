package com.qualityspend.app.feature.retirement

import com.qualityspend.shared.display.RetirementSheet
import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.feature.overview.RetirementCard
import com.qualityspend.app.feature.overview.retirementCard
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth

/**
 * Hide balances, TalkBack on the real tree: with every Retirement group masked (and the Overview card), no node TalkBack
 * would read says "•" or a dollar amount, and each group's Eye is a "Show amounts" button (the Overview card's is a
 * custom action on its one node).
 */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class RetirementHiddenSemanticsTest {
    private val compose = createComposeRule()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private val data = FakeQualitySpendData()

    private fun hidden(local: RetirementLocal = RetirementLocal()) =
        retirementUiState(Loadable(data.retirement), YearMonth(2026, 12), TimeZone.UTC, local, hideBalances = true)

    @Test fun `masked Retirement speaks no bullets or amounts, one Eye per group`() {
        compose.setContent {
            QualitySpendTheme { RetirementScreen(hidden(RetirementLocal(showTable = true)), onBack = {}, onAction = {}, sheetsInline = true) }
        }
        val nodes = spokenNodes()
        assertTrue(nodes.any { "hidden" in it }, nodes.joinToString("\n"))
        // Chart, Matt, Kelly, Together, dock.
        assertEquals(5, nodes.count { it == "Show amounts" }, nodes.joinToString("\n"))
    }

    @Test fun `masked person settings speak no bullets or amounts`() {
        val sheet = hidden(RetirementLocal(sheet = RetirementSheet.Settings(PERSON_MATT))).sheet!!
        compose.setContent { QualitySpendTheme { Column { RetirementSheetContent(sheet, {}, asSheet = false) } } }
        val nodes = spokenNodes()
        assertTrue(nodes.any { it.startsWith("Balance today, hidden") }, nodes.joinToString("\n"))
    }

    @Test fun `masked Overview card - one node, custom action, nothing leaked`() {
        val card = retirementCard(data.retirement, data.today, hideBalances = true)!!
        var toggled = 0
        compose.setContent { QualitySpendTheme { RetirementCard(card, onOpen = {}, onAddPerson = {}, onTogglePeek = { toggled++ }) } }
        spokenNodes()
        val node = compose.onRoot().fetchSemanticsNode().allNodes().first { it.config.getOrNull(SemanticsActions.CustomActions) != null }
        val action = node.config[SemanticsActions.CustomActions].single()
        assertEquals("Show amounts", action.label)
        assertTrue(node.children.isEmpty(), "the Eye is folded into the card for TalkBack")
        compose.runOnIdle { action.action() }
        assertEquals(1, toggled)
    }

    /** What TalkBack reads for each merged node (its description, else its text); fails on a bullet or an amount. */
    private fun spokenNodes(): List<String> {
        val spoken = compose.onRoot().fetchSemanticsNode().allNodes().mapNotNull { n ->
            val desc = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
            val text = n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ")
            desc.ifEmpty { text }.ifEmpty { null }
        }
        spoken.forEach {
            if ("•" in it) fail("TalkBack would read a bullet: \"$it\"")
            // The assumptions' copy says "ends at $0" (a rule, not an amount).
            if (Regex("\\$(?!0\\b)\\d").containsMatchIn(it)) fail("TalkBack would read an amount: \"$it\"")
        }
        return spoken
    }

    private fun SemanticsNode.allNodes(): List<SemanticsNode> = listOf(this) + children.flatMap { it.allNodes() }
}
