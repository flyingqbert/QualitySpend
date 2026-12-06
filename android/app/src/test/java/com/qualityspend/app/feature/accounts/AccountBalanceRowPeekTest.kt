package com.qualityspend.app.feature.accounts

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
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
        // The Eye sits right against the 18dp chevron: tap its centre.
        compose.onNodeWithContentDescription(rowLabel).performTouchInput {
            click(Offset(width - (18 + 24).dp.toPx(), centerY))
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
