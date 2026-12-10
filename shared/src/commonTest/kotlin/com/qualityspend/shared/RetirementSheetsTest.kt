package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.RetirementField
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.shared.display.RetirementWizardContent
import com.qualityspend.shared.display.retirementDeleteText
import com.qualityspend.shared.display.retirementSheetUi
import com.qualityspend.shared.display.retirementWizardView
import com.qualityspend.shared.display.withTapFieldsOf
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Retirement sheets and the Add person steps as both apps draw them. */
class RetirementSheetsTest {
    private val data = FakeQualitySpendData()
    private val r = data.retirement
    private val matt = data.retirementMatt
    private val today = YearMonth(2026, 12)

    private fun ui(sheet: RetirementSheet) = retirementSheetUi(sheet, r, r.settings, today, TimeZone.UTC, hideBalances = false)

    @Test fun `settings list every answer in order`() {
        val s = assertIs<RetirementSheetUi.Settings>(ui(RetirementSheet.Settings(matt.id)))
        assertEquals("${matt.name}'s settings", s.title)
        assertEquals(RetirementField.entries, s.rows.map { it.field })
        assertEquals("Money needs to last", s.rows.last().title)
        assertTrue(s.rows.last().value.startsWith("${matt.retirementYears} years · to "))
    }

    @Test fun `a sheet about someone deleted elsewhere closes`() {
        assertNull(ui(RetirementSheet.Settings("gone")))
        assertNull(ui(RetirementSheet.Stop("gone")))
        assertNull(retirementDeleteText(r, r.settings, "gone", today, AmountVisibility.Shown))
    }

    @Test fun `editors go back to settings, the card's balance sheet doesn't`() {
        assertEquals(matt.id, RetirementSheet.Balance(matt.id, "1", fromSettings = true).editorOf)
        assertNull(RetirementSheet.Balance(matt.id, "1", fromSettings = false).editorOf)
        assertNull(RetirementSheet.Settings(matt.id).editorOf)
    }

    @Test fun `deleting the last person says the plan will be empty`() {
        val alone = r.copy(people = listOf(matt))
        assertEquals("The plan will be empty. This can't be undone.", retirementDeleteText(alone, r.settings, matt.id, today, AmountVisibility.Shown)!!.body)
    }

    @Test fun `undo restores only the tap fields`() {
        val before = matt.toDraft()
        val now = before.copy(name = "Matthew", balance = Money(100), retirementYears = 40, withdrawalAge = 65)
        val undone = now.withTapFieldsOf(before)
        assertEquals(before.copy(name = "Matthew", balance = Money(100)), undone)
    }

    @Test fun `a later wizard step without a birth month shows step 1`() {
        val v = retirementWizardView(RetirementWizardAnswers(step = RetirementWizardStep.Years), RetirementSettings(), today)
        assertEquals("Step 1 of 5", v.stepLabel)
        assertTrue(v.closes)
        assertIs<RetirementWizardContent.Who>(v.content)
    }
}
