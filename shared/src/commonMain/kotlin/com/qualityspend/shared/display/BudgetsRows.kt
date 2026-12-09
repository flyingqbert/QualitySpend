package com.qualityspend.shared.display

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
    /** "$2,184.37 of $2,800 · 78% · 2 days left" */
    val summaryLine: String,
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
)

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
        summaryLine = summary(today).line,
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
