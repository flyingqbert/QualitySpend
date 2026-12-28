package com.qualityspend.shared.display

import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

enum class BudgetStatus { Under, Over, NoBudget }

/** Text and progress for one budget row, so Android and iOS say exactly the same thing. */
data class BudgetLineDisplay(
    val name: String,
    /** "$389.40" */
    val spentText: String,
    /** "of $350", or null without a budget. */
    val ofText: String?,
    /** "$157.82 left", "Over by $39.40", "$0.00 left", or "No budget". */
    val statusText: String,
    val status: BudgetStatus,
    /** Bar fill, capped to 0..1. */
    val progress: Float,
    /** Uncapped share of the budget, e.g. 111. Null without a budget. */
    val percent: Int?,
    /** "Rolls over" chip shown? */
    val rollover: Boolean,
    /** Carry-in note, e.g. "Includes $50 carried over" or "Includes −$20 from October overspend"; null when zero. */
    val carryInText: String?,
    /** Screen-reader sentence: "Dining out, $389.40 of $350, over by $39.40, 111% of budget". */
    val accessibilityText: String,
)

fun BudgetLine.display(): BudgetLineDisplay {
    val b = budget
    if (b == null) {
        return BudgetLineDisplay(
            name = categoryName,
            spentText = spent.format(),
            ofText = null,
            statusText = "No budget",
            status = BudgetStatus.NoBudget,
            progress = 0f,
            percent = null,
            rollover = rollover,
            carryInText = null,
            accessibilityText = "$categoryName, ${spent.format()} spent, no budget",
        )
    }
    val available = b + carryIn
    val left = remaining ?: (available - spent)
    val server = serverFigures
    val over = server?.let { it.status == BudgetStatus.Over } ?: left.isNegative
    val pct = server?.percent ?: localPercent()!!
    val progress = if (available.cents <= 0) (if (spent.cents > 0) 1f else 0f) else (spent.cents.toFloat() / available.cents).coerceIn(0f, 1f)
    val status = if (over) "Over by ${left.abs.format()}" else "${left.format()} left"
    val carry = when {
        carryIn.isZero -> null
        carryIn.isNegative -> "Includes ${carryIn.format()} from last month's overspend"
        else -> "Includes ${carryIn.format()} carried over"
    }
    return BudgetLineDisplay(
        name = categoryName,
        spentText = spent.format(),
        ofText = "of ${b.formatShort()}",
        statusText = status,
        status = if (over) BudgetStatus.Over else BudgetStatus.Under,
        progress = progress,
        percent = pct,
        rollover = rollover,
        carryInText = carry,
        accessibilityText = "$categoryName, ${spent.format()} of ${b.formatShort()}, " +
            (if (over) "over by ${left.abs.format()}" else "${left.format()} left") + ", $pct% of budget",
    )
}

/** Spent as a whole percent of budget + carry-in, uncapped; null without a budget. The math the server sends as `percent`. */
internal fun BudgetLine.localPercent(): Int? {
    val b = budget ?: return null
    val available = b + carryIn
    return if (available.cents <= 0) (if (spent.cents > 0) 100 else 0) else (spent.cents * 100.0 / available.cents).roundToInt()
}

/** Under / Over (what's left, carry-in included, below $0) / NoBudget. The math the server sends as `status`. */
internal fun BudgetLine.localStatus(): BudgetStatus {
    val b = budget ?: return BudgetStatus.NoBudget
    val left = remaining ?: (b + carryIn - spent)
    return if (left.isNegative) BudgetStatus.Over else BudgetStatus.Under
}

/** The month's budgeted spending as a whole percent of [BudgetMonth.totalBudget] (0 without budgets), uncapped. */
internal fun BudgetMonth.localPercent(): Int {
    val spent = localSpentInBudgeted
    return if (totalBudget.cents == 0L) 0 else (spent.cents * 100.0 / totalBudget.cents).roundToInt()
}

