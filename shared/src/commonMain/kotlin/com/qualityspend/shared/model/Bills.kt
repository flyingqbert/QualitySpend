package com.qualityspend.shared.model

import kotlinx.datetime.YearMonth

/** Which section of Budgets › Bills a card sits in. */
enum class BillKind(val wire: String) {
    Bill("bill"),
    /** Money held back for payments later in the month (mortgage, a minimum balance). */
    Withholding("withholding");

    companion object {
        fun parse(s: String): BillKind = entries.firstOrNull { it.wire == s } ?: Bill
    }
}

/**
 * One bill card for a month. [amount] null: nothing that month ("—"). [fromLabel]: the amount is the sum of the
 * month's posted transactions with [labelId], so it can't be typed over. [manual]: typed in while paying, until the
 * transaction posts. [payee]: who was paid ("AT&T").
 */
data class BillCard(
    val typeId: String,
    val name: String,
    val kind: BillKind,
    val amount: Money?,
    val payee: String?,
    val paid: Boolean,
    val fromLabel: Boolean,
    val labelId: String?,
    val labelName: String?,
    /** Withholding shown from last month (this month's isn't set yet). */
    val carried: Boolean = false,
    /** A bill amount typed in while paying it; the posted transaction replaces it. */
    val manual: Boolean = false,
)

/** Budgets › Bills for one month: cards in their fixed order, and the balance they come out of (if known). */
data class BillMonth(
    val month: YearMonth,
    val cards: List<BillCard>,
    val balanceBefore: Money?,
    /** The server's totals (null from an older server or the fakes): used while [cards] and [balanceBefore] still match. */
    val figures: BillMonthFigures? = null,
) {
    val bills: List<BillCard> get() = cards.filter { it.kind == BillKind.Bill }
    val withholding: List<BillCard> get() = cards.filter { it.kind == BillKind.Withholding }
    val billsTotal: Money get() = serverFigures?.billsTotal ?: localBillsTotal
    val withholdingTotal: Money get() = serverFigures?.withholdingTotal ?: localWithholdingTotal
    /** What's left after bills and withholding (the sheet's "Account Balance (New)"); null without a balance. */
    val left: Money? get() = serverFigures?.let { it.left } ?: localLeft

    private val serverFigures: BillMonthFigures? get() = figures?.takeIf { it.cards == cards && it.balanceBefore == balanceBefore }
    internal val localBillsTotal: Money get() = Money(bills.sumOf { it.amount?.cents ?: 0 })
    internal val localWithholdingTotal: Money get() = Money(withholding.sumOf { it.amount?.cents ?: 0 })
    internal val localLeft: Money? get() = balanceBefore?.let { Money(it.cents - localBillsTotal.cents - localWithholdingTotal.cents) }
}

/** One month of a bill card's history (the bar chart). */
data class BillPoint(val month: YearMonth, val amount: Money?, val payee: String?)

/** Average / high / low over the months with an amount above $0 (the average in whole cents, rounded down); null with none. */
fun List<BillPoint>.statsAmounts(): BillStatsAmounts? {
    val real = mapNotNull { it.amount?.cents?.takeIf { c -> c > 0 } }
    if (real.isEmpty()) return null
    return BillStatsAmounts(Money(real.sum() / real.size), Money(real.max()), Money(real.min()))
}

/**
 * A bill card's chart: 12 months, oldest first, and its numbers ([summary] is the server's from
 * `GET /v1/bill-types/{id}/chart`; worked out here by default, for the fakes).
 */
data class BillHistory(val points: List<BillPoint>, val summary: BillStatsAmounts? = points.statsAmounts())
