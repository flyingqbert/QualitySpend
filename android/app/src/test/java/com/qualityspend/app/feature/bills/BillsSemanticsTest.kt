package com.qualityspend.app.feature.bills

import android.app.Application
import android.content.ComponentName
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.model
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillLabelUse
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.core.Loadable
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

/** Bills with TalkBack: suggestions are one stop each, can be skipped, and hiding one moves on to the next. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class BillsSemanticsTest {
    private val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        }
    }).around(compose)

    private val december = YearMonth(2026, 12)
    private val phone = BillCard("p", "Phone", BillKind.Bill, null, null, paid = false, fromLabel = false, labelId = "l", labelName = "Bill: Phone")
    private val month = BillMonth(
        december, listOf(phone), balanceBefore = null,
        suggestions = listOf(BillSuggestion("gas", "Gas"), BillSuggestion("tv", "TV")),
        labelUse = listOf(BillLabelUse("l", "p", "Phone", inUse = true)),
    )

    private val editing = BillsLocal(editing = BillsEditing(december, setOf(BillKind.Bill)))

    private fun state(local: BillsLocal = BillsLocal()) = billsUiState(Loadable(month), listOf(Label("l", "Bill: Phone")), local, december, december)

    private fun SemanticsNodeInteraction.custom(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        compose.runOnIdle { assertTrue(action.action()) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test fun `a suggestion is one stop that adds, with hiding as its action`() {
        val actions = mutableListOf<BillsAction>()
        compose.setContent { QualitySpendTheme { Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { BillsContent(state(editing), actions::add) } } }
        compose.onNodeWithText("Add").assertDoesNotExist()
        compose.onNodeWithContentDescription("Gas, suggested bill").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("Gas, suggested bill").custom("Hide suggestion")
        assertEquals(listOf(BillsAction.AddSuggestion("gas"), BillsAction.HideSuggestion("gas")), actions)
        compose.onNodeWithContentDescription("TV, suggested bill").assertIsFocused()
        // The last one: on to Add a bill.
        compose.onNodeWithContentDescription("TV, suggested bill").custom("Hide suggestion")
        compose.onNodeWithText("Add a bill").assertIsFocused()
    }

    @Test fun `the Suggested heading skips to Add a bill, and section titles say their total`() {
        compose.setContent { QualitySpendTheme { Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) { BillsContent(state(editing), {}) } } }
        val heading = compose.onNodeWithText("Suggested")
        assertTrue(SemanticsProperties.Heading in heading.fetchSemanticsNode().config)
        heading.custom("Skip suggestions")
        compose.onNodeWithText("Add a bill").assertIsFocused()
        assertTrue(SemanticsProperties.Heading in compose.onNodeWithContentDescription("Bills, \$0.00").fetchSemanticsNode().config)
        compose.onNodeWithContentDescription("About bill cards").assertExists()
        compose.onNodeWithContentDescription("Hide all suggestions").assertExists()
        // A card is a button that says what it opens.
        compose.onNodeWithContentDescription(phone.model().accessibilityText).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun `a label in use says so and can't be picked`() {
        val tv = phone.copy(typeId = "t", name = "TV", labelId = null, labelName = null)
        val sheet = BillSheetState(tv, december, setup = BillAddResult.New, loading = false)
        compose.setContent { QualitySpendTheme { BillsSheets(state(BillsLocal(sheet = sheet)), {}, asSheet = false) } }
        compose.onNodeWithContentDescription("Bill: Phone, in use, fills in Phone").assertIsNotEnabled()
        compose.onNodeWithText("Create \"Bill: TV\"").assertExists()
    }
}
