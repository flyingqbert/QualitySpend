package com.qualityspend.shared

import com.qualityspend.shared.display.RULES_SEARCH_MIN
import com.qualityspend.shared.display.RuleRowModel
import com.qualityspend.shared.display.filterRuleRows
import com.qualityspend.shared.display.showsRuleSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Rules screen's search: condition, category and labels, every word, case and quotes ignored. */
class RulesFilterTest {
    private fun row(n: Int, condition: String, category: String?, vararg labels: String) =
        RuleRowModel("r$n", n, condition, category, labels.toList(), enabled = true, canMoveUp = n > 1, canMoveDown = true)

    private val rows = listOf(
        row(1, "Merchant contains “Costco”", "Groceries"),
        row(2, "Merchant is “Wayzata Public Schools”", null, "Kids"),
        row(3, "Amount is more than $100", "Household", "Reimbursable"),
        row(4, "Merchant starts with “Trader Joe's”", "Groceries"),
    )

    private fun ids(query: String) = filterRuleRows(rows, query).map { it.id }

    @Test fun `a blank search shows every rule`() {
        assertEquals(rows, filterRuleRows(rows, ""))
        assertEquals(rows, filterRuleRows(rows, "   "))
    }

    @Test fun `matches the condition, category or a label, ignoring case`() {
        assertEquals(listOf("r1"), ids("costco"))
        assertEquals(listOf("r1", "r4"), ids("GROCERIES"))
        assertEquals(listOf("r2"), ids("kids"))
        assertEquals(listOf("r3"), ids("$100"))
        assertEquals(listOf("r1", "r2", "r4"), ids("merchant"))
    }

    @Test fun `every word must match, anywhere in the row`() {
        assertEquals(listOf("r4"), ids("  trader   groceries "))
        assertEquals(emptyList(), ids("costco household"))
    }

    @Test fun `quote marks are ignored, apostrophes are not`() {
        assertEquals(listOf("r1"), ids("\"costco\""))
        assertEquals(listOf("r1"), ids("“Costco”"))
        assertEquals(listOf("r4"), ids("joe's"))
        assertEquals(rows.map { it.id }, ids("\"")) // only quotes: a blank search
    }

    @Test fun `filtered rows keep their run numbers`() {
        assertEquals(listOf(1, 4), filterRuleRows(rows, "groceries").map { it.number })
    }

    @Test fun `the search box shows from RULES_SEARCH_MIN rules, or while a search is typed`() {
        assertFalse(showsRuleSearch(RULES_SEARCH_MIN - 1, ""))
        assertTrue(showsRuleSearch(RULES_SEARCH_MIN, ""))
        assertTrue(showsRuleSearch(1, "cost"))
        assertFalse(showsRuleSearch(1, "  "))
    }
}
