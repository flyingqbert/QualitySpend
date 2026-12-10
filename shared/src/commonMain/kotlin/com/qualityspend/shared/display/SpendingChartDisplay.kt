package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingDays
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minusMonth

/**
 * The graph on Overview's Spent card: the running total against the month before, or spending per day. Amounts are
 * cents; index 0 is the 1st. The budget isn't drawn: the total counts spending the budget doesn't (uncategorized, no
 * budget), so a budget line would disagree with the bar under it.
 */
data class SpendingChartModel(
    /** "Dec" and, when last month has spending, "Nov": the running total's key. */
    val monthLabel: String,
    val previousLabel: String?,
    /** Days across the chart: the longer of the two months, so last month's end always shows. */
    val days: Int,
    /** The days named under the chart: 1, 8, 15, 22 and the last. */
    val dayTicks: List<Int>,
    /** This month's running total, through today. */
    val totals: List<Long>,
    /** Last month's, whole; empty when nothing was spent in it. */
    val previousTotals: List<Long>,
    /** Spent on each day so far; a day with more refunds than purchases is negative. */
    val daily: List<Long>,
    /** "$93.12 less than this time last month", past months "$93.12 less than October"; null with nothing to compare. */
    val totalHeadline: String?,
    /** "Biggest day: $222.00 on Dec 7"; null when no day has spending. */
    val dailyHeadline: String?,
    /** What a screen reader says for each graph. */
    val totalDescription: String,
    val dailyDescription: String,
) {
    /** The running total on [day] (1-based) in both months: "Dec 9: $812.00 · Nov 9: $905.12"; a month without that day is left out. */
    fun totalAt(day: Int): String = listOfNotNull(
        totals.getOrNull(day - 1)?.let { "$monthLabel $day: ${Money(it).format()}" },
        previousTotals.getOrNull(day - 1)?.let { "$previousLabel $day: ${Money(it).format()}" },
    ).joinToString(" · ")

    /** "Dec 9: $70.00". */
    fun dailyAt(day: Int): String = daily.getOrNull(day - 1)?.let { "$monthLabel $day: ${Money(it).format()}" }.orEmpty()
}

object SpendingChartDisplay {
    /** The gear's accessible name and its sheet's title. */
    const val SETTINGS_A11Y = "Choose the spending graph"
    const val SHEET_TITLE = "Graph"
    const val DAILY_KEY = "Per day"

    /** The graph for [month], or null with nothing to draw (nothing spent yet, or an older server). */
    fun chart(days: SpendingDays?, month: YearMonth, isCurrentMonth: Boolean): SpendingChartModel? {
        val totals = days?.totals.orEmpty()
        if (totals.all { it == 0L }) return null
        val previous = days!!.previousTotals
        val before = month.minusMonth()
        val label = Formatters.monthAbbr(month.month)
        val name = Formatters.monthName(month.month)
        val daily = totals.mapIndexed { i, t -> t - (totals.getOrNull(i - 1) ?: 0L) }
        val span = maxOf(month.numberOfDays, totals.size, previous.size)

        val headline = previous.takeIf { it.isNotEmpty() }?.let {
            // A shorter last month compares with its last day (the 31st against Nov 30); a finished month, end to end.
            val then = if (isCurrentMonth) it[minOf(totals.size, it.size) - 1] else it.last()
            compared(totals.last() - then, if (isCurrentMonth) "this time last month" else Formatters.monthName(before.month))
        }
        val biggest = daily.indices.maxBy { daily[it] }
        val dailyHeadline = if (daily[biggest] > 0) "Biggest day: ${Money(daily[biggest]).format()} on $label ${biggest + 1}" else null
        return SpendingChartModel(
            monthLabel = label,
            previousLabel = if (previous.isEmpty()) null else Formatters.monthAbbr(before.month),
            days = span,
            dayTicks = listOf(1, 8, 15, 22, span),
            totals = totals,
            previousTotals = previous,
            daily = daily,
            totalHeadline = headline,
            dailyHeadline = dailyHeadline,
            totalDescription = listOfNotNull("Running total for $name, ${Money(totals.last()).format()}", headline).joinToString(". "),
            dailyDescription = listOfNotNull("Spending per day in $name", dailyHeadline).joinToString(". "),
        )
    }

    private fun compared(diff: Long, to: String): String = when {
        diff == 0L -> "Same as $to"
        diff < 0 -> "${Money(-diff).format()} less than $to"
        else -> "${Money(diff).format()} more than $to"
    }
}
