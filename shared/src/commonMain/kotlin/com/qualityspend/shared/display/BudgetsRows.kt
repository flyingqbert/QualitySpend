package com.qualityspend.shared.display

import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minusMonth
import kotlinx.datetime.plusMonth

/** A category with spending but no budget: "Track only · no budget". */
data class TrackOnlyRow(val categoryId: String, val name: String, val spent: String, val swatchSlot: Int? = null)

/** One row under the spending bar, in bar order (most spent first): a budgeted row or a no-budget one. */
data class BudgetsLine(
    val categoryId: String,
    /** Its piece of the bar: the category id, or [SpendSegment.OTHER] for the gray piece. */
    val segmentKey: String,
    val budget: BudgetRowModel? = null,
    val trackOnly: TrackOnlyRow? = null,
)

/** One piece of the spending bar. [weight] is its share (0..1). */
data class SpendSegmentModel(val key: String, val colorSlot: Int?, val weight: Float, val text: String)

/** What Budgets › Spending shows for a loaded month (Android and iOS). */
data class BudgetsContent(
    /** "$34.99", null when nothing is uncategorized. */
    val uncategorizedAmount: String?,
    /** "Not in any budget · 1 transaction" */
    val uncategorizedCaption: String,
    val rows: List<BudgetRowModel>,
    val trackOnly: List<TrackOnlyRow>,
    /** [rows] and [trackOnly] together, most spent first: the spending bar's order. */
    val lines: List<BudgetsLine>,
    /** The spending bar, most spent first; empty when nothing was spent. */
    val segments: List<SpendSegmentModel>,
    /** "$2,184" spent in categories this month. */
    val spentText: String,
    /** [segments] with only categories with a budget above $0 (the "Only categories with budgets" switch); empty when none spent. */
    val budgetedSegments: List<SpendSegmentModel>,
    /** [spentText] for [budgetedSegments]. */
    val budgetedSpentText: String,
    /** The Total budget card above the spending bar; null when the month has no budgets (or all are $0). */
    val totalBudget: TotalBudgetModel?,
    /** The month switcher's subtitle: "2 days left", "Last day", or null for another month. */
    val daysLeftText: String?,
)

/**
 * Budgets › Spending's Total budget card (design/total-budget/plan.md §3a). Every amount is [BudgetMonthSummary]'s:
 * total and left are this month's budgets only (no rollover carry-in), so the rows' remainders below can add up to
 * more or less than [leftText].
 */
data class TotalBudgetModel(
    /** "$2,184.37" spent in budgeted categories ($0 budgets included). */
    val spentText: String,
    /** "of $2,800 · 78%" */
    val ofText: String,
    /** "$615.63 left" or "Over by $12.00" */
    val leftText: String,
    val over: Boolean,
    val progress: Float,
    val percent: Int,
    /** "Sum of all 7 category budgets" | "Only Groceries has a budget", maybe + [TOTAL_BUDGET_UNCOUNTED]. Plain text. */
    val caption: String,
    /** "Total budget, November 2026" */
    val barLabel: String,
    /** "78% of budget used, $615.63 left" */
    val barState: String,
    /** "$2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets." */
    val accessibilityText: String,
)

/** Appended to [totalBudgetCaption] when a category without a budget has spending. */
const val TOTAL_BUDGET_UNCOUNTED = ". Spending in categories without a budget isn't counted."

/**
 * The Total budget card's caption. N = lines budgeted above $0 (a $0 budget adds nothing to the sum): N ≥ 2 → "Sum of
 * all N category budgets", N = 1 → "Only <name> has a budget" (the name as stored, never through a format string).
 * Adds [TOTAL_BUDGET_UNCOUNTED] when a no-budget line has spending (Uncategorized isn't a line). Null when N = 0.
 */
fun totalBudgetCaption(lines: List<BudgetLine>): String? {
    val budgeted = lines.filter { (it.budget?.cents ?: 0L) > 0L }
    val head = when (budgeted.size) {
        0 -> return null
        1 -> "Only " + budgeted.single().categoryName + " has a budget"
        else -> "Sum of all " + budgeted.size + " category budgets"
    }
    val uncounted = lines.any { it.budget == null && it.spent.cents > 0 }
    return if (uncounted) head + TOTAL_BUDGET_UNCOUNTED else head
}

