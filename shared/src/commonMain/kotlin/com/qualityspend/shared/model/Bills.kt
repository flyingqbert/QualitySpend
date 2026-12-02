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
data class BillMonth(val month: YearMonth, val cards: List<BillCard>, val balanceBefore: Money?) {
    val bills: List<BillCard> get() = cards.filter { it.kind == BillKind.Bill }
    val withholding: List<BillCard> get() = cards.filter { it.kind == BillKind.Withholding }
    val billsTotal: Money get() = Money(bills.sumOf { it.amount?.cents ?: 0 })
    val withholdingTotal: Money get() = Money(withholding.sumOf { it.amount?.cents ?: 0 })
    /** What's left after bills and withholding (the sheet's "Account Balance (New)"); null without a balance. */
    val left: Money? get() = balanceBefore?.let { Money(it.cents - billsTotal.cents - withholdingTotal.cents) }
}

/** One month of a bill card's history (the bar chart). */
data class BillPoint(val month: YearMonth, val amount: Money?, val payee: String?)
