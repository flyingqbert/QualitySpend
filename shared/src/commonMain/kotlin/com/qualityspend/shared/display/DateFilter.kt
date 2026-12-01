package com.qualityspend.shared.display

import com.qualityspend.shared.repo.TransactionFilter
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import kotlinx.datetime.minusMonth

/** The Transactions "Date" filter: one month, one year, or an inclusive custom range. */
sealed interface DateFilter {
    data class InMonth(val month: YearMonth) : DateFilter
    data class InYear(val year: Int) : DateFilter
    data class Range(val from: LocalDate, val to: LocalDate) : DateFilter

    /** Chip text: "November 2026", "2026", "Nov 3 – Nov 18, 2026". */
    val label: String
        get() = when (this) {
            is InMonth -> Formatters.monthTitle(month)
            is InYear -> year.toString()
            is Range -> Formatters.dateRange(from, to)
        }

    companion object {
        /** A range in either order, so picking the end first still works. */
        fun range(a: LocalDate, b: LocalDate): Range = if (a <= b) Range(a, b) else Range(b, a)

        /** The sheet's month list: this month first, [count] months back. */
        fun recentMonths(today: LocalDate, count: Int = 24): List<YearMonth> =
            generateSequence(today.yearMonth) { it.minusMonth() }.take(count).toList()

        /** The sheet's year chips: this year first. */
        fun recentYears(today: LocalDate, count: Int = 5): List<Int> = (0 until count).map { today.year - it }
    }
}

/** Applies [dates] to a list filter (a month uses `month`; a year or range uses `from`/`to`). */
fun TransactionFilter.withDates(dates: DateFilter?): TransactionFilter = when (dates) {
    null -> copy(month = null, from = null, to = null)
    is DateFilter.InMonth -> copy(month = dates.month, from = null, to = null)
    is DateFilter.InYear -> copy(month = null, from = LocalDate(dates.year, Month.JANUARY, 1), to = LocalDate(dates.year, Month.DECEMBER, 31))
    is DateFilter.Range -> copy(month = null, from = dates.from, to = dates.to)
}