/** The Total budget card for this month, or null without budgets ([hasBudgets]). Copies [summary]; no new money math. */
fun BudgetMonth.totalBudgetModel(today: LocalDate): TotalBudgetModel? {
    if (!hasBudgets) return null
    val caption = totalBudgetCaption(lines) ?: return null
    val s = summary(today)
    val a11yCaption = if (caption.endsWith(".")) caption else "$caption."
    return TotalBudgetModel(
        spentText = s.spentText,
        ofText = s.ofText,
        leftText = s.leftText,
        over = s.over,
        progress = s.progress,
        percent = s.percent,
        caption = caption,
        barLabel = "Total budget, " + s.title,
        barState = "${s.percent}% of budget used, ${s.leftText}",
        accessibilityText = s.spentText + " of " + totalBudget.formatShort() + ", " + s.percent + "%, " + s.leftText + ". " + a11yCaption,
    )
}

fun BudgetMonth.budgetsContent(today: LocalDate, uncategorizedCount: Int?): BudgetsContent {
    val rows = budgetedLines.map { line ->
        val d = line.display()
        BudgetRowModel(
            d.name, d.spentText, d.ofText.orEmpty(), d.statusText, d.status == BudgetStatus.Over, d.progress, d.percent ?: 0, d.rollover,
            categoryId = line.categoryId, swatch = true, swatchSlot = line.colorSlot,
        )
    }
    val trackOnly = lines.filter { it.budget == null }.map { TrackOnlyRow(it.categoryId, it.categoryName, it.spent.format(), it.colorSlot) }
    return BudgetsContent(
        uncategorizedAmount = uncategorized.takeIf { !it.isZero }?.format(),
        uncategorizedCaption = uncategorizedCaption(uncategorizedCount ?: 0),
        rows = rows,
        trackOnly = trackOnly,
        lines = linesBySpent().map { line ->
            val key = if (line.colorSlot != null) line.categoryId else SpendSegment.OTHER
            BudgetsLine(line.categoryId, key, budget = rows.firstOrNull { it.categoryId == line.categoryId }, trackOnly = trackOnly.firstOrNull { it.categoryId == line.categoryId })
        },
        segments = spendingSegments().map { SpendSegmentModel(it.key, it.colorSlot, it.share, it.text) },
        spentText = categoriesSpentText(),
        budgetedSegments = spendingSegments(budgetedOnly = true).map { SpendSegmentModel(it.key, it.colorSlot, it.share, it.text) },
        budgetedSpentText = categoriesSpentText(budgetedOnly = true),
        totalBudget = totalBudgetModel(today),
        daysLeftText = summary(today).daysLeftText,
    )
}

/** One category on Edit budgets: its typed monthly amount ("" = no budget, track only) and rollover. */
data class BudgetEditRow(val id: String, val name: String, val amountText: String, val rollover: Boolean, val error: Boolean = false) {
    /** Empty is fine (no budget); anything else must be a non-negative amount. */
    val amountInvalid: Boolean get() = amountText.isNotBlank() && Money.parse(amountText)?.takeIf { !it.isNegative } == null
    /** The typed amount; null = no budget. */
    val budget: Money? get() = if (amountText.isBlank()) null else Money.parse(amountText)
    /** Rollover needs a budget: off and disabled without one. */
    val hasBudget: Boolean get() = amountText.isNotBlank()
    /** Whether saving this row changes the category's monthly budget. */
    fun budgetDiffers(category: Category): Boolean = budget != category.monthlyBudget
}

/** Edit budgets' rows: live categories in their order, with today's amounts. */
fun budgetEditRows(categories: List<Category>): List<BudgetEditRow> =
    categories.filterNot { it.archived }.sortedBy { it.position }
        .map { BudgetEditRow(it.id, it.name, it.monthlyBudget?.toPlainString().orEmpty(), it.rollover) }

/** The Budgets month switcher (Swift can't reach kotlinx-datetime's YearMonth arithmetic). */
object MonthSteps {
    fun previous(month: YearMonth): YearMonth = month.minusMonth()
    fun next(month: YearMonth): YearMonth = month.plusMonth()
    /** Budgets looks one month ahead at most (next month's budgets can be set early). */
    fun canGoNext(month: YearMonth, today: LocalDate): Boolean = month < YearMonth(today.year, today.month).plusMonth()
    /** Before this month (Bills locks these until tapped open). */
    fun isPast(month: YearMonth, today: LocalDate): Boolean = month < YearMonth(today.year, today.month)
}