/** The month's figures behind Overview's Spent card and Budgets' Total budget card and subtitle. */
data class BudgetMonthSummary(
    /** "November 2026" */
    val title: String,
    /** "$2,184.37" spent in budgeted categories. */
    val spentText: String,
    /** "of $2,800 · 78%" */
    val ofText: String,
    /** "$615.63 left" or "Over by $12.00" */
    val leftText: String,
    val over: Boolean,
    val progress: Float,
    val percent: Int,
    /** "$2,219.36" everything spent this month. */
    val totalSpentText: String,
    /** "total, incl. $34.99 uncategorized", or "total" when nothing is uncategorized. */
    val totalCaption: String,
    /** "2 days left", "Last day", or null for another month. */
    val daysLeftText: String?,
    /** "3 of 7 roll over." */
    val rolloverText: String,
)

/**
 * The header's numbers are the server's (`spentInBudgetedCents`, `leftCents`, `percent`, and `daysLeft` when the
 * server's today is [today]) while this month still has the lines they came from; else the same math here.
 */
fun BudgetMonth.summary(today: LocalDate): BudgetMonthSummary {
    val server = serverFigures
    val spent = spentInBudgeted
    val left = server?.left ?: (totalBudget - spent)
    val pct = server?.percent ?: localPercent()
    val days = server?.takeIf { it.asOf == today }?.let { s -> s.daysLeft?.let { Formatters.daysLeftText(it) } }
        ?: Formatters.daysLeftText(month, today)
    val budgeted = budgetedLines
    return BudgetMonthSummary(
        title = Formatters.monthTitle(month),
        spentText = spent.format(),
        ofText = "of ${totalBudget.formatShort()} · $pct%",
        leftText = if (left.isNegative) "Over by ${left.abs.format()}" else "${left.format()} left",
        over = left.isNegative,
        progress = if (totalBudget.cents == 0L) 0f else (spent.cents.toFloat() / totalBudget.cents).coerceIn(0f, 1f),
        percent = pct,
        totalSpentText = totalSpent.format(),
        totalCaption = if (uncategorized.isZero) "total" else "total, incl. ${uncategorized.format()} uncategorized",
        daysLeftText = days,
        rolloverText = "${budgeted.count { it.rollover }} of ${budgeted.size} roll over.",
    )
}

/**
 * Overview's "Top categories": every category with spending this month, budgeted or not, most first.
 * Rows without a budget show just the amount spent.
 */
fun BudgetMonth.topCategories(n: Int = 4): List<BudgetLine> =
    lines.filter { it.spent.cents > 0 }.sortedByDescending { it.spent.cents }.take(n)

/** True when at least one category has a monthly budget, so budget totals and bars mean something. */
val BudgetMonth.hasBudgets: Boolean get() = totalBudget.cents > 0

/** Chart colors for categories: [SLOTS] colors, given by the server ([BudgetLine.colorSlot]); the rest share "Other". */
object CategoryColors {
    const val SLOTS = 10
}

/** The month's categories, most spent first (the order of the spending bar and the rows under it); ties by name. */
fun BudgetMonth.linesBySpent(): List<BudgetLine> =
    lines.sortedWith(compareByDescending<BudgetLine> { it.spent.cents }.thenBy { it.categoryName.lowercase() })

/**
 * One piece of the month's spending bar. [key] is the category id, or [OTHER] for the categories without a color
 * (one gray piece). [share] is of everything spent in categories this month (0..1). [text]: "Groceries · $742.18 ·
 * 34% of spending", shown when the piece is tapped and read by TalkBack / VoiceOver.
 */
data class SpendSegment(val key: String, val colorSlot: Int?, val spent: Money, val share: Float, val text: String) {
    companion object {
        const val OTHER = "other"
    }
}

/**
 * The spending bar: one piece per colored category that spent money, biggest first, then one gray "Other".
 * [budgetedOnly] (Budgets' "Only categories with budgets" switch) keeps only categories with a budget above $0, the
 * Total budget card's rule; shares and percents are then of that spending ("34% of budgeted spending").
 */
