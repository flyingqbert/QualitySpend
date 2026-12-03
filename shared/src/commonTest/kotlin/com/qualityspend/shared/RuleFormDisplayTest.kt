package com.qualityspend.shared

import com.qualityspend.shared.display.RuleProblem
import com.qualityspend.shared.display.problems
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import kotlin.test.Test
import kotlin.test.assertEquals

/** The rule editor's Save check (the app maps each problem to its own error line). */
class RuleFormDisplayTest {
    private val merchant = RuleDraft(RuleField.Merchant, RuleOp.Contains, "Costco", categoryId = "cat")
    private val amount = RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "100", categoryId = "cat")

    @Test fun `a complete rule has no problems`() {
        assertEquals(emptyList(), merchant.problems())
        assertEquals(emptyList(), merchant.copy(categoryId = null, labelIds = listOf("kids")).problems())
        assertEquals(emptyList(), amount.problems())
        assertEquals(emptyList(), amount.copy(value = " 0 ").problems())
        assertEquals(emptyList(), amount.copy(value = "$12.50").problems())
    }

    @Test fun `blank value and missing then are both reported, in field order`() {
        assertEquals(listOf(RuleProblem.Value, RuleProblem.Then), RuleDraft(RuleField.Merchant, RuleOp.Contains, "  ").problems())
        assertEquals(listOf(RuleProblem.Value), amount.copy(value = "").problems()) // blank wins over Amount
        assertEquals(listOf(RuleProblem.Then), merchant.copy(categoryId = null).problems())
    }

    @Test fun `an amount rule needs a non-negative dollar amount`() {
        assertEquals(listOf(RuleProblem.Amount), amount.copy(value = "-5").problems())
        assertEquals(listOf(RuleProblem.Amount), amount.copy(value = "abc").problems())
        assertEquals(listOf(RuleProblem.Amount, RuleProblem.Then), amount.copy(value = "abc", categoryId = null).problems())
        // Other fields take any text.
        assertEquals(emptyList(), merchant.copy(value = "-5").problems())
    }
}
