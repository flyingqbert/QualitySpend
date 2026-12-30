package com.qualityspend.app.feature.accounts

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.rememberAmountPeek
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Money
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.experimental.categories.Category
import com.qualityspend.app.RobolectricTest
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Hide balances on the real Compose tree: the Eye is a nested button inside the row's own click target. Tapping the Eye
 * peeks (and doesn't open settings); tapping the row opens settings; TalkBack gets one node with a custom action and no
 * mask bullets or amounts.
 */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
// A plain Application: the app class starts Koin, once per process.
@Config(sdk = [36], application = Application::class)
class AccountBalanceRowPeekTest {
    private val compose = createComposeRule()

    /** createComposeRule hosts in ComponentActivity; register it test-side instead of shipping a test manifest. */
    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(compose)

    private val data = FakeQualitySpendData()

    private fun masked() = Hideable.of(true, peeking = false) { data.bcuVisa.balanceDisplay(visibility = it) }
    private fun peeked() = Hideable.of(true, peeking = true) { data.bcuVisa.balanceDisplay(visibility = it) }

    private var opened = 0
    private var toggled = 0

    private fun setRow(initial: Hideable<com.qualityspend.shared.display.AccountBalanceDisplay>): (Hideable<com.qualityspend.shared.display.AccountBalanceDisplay>) -> Unit {
        var item by mutableStateOf(initial)
        compose.setContent {
            QualitySpendTheme { AccountBalanceRow(item, onClick = { opened++ }, onTogglePeek = { toggled++ }) }
        }
        return { item = it }
    }

    private val rowLabel = "BCU Visa Signature ••4417, credit card, balance hidden, available hidden"

    @Test fun `tapping the Eye peeks and doesn't open settings`() {
        setRow(masked())
        // The Eye sits right against the 18dp chevron, 12dp from the row's end: tap its centre.
        compose.onNodeWithContentDescription(rowLabel).performTouchInput {
            click(Offset(width - (12 + 18 + 24).dp.toPx(), centerY))
        }
        assertEquals(1, toggled)
        assertEquals(0, opened)
    }

    @Test fun `tapping the row anywhere else opens settings`() {
        setRow(masked())
        compose.onNodeWithContentDescription(rowLabel).performTouchInput { click(Offset(24.dp.toPx(), centerY)) }
        compose.onNodeWithContentDescription(rowLabel).performClick()
        assertEquals(2, opened)
        assertEquals(0, toggled)
    }

    @Test fun `masked and peeked rows are the same height at 100 percent text`() {
        val update = setRow(masked())
        val before = compose.onNodeWithContentDescription(rowLabel).fetchSemanticsNode().size.height
        update(peeked())
        compose.waitForIdle()
        val after = compose.onNodeWithContentDescription("\$412.38", substring = true).fetchSemanticsNode().size.height
        assertTrue(before > 0)
        assertEquals(before, after)
    }

    @Test fun `one merged node - custom action toggles, no bullets or amounts spoken`() {
        val update = setRow(masked())
        val node = compose.onNodeWithContentDescription(rowLabel).fetchSemanticsNode()
        val spoken = node.config[SemanticsProperties.ContentDescription].joinToString()
        assertFalse("•" in spoken.replace(Regex("••\\d{4}"), ""), spoken)
        assertFalse(Regex("\\$\\d").containsMatchIn(spoken), spoken)
        assertTrue(node.children.isEmpty(), "the Eye is folded into the row for TalkBack")
        assertNull(node.config.getOrNull(SemanticsProperties.LiveRegion))
        val action = node.config[SemanticsActions.CustomActions].single()
        assertEquals("Show balance", action.label)
        compose.runOnIdle { action.action() }
        assertEquals(1, toggled)

        // Peeked: the real sentence, announced once (polite live region), and the action now hides.
        update(peeked())
        compose.waitForIdle()
        val peekedNode = compose.onNodeWithContentDescription("BCU Visa Signature ••4417", substring = true).fetchSemanticsNode()
        assertTrue("\$412.38" in peekedNode.config[SemanticsProperties.ContentDescription].joinToString())
        assertNotNull(peekedNode.config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals("Hide balance", peekedNode.config[SemanticsActions.CustomActions].single().label)
    }

    /** A balance alert for an account in a closed group: once the group opens, its row (off screen, in the last card) scrolls into view. */
    @Test fun `a balance alert scrolls to the row inside its group's card`() {
        val extra = listOf(
            data.bcuVisa.copy(id = "visa2", mask = "7710"), data.bcuVisa.copy(id = "visa3", mask = "7711"),
            Account("sav", "Savings", "1234", "depository", "savings", balance = Money(243_433)),
        )
        val connections = data.connections.map { if (it.id == data.bcu.id) it.copy(accounts = it.accounts + extra) else it }
        fun state(collapsed: Set<String>, reveal: String?) = accountsUiState(
            Loadable(connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now,
            hideBalances = false, collapsedGroups = collapsed,
        ).copy(revealAccountId = reveal)
        var state by mutableStateOf(state(setOf(AccountGroup.CheckingAndSavings.key), reveal = null))
        var revealed = 0
        compose.setContent {
            QualitySpendTheme {
                Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                    AccountsInQualitySpendSection(state, onManage = {}, onOpenAccount = {}, revealAccountId = state.revealAccountId, onRevealed = { revealed++ })
                }
            }
        }
        compose.onNodeWithContentDescription("Savings ••1234", substring = true).assertDoesNotExist()
        state = state(emptySet(), reveal = "sav")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Savings ••1234", substring = true).assertIsDisplayed()
        assertEquals(1, revealed)
    }

    @Test fun `ON_STOP masks everything`() {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        var masked = 0
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { rememberAmountPeek { masked++ } }
        }
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.runOnIdle { assertEquals(1, masked) }
    }

    private fun assertNull(value: Any?) = kotlin.test.assertNull(value)
}
