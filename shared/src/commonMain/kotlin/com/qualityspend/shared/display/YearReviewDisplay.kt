package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

/** One month's card on Year in review. */
data class YearMonthCard(
    val month: YearMonth,
    /** "November" */
    val name: String,
    /** "$2,219", whole dollars; null for a month that hasn't started. */
    val amount: String?,
    /** "so far" for the current month, else null. */
    val note: String?,
    /** False for a month that hasn't started: nothing to open. */
    val canOpen: Boolean,
    /** The card as one stop, with the exact amount: "November 2026, $2,219.36 spent so far". */
    val accessibilityText: String,
    /** What a tap does, after the screen reader's "double tap to": "show November 2026 on Overview"; null when it can't. */
    val openLabel: String?,
)

/** A loaded year: its total and twelve month cards. */
data class YearReviewModel(
    /** "Spent in 2026 so far" / "Spent in 2025" */
    val heading: String,
    /** "$29,174.36", exact. */
    val total: String,
    /** "No spending in 2024." when every month is zero; else null. */
    val emptyText: String?,
    /** January to December. */
    val months: List<YearMonthCard>,
)

/** The year switcher, known before (and while) a year loads. */
data class YearSwitcherModel(
    /** "2026" */
    val title: String,
    /** The year an arrow goes to; null = that arrow is off. */
    val previousYear: Int?,
    val nextYear: Int?,
    /** "Previous year, 2025", or "Previous year" while the arrow is off. */
    val previousLabel: String,
    val nextLabel: String,
)

/** Year in review: a calendar year's months and what each one spent. */
object YearReviewDisplay {
    const val TITLE = "Year in review"
    const val BACK_LABEL = "Back to Overview"
    const val LOADING_LABEL = "Loading year"
    const val SO_FAR = "so far"

    /**
     * No further forward than this year and no further back than [firstYear], the first one with spending (null = not
     * known yet, so there's no going back).
     */
    fun switcher(year: Int, firstYear: Int?, today: LocalDate): YearSwitcherModel {
        val previous = (year - 1).takeIf { firstYear != null && it >= firstYear }
        val next = (year + 1).takeIf { it <= today.year }
        return YearSwitcherModel(
            title = year.toString(),
            previousYear = previous,
            nextYear = next,
            previousLabel = listOfNotNull("Previous year", previous).joinToString(", "),
            nextLabel = listOfNotNull("Next year", next).joinToString(", "),
        )
    }

    fun model(y: SpendingYear, today: LocalDate): YearReviewModel = YearReviewModel(
        heading = "Spent in ${y.year}" + if (y.year == today.year) " $SO_FAR" else "",
        total = y.total.format(),
        emptyText = if (y.months.all { it.total.isZero }) "No spending in ${y.year}." else null,
        months = y.months.map { card(it, today) },
    )

    private fun card(m: SpendingMonth, today: LocalDate): YearMonthCard {
        val name = Formatters.monthName(m.month.month)
        val title = Formatters.monthTitle(m.month)
        if (m.month > today.yearMonth) {
            return YearMonthCard(m.month, name, amount = null, note = null, canOpen = false, accessibilityText = "$title, not started yet", openLabel = null)
        }
        val note = SO_FAR.takeIf { m.month == today.yearMonth }
        return YearMonthCard(
            month = m.month,
            name = name,
            amount = m.total.formatWhole(),
            note = note,
            canOpen = true,
            accessibilityText = listOfNotNull("$title, ${m.total.format()} spent", note).joinToString(" "),
            openLabel = "show $title on Overview",
        )
    }
}

/** "$2,219" for $2,219.36: rounded to the nearest dollar, for places where cents don't fit. */
fun Money.formatWhole(): String {
    val dollars = (abs.cents + 50) / 100
    return Money.dollars(if (isNegative) -dollars else dollars).formatShort()
}
