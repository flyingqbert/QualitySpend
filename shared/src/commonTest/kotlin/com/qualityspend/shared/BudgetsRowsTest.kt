package com.qualityspend.shared

import com.qualityspend.shared.display.TOTAL_BUDGET_UNCOUNTED
import com.qualityspend.shared.display.budgetsContent
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.totalBudgetCaption
import com.qualityspend.shared.display.totalBudgetModel
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Budgets › Spending's Total budget card and month subtitle (design/total-budget/plan.md §3a, §7). */
class BudgetsRowsTest {
    private val data = FakeQualitySpendData()
    private val today = data.today
    private val nov = data.budget

    /** [lines] with the month's total budget as the server sends it: the sum of the lines' budgets. */
    private fun month(lines: List<BudgetLine>): BudgetMonth =
        nov.copy(lines = lines, totalBudget = Money(lines.sumOf { it.budget?.cents ?: 0L }))

    private fun BudgetLine.noBudget(spent: Long = 0) = copy(budget = null, remaining = null, spent = Money(spent), rollover = false)

    private fun extra(id: String, name: String, budget: Long?, spent: Long) = nov.lines.first().copy(
        categoryId = id, categoryName = name, budget = budget?.let(::Money), carryIn = Money.ZERO, spent = Money(spent),
        remaining = budget?.let { Money(it - spent) }, rollover = false, colorSlot = null,
    )

    @Test fun `november card copies the summary`() {
        val card = assertNotNull(nov.totalBudgetModel(today))
        val s = nov.summary(today)
        assertEquals("$2,184.37", card.spentText)
        assertEquals("of $2,800 · 78%", card.ofText)
        assertEquals("$615.63 left", card.leftText)
        assertEquals(listOf<Any>(s.spentText, s.ofText, s.leftText, s.over, s.progress, s.percent), listOf(card.spentText, card.ofText, card.leftText, card.over, card.progress, card.percent))
        assertEquals("Sum of all 7 category budgets", card.caption)
        assertEquals("Total budget, November 2026", card.barLabel)
        assertEquals("78% of budget used, $615.63 left", card.barState)
        assertEquals("$2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets.", card.accessibilityText)
        val content = nov.budgetsContent(today, 1)
        assertEquals(card, content.totalBudget)
        assertEquals("2 days left", content.daysLeftText)
    }

    @Test fun `over budget reads over by`() {
        val m = month(nov.lines.map { if (it.categoryId == FakeQualitySpendData.CAT_DINING) it.copy(spent = Money(120_000), remaining = Money(-85_000)) else it })
        val card = assertNotNull(m.totalBudgetModel(today))
        assertTrue(card.over)
        assertEquals(m.summary(today).leftText, card.leftText)
        assertTrue(card.leftText.startsWith("Over by "))
        assertEquals(1f, card.progress)
    }

    @Test fun `rollover carry-in stays out of the card`() {
        val m = month(nov.lines.map {
            when (it.categoryId) {
                FakeQualitySpendData.CAT_GROCERIES -> it.copy(carryIn = Money(12_000), remaining = Money(it.remaining!!.cents + 12_000))
                FakeQualitySpendData.CAT_HOUSEHOLD -> it.copy(carryIn = Money(-4_000), remaining = Money(it.remaining!!.cents - 4_000))
                else -> it
            }
        })
        val card = assertNotNull(m.totalBudgetModel(today))
        assertEquals("$615.63 left", card.leftText)
        assertEquals(m.summary(today).leftText, card.leftText)
        val budgeted = m.lines.filter { it.budget != null }
        val rowsLeft = budgeted.sumOf { it.remaining!!.cents }
        val cardLeft = m.totalBudget.cents - m.spentInBudgeted.cents
        assertEquals(8_000L, rowsLeft - cardLeft)
        assertEquals(budgeted.sumOf { it.carryIn.cents }, rowsLeft - cardLeft)
    }

    @Test fun `a zero budget isn't counted but its spending is`() {
        val m = month(nov.lines + extra("cat-coffee", "Coffee", 0, 1_200))
        val card = assertNotNull(m.totalBudgetModel(today))
        assertEquals("Sum of all 7 category budgets", card.caption)
        assertEquals("$2,196.37", card.spentText)
        assertFalse(card.caption.endsWith(TOTAL_BUDGET_UNCOUNTED))
    }

    @Test fun `no card without budgets or with only zero budgets`() {
        val allZero = month(nov.lines.map { it.copy(budget = Money.ZERO, remaining = Money(-it.spent.cents)) })
        assertNull(allZero.totalBudgetModel(today))
        assertNull(allZero.budgetsContent(today, 1).totalBudget)
        val none = month(nov.lines.map { it.noBudget(it.spent.cents) })
        assertNull(none.totalBudgetModel(today))
        val content = none.budgetsContent(today, 1)
        assertNull(content.totalBudget)
        assertEquals("2 days left", content.daysLeftText)
    }

    @Test fun `one budget names it verbatim`() {
        val groceries = nov.lines.first { it.categoryId == FakeQualitySpendData.CAT_GROCERIES }
        val rest = nov.lines.filter { it !== groceries }.map { it.noBudget() }
        val single = month(listOf(groceries) + rest)
        assertEquals("Only Groceries has a budget", assertNotNull(single.totalBudgetModel(today)).caption)
        assertEquals(
            "$742.18 of $900, 82%, $157.82 left. Only Groceries has a budget.",
            single.totalBudgetModel(today)!!.accessibilityText,
        )

        val withSpending = month(listOf(groceries) + rest + extra("cat-kids2", "Kids & \"school\" 100%", null, 2_500))
        assertEquals("Only Groceries has a budget$TOTAL_BUDGET_UNCOUNTED", withSpending.totalBudgetModel(today)!!.caption)
        assertEquals(
            "Only Groceries has a budget. Spending in categories without a budget isn't counted.",
            withSpending.totalBudgetModel(today)!!.caption,
        )

        val odd = "50% off & \$5 \"deals\" %s %1\$s *Fun* — a very long category name that goes well past sixty characters"
        assertTrue(odd.length > 60)
        val oddOnly = month(listOf(groceries.copy(categoryName = odd)) + rest)
        assertEquals("Only $odd has a budget", oddOnly.totalBudgetModel(today)!!.caption)
    }

    @Test fun `suffix only when a no-budget category has spending`() {
        assertEquals("Sum of all 7 category budgets$TOTAL_BUDGET_UNCOUNTED", totalBudgetCaption(nov.lines + extra("cat-gifts", "Gifts", null, 9_748)))
        assertEquals("Sum of all 7 category budgets", totalBudgetCaption(nov.lines + extra("cat-travel", "Travel", null, 0)))
        // Uncategorized isn't a line: November has $34.99 uncategorized and no suffix.
        assertTrue(nov.uncategorized.cents > 0)
        assertEquals("Sum of all 7 category budgets", totalBudgetCaption(nov.lines))
        assertNull(totalBudgetCaption(nov.lines.map { it.noBudget(it.spent.cents) }))
    }

    @Test fun `days left for this month, the last day and a past month`() {
        assertEquals("2 days left", nov.budgetsContent(today, 1).daysLeftText)
        assertEquals("Last day", nov.budgetsContent(LocalDate(2026, 11, 30), 1).daysLeftText)
        val past = nov.budgetsContent(LocalDate(2026, 12, 1), 1)
        assertNull(past.daysLeftText)
        assertNotNull(past.totalBudget)
    }
}
