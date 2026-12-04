package com.qualityspend.shared

import com.qualityspend.shared.display.RuleProblem
import com.qualityspend.shared.display.normalized
import com.qualityspend.shared.display.operators
import com.qualityspend.shared.display.problems
import com.qualityspend.shared.display.saveValue
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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

    @Test fun `saveValue trims, sends an amount as 50_00, and is null when Save is refused`() {
        assertEquals("Costco", merchant.copy(value = "  Costco ").saveValue())
        assertEquals("50.00", amount.copy(value = " $50 ").saveValue())
        assertEquals("1200.50", amount.copy(value = "$1,200.5").saveValue())
        assertNull(amount.copy(value = "abc").saveValue())
        assertNull(merchant.copy(categoryId = null).saveValue())
    }

    @Test fun `operators per field, and normalize keeps the operator valid and clears the value on a new field`() {
        assertEquals(listOf(RuleOp.GreaterThan, RuleOp.LessThan, RuleOp.Is), RuleField.Amount.operators())
        assertEquals(listOf(RuleOp.Is), RuleField.Account.operators())
        val toAmount = merchant.copy(field = RuleField.Amount).normalized(RuleField.Merchant)
        assertEquals(RuleOp.GreaterThan, toAmount.op)
        assertEquals("", toAmount.value)
        // Same field: the value stays; a just-opened editor (no previous field) keeps it too.
        assertEquals(merchant, merchant.normalized(RuleField.Merchant))
        assertEquals("Costco", merchant.copy(field = RuleField.Account).normalized(null).value)
        assertEquals(RuleOp.Is, merchant.copy(field = RuleField.Account).normalized(null).op)
    }
}
