package com.qualityspend.app.ui.designsystem.components

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.InviteCodes
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Text fields whose caller's value comes back late, as it does through a view model. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class TypingTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() { shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java)) }
    }).around(compose)

    private var value by mutableStateOf("")
    /** What the view model has, at once; [value] shows it [late] ms later. */
    private var model = ""
    private var answering = true

    private fun show(late: Long = 100, search: Boolean = false, clean: (String) -> String = { it }, rewrite: (String) -> String = { it }) {
        compose.setContent {
            val scope = rememberCoroutineScope()
            val change = { t: String ->
                model = rewrite(t)
                val answer = model
                if (!answering) Unit else if (late == 0L) value = answer else { scope.launch { delay(late); value = answer }; Unit }
            }
            QualitySpendTheme {
                if (search) QsSearchField(value, change, label = "Field") else QsTextField(value, change, label = "Field", clean = clean)
            }
        }
        compose.mainClock.autoAdvance = false
    }

    private val field get() = compose.onNodeWithContentDescription("Field")
    private val shown get() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun pause(ms: Long) { compose.mainClock.advanceTimeBy(ms); compose.waitForIdle() }
    /** A key every [gap] ms: less than an answer takes. */
    private fun keys(text: String, gap: Long = 32) = text.forEach { field.performTextInput(it.toString()); pause(gap) }
    private fun outside(text: String) { compose.runOnUiThread { model = text; value = text; Snapshot.sendApplyNotifications() }; pause(48) }

    @Test fun `fast typing keeps every letter`() {
        show()
        keys("Minimum")
        assertEquals("Minimum", shown)
        pause(2_000)
        assertEquals(listOf("Minimum", "Minimum", "Minimum"), listOf(shown, model, value))
    }

    @Test fun `so does the search field`() {
        show(search = true)
        keys("Mortgage")
        pause(2_000)
        assertEquals("Mortgage" to "Mortgage", shown to model)
    }

    @Test fun `a change from outside shows at once, and typing goes on from it`() {
        show()
        keys("Gas")
        pause(2_000)
        outside("Natural gas")
        assertEquals("Natural gas", shown)
        keys("!!")
        pause(2_000)
        assertEquals("Natural gas!!" to "Natural gas!!", shown to model)
    }

    @Test fun `a clear after a save shows, also right after the last key`() {
        show()
        keys("Gas")
        pause(2_000)
        outside("")
        assertEquals("", shown)
        // Cleared before the last keys came back: the caller's value never changes, so the field goes back by itself.
        compose.runOnUiThread { answering = false }
        keys("ab")
        assertEquals("ab", shown)
        pause(2_000)
        assertEquals("", shown)
    }

    @Test fun `text the caller rewrites ends as the caller has it`() {
        show(rewrite = { t -> t.filter(Char::isDigit).take(3) })
        keys("1a2.345")
        pause(2_000)
        assertEquals("123" to "123", shown to value)
        // The caller's value doesn't change for a refused key, so the field has to go back by itself.
        keys("x")
        pause(2_000)
        assertEquals("123", shown)
    }

    @Test fun `a caller that answers at once can rewrite each key`() {
        show(late = 0, rewrite = { it.uppercase() })
        keys("ab")
        assertEquals("AB", shown)
    }

    @Test fun `clean never shows what it refuses`() {
        show(clean = { t -> t.filter(Char::isDigit).take(2) })
        val all = mutableListOf<String>()
        "1a2.3".forEach { keys(it.toString()); all += shown }
        assertEquals(listOf("1", "1", "12", "12", "12"), all)
        pause(2_000)
        assertEquals("12" to "12", shown to model)
    }

    @Test fun `an invite code gets its dash while typing fast`() {
        show(clean = InviteCodes::typed)
        keys("abcdefgh")
        pause(2_000)
        assertEquals("ABCD-EFGH" to "ABCD-EFGH", shown to model)
    }
}
