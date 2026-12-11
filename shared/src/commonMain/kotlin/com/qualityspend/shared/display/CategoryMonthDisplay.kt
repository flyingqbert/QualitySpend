package com.qualityspend.shared.display

import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.TransactionFilter
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

/** The top of one category's month (a Budgets row, opened): what was spent and how that sits in its budget. */
data class CategoryMonthSummary(
    /** "Spent in November 2026" (Budgets goes back further than a year). */
    val heading: String,
    /** "2 days left", null for another month. */
    val daysLeft: String?,
    /** "$389.40" */
    val spent: String,
    /** "of $350", or "Track only · no budget". */
    val caption: String,
    /** False = track only: no bar, percent or status. */
    val hasBudget: Boolean,
    val over: Boolean,
    /** 0..1, capped. */
    val progress: Float,
    /** "111% of budget" */
    val percentText: String,
    /** "Over by $39.40" / "$157.82 left" */
    val status: String,
    /** "Includes $50.00 carried over"; null without rollover money. */
    val carryIn: String?,
    /** The bar's screen-reader name and state: "Dining out budget", "Over by $39.40, 111% of budget". */
    val barLabel: String,
    val barState: String,
)

/** One category's purchases in one month: the screen a Budgets row opens. */
object CategoryMonthDisplay {
    const val TRACK_ONLY = "Track only · no budget"

    /** The purchases the category's budget line counts, so the rows add up to it. One page holds nearly every month. */
    fun filter(categoryId: String, month: YearMonth): TransactionFilter =
        TransactionFilter(month = month, categoryId = categoryId, pageSize = 200, spendingOnly = true)

    /**
     * [name] is only for a category the month has no line for (archived, nothing spent): it reads as $0.00 spent.
     */
    fun summary(budget: BudgetMonth, categoryId: String, name: String, today: LocalDate): CategoryMonthSummary {
        val line = budget.lines.firstOrNull { it.categoryId == categoryId }
            ?: BudgetLine(categoryId, name, budget = null, carryIn = Money.ZERO, spent = Money.ZERO, remaining = null, rollover = false)
        val d = line.display()
        val over = d.status == BudgetStatus.Over
        val percent = "${d.percent ?: 0}% of budget"
        return CategoryMonthSummary(
            heading = "Spent in ${Formatters.monthTitle(budget.month)}",
            daysLeft = Formatters.daysLeftText(budget.month, today),
            spent = d.spentText,
            caption = d.ofText ?: TRACK_ONLY,
            hasBudget = line.budget != null,
            over = over,
            progress = d.progress,
            percentText = percent,
            status = d.statusText,
            carryIn = d.carryInText,
            barLabel = "${d.name} budget",
            barState = if (over) "${d.statusText}, $percent" else "$percent used, ${d.statusText}",
        )
    }

    /** Rows by day, newest first; a split purchase shows this category's part ([toCategoryRowModel]). */
    fun dayRows(
        items: List<Transaction>,
        categoryId: String,
        today: LocalDate,
        categoryName: (String?) -> String,
        labelName: (String) -> String?,
    ): List<TransactionDayRows> =
        groupByDay(items, today).map { g -> TransactionDayRows(g.header, g.items.map { it.toCategoryRowModel(categoryId, categoryName, labelName) }) }

    /** "No purchases yet" while more can come in, "No purchases" for a month that's over. */
    fun emptyTitle(month: YearMonth, today: LocalDate): String = if (month < today.yearMonth) "No purchases" else "No purchases yet"

    /** "Nothing in Dining out for November 2026." */
    fun emptyBody(name: String, month: YearMonth): String = "Nothing in $name for ${Formatters.monthTitle(month)}."
}

/** What this purchase adds to [categoryId]'s spending: all of it, or for a split the lines filed there. */
fun Transaction.amountIn(categoryId: String): Money =
    if (isSplit) Money(splits.filter { it.categoryId == categoryId }.sumOf { it.amount.cents }) else amount

/**
 * [toRowModel] in one category's list: a split purchase shows only [amountIn] ("$38.20"), and its muted line says what
 * it's part of ("Part of $64.19 · rest in Kids & school"), so the rows add up to the category's total.
 */
fun Transaction.toCategoryRowModel(categoryId: String, categoryName: (String?) -> String, labelName: (String) -> String?): TransactionRowModel {
    val row = toRowModel(categoryName, labelName)
    val rest = splits.map { it.categoryId }.distinct().filter { it != categoryId }
    if (rest.isEmpty()) return row
    return row.copy(
        amount = amountIn(categoryId).format(),
        splitCategories = "Part of ${amount.format()} · rest in ${rest.joinToString(", ") { categoryName(it) }}",
    )
}
