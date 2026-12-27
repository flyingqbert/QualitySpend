package com.qualityspend.shared

import com.qualityspend.shared.display.SpendSegment
import com.qualityspend.shared.display.budgetsContent
import com.qualityspend.shared.display.categoriesSpentText
import com.qualityspend.shared.display.countsAsBudgeted
import com.qualityspend.shared.display.spendingSegments
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Budgets' "Only categories with budgets" switch: the spending bar of budgeted categories only (budget above $0). */
class BudgetedSpendingBarTest {
    private val nov = FakeQualitySpendData().budget
    private val template = nov.lines.first()

    private fun line(id: String, name: String, budget: Long?, spent: Long, slot: Int?) = template.copy(
        categoryId = id, categoryName = name, budget = budget?.let(::Money), carryIn = Money.ZERO, spent = Money(spent),
        remaining = budget?.let { Money(it - spent) }, rollover = false, colorSlot = slot, figures = null,
    )

    private fun month(vararg lines: BudgetLine) = nov.copy(lines = lines.toList(), figures = null)

    private val mixed = month(
        line("groceries", "Groceries", 60_000, 30_000, 0),
        line("dining", "Dining out", 20_000, 10_000, 1),
        line("gifts", "Gifts", null, 50_000, 2),
        line("coffee", "Coffee", 0, 5_000, 3),
        line("pets", "Pets", 5_000, 10_000, null),
        line("travel", "Travel", 10_000, 0, 4),
    )

    @Test fun `a budget above zero counts as budgeted, none or zero does not`() {
        assertEquals(listOf(true, true, false, false, true, true), mixed.lines.map { it.countsAsBudgeted })
    }

    @Test fun `budgeted only drops no-budget and zero-budget lines and shares the budgeted total`() {
        val segs = mixed.spendingSegments(budgetedOnly = true)
        assertEquals(listOf("groceries", "dining", SpendSegment.OTHER), segs.map { it.key })
        listOf(0.6f, 0.2f, 0.2f).zip(segs).forEach { (want, seg) -> assertEquals(want, seg.share, 0.0001f) }
        assertEquals(1f, segs.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
        assertEquals("Groceries · \$300.00 · 60% of budgeted spending", segs[0].text)
        assertEquals("Dining out · \$100.00 · 20% of budgeted spending", segs[1].text)
        assertEquals("Other · \$100.00 · 20% of budgeted spending · 1 category", segs[2].text)
        assertEquals("\$500", mixed.categoriesSpentText(budgetedOnly = true))
    }

    @Test fun `off is every category, as before`() {
        val segs = mixed.spendingSegments()
        assertEquals(listOf("gifts", "groceries", "dining", "coffee", SpendSegment.OTHER), segs.map { it.key })
        assertTrue(segs.all { it.text.contains(" of spending") && !it.text.contains("budgeted") })
        assertEquals("\$1,050", mixed.categoriesSpentText())
    }

    @Test fun `nothing spent in budgeted categories is no pieces`() {
        val none = month(line("gifts", "Gifts", null, 50_000, 0), line("coffee", "Coffee", 0, 5_000, 1), line("travel", "Travel", 10_000, 0, 2))
        assertTrue(none.spendingSegments(budgetedOnly = true).isEmpty())
        assertEquals("\$0", none.categoriesSpentText(budgetedOnly = true))
        assertFalse(none.spendingSegments().isEmpty())
    }

    @Test fun `Budgets content carries both bars`() {
        val c = mixed.budgetsContent(LocalDate(2026, 11, 28), uncategorizedCount = null)
        assertEquals(listOf("groceries", "dining", SpendSegment.OTHER), c.budgetedSegments.map { it.key })
        assertEquals("\$500", c.budgetedSpentText)
        assertEquals(5, c.segments.size)
    }
}