fun BudgetMonth.spendingSegments(budgetedOnly: Boolean = false): List<SpendSegment> {
    val spending = linesBySpent().filter { it.spent.cents > 0 && (!budgetedOnly || it.countsAsBudgeted) }
    val of = if (budgetedOnly) "of budgeted spending" else "of spending"
    val total = spending.sumOf { it.spent.cents }
    if (total <= 0) return emptyList()
    fun pct(cents: Long): String {
        val p = cents * 100.0 / total
        return if (p < 0.5) "<1%" else "${p.roundToInt()}%"
    }
    val (colored, rest) = spending.partition { it.colorSlot != null }
    val pieces = colored.map { l ->
        SpendSegment(l.categoryId, l.colorSlot, l.spent, l.spent.cents.toFloat() / total, "${l.categoryName} · ${l.spent.format()} · ${pct(l.spent.cents)} $of")
    }
    if (rest.isEmpty()) return pieces
    val other = rest.sumOf { it.spent.cents }
    val names = Formatters.count(rest.size, "category", "categories")
    return pieces + SpendSegment(SpendSegment.OTHER, null, Money(other), other.toFloat() / total, "Other · ${Money(other).format()} · ${pct(other)} $of · $names")
}

/** Total spent in categories this month (the bar's whole): "$2,184.37"; [budgetedOnly] as in [spendingSegments]. */
fun BudgetMonth.categoriesSpentText(budgetedOnly: Boolean = false): String =
    Money(lines.filter { it.spent.cents > 0 && (!budgetedOnly || it.countsAsBudgeted) }.sumOf { it.spent.cents }).formatShort()

/** A category with a budget above $0: what the Total budget card counts and the budgeted-only spending bar shows. */
val BudgetLine.countsAsBudgeted: Boolean get() = (budget?.cents ?: 0) > 0


/** The Uncategorized row on Budgets: "$34.99", "Not in any budget · 1 transaction". */
fun uncategorizedCaption(count: Int): String = "Not in any budget · ${Formatters.count(count, "transaction")}"

/** "Over by $39.40" for a category over budget, else null: the detail sheet's "Dining out is over by $39.40 this month". */
fun BudgetLine.overBudgetNote(): String? =
    remaining?.takeIf { it.isNegative }?.let { "$categoryName is over by ${it.abs.format()} this month" }

/** Sum check for the Split screen. */
data class SplitBalance(val allocated: Money, val remaining: Money) {
    val fullyAllocated: Boolean get() = remaining.isZero
    /** "Fully allocated", "$4.00 left to assign", "$2.00 over". */
    val text: String
        get() = when {
            remaining.isZero -> "Fully allocated"
            remaining.isNegative -> "${remaining.abs.format()} over"
            else -> "${remaining.format()} left to assign"
        }
}

fun splitBalance(total: Money, lines: List<Money>): SplitBalance {
    val allocated = Money(lines.sumOf { it.cents })
    return SplitBalance(allocated, total - allocated)
}

/** What a split's auto line (or a newly added line) gets: whatever [otherLines] leave of [total], never negative. */
fun splitAutoAmount(total: Money, otherLines: List<Money>): Money {
    val rest = splitBalance(total, otherLines).remaining
    return if (rest.isNegative) Money.ZERO else rest
}

/** One row of Edit budgets as typed: the amount field's text and the rollover switch. */
data class TypedBudget(val amountText: String, val rollover: Boolean)

/**
 * Edit budgets' footer while typing: [totalText] "$2,800.00" (blank or invalid amounts count as no budget), how many
 * rows have a budget, and how many of those roll over ("3 of 7 roll over").
 */
data class TypedBudgetTotals(val total: Money, val totalText: String, val budgetedCount: Int, val rolloverCount: Int)

fun typedBudgetTotals(rows: List<TypedBudget>): TypedBudgetTotals {
    val budgeted = rows.mapNotNull { r -> com.qualityspend.shared.model.BudgetInput.parse(r.amountText).moneyOrNull?.let { it to r.rollover } }
    val total = Money(budgeted.sumOf { it.first.cents })
    return TypedBudgetTotals(total, total.format(), budgeted.size, budgeted.count { it.second })
}

/** Budgets' spending bar copy for the "Only categories with budgets" switch (same words on every client). */
object SpendingBarText {
    /** The switch's label, under the bar. Off (default) = every category, as before. */
    const val ONLY_BUDGETED = "Only categories with budgets"
    /** The headline's caption when the switch is on, in place of "spent in November 2026". */
    const val SPENT_IN_BUDGETED = "spent in budgeted categories"
    /** In place of the bar when the switch is on and no budgeted category has spent anything this month. */
    const val BUDGETED_EMPTY = "Nothing spent in categories with budgets yet"
}
