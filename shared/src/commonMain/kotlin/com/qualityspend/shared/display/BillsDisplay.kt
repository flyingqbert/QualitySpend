package com.qualityspend.shared.display

import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.BillStatsAmounts
import com.qualityspend.shared.model.statsAmounts

/**
 * The card's second line: who was paid ("AT&T"), "From last month" for carried withholding, "Not posted yet" for a
 * typed bill amount; null for none of these.
 */
val BillCard.subtitle: String? get() = when {
    carried -> "From last month"
    manual -> "Not posted yet"
    else -> payee?.takeIf { !it.equals(name, ignoreCase = true) }
}

/** "$169.02", "$0.00", or "—" for a month without an amount. */
val BillCard.amountText: String get() = amount?.format() ?: "—"

/** TalkBack / VoiceOver for a card: "Phone, AT&T, $162.55, paid". */
val BillCard.accessibilityText: String get() = listOfNotNull(
    name,
    subtitle,
    amount?.format() ?: "no amount this month",
    if (paid && amount != null) "paid" else null,
).joinToString(", ")

/** The bar chart sheet's numbers, over the months with an amount above $0. */
data class BillHistoryStats(val average: String, val high: String, val low: String)

fun List<BillPoint>.stats(): BillHistoryStats = statsAmounts().text()

/** The chart sheet's numbers: the server's ([BillHistory.summary]), or "—" for each without a month above $0. */
fun BillHistory.stats(): BillHistoryStats = summary.text()

private fun BillStatsAmounts?.text(): BillHistoryStats =
    if (this == null) BillHistoryStats("—", "—", "—") else BillHistoryStats(average.format(), high.format(), low.format())

/**
 * Where the payee changed between months that both name one: index of the month it changed in to "Verizon → AT&T".
 * The chart marks these so a jump that's really a new company reads as one.
 */
fun List<BillPoint>.payeeChanges(): Map<Int, String> {
    val out = mutableMapOf<Int, String>()
    var last: String? = null
    forEachIndexed { i, p ->
        val payee = p.payee ?: return@forEachIndexed
        if (last != null && !payee.equals(last, ignoreCase = true)) out[i] = "$last → $payee"
        last = payee
    }
    return out
}

/** One bar's caption: "Aug 2026 · $455.00 · City Power", or "Aug 2026 · no amount". */
fun BillPoint.caption(): String {
    return listOfNotNull(Formatters.monthShort(month), amount?.format() ?: "no amount", payee).joinToString(" · ")
}

/** One bill card, ready to draw (Android and iOS). [amount] "$169.02", "$0.00" or "—"; [quiet]: $0 or nothing (muted). */
data class BillCardModel(
    val typeId: String,
    val name: String,
    val amount: String,
    val quiet: Boolean,
    /** "AT&T" (null when it's just the card's own name). */
    val payee: String?,
    val paid: Boolean,
    val accessibilityText: String,
)

fun BillCard.model() = BillCardModel(
    typeId, name, amountText, quiet = amount == null || amount.cents == 0L,
    payee = subtitle, paid = paid && amount != null && kind == BillKind.Bill, accessibilityText = accessibilityText,
)

/** What Budgets › Bills shows for a loaded month. */
data class BillsContent(
    val bills: List<BillCardModel>,
    val withholding: List<BillCardModel>,
    /** "$3,584.79" */
    val billsTotal: String,
    val withholdingTotal: String,
    /** The month's math (only with a balance from the sheet). */
    val balanceBefore: String?,
    val left: String?,
    val leftNegative: Boolean,
    /** The "Balance before" field's saved value ("5005.75"; empty when the month has none). */
    val balanceText: String,
    /** "November 2026" */
    val monthTitle: String,
) {
    val empty: Boolean get() = bills.isEmpty() && withholding.isEmpty()
}

fun BillMonth.content() = BillsContent(
    bills = bills.map { it.model() },
    withholding = withholding.map { it.model() },
    billsTotal = billsTotal.format(),
    withholdingTotal = withholdingTotal.format(),
    balanceBefore = balanceBefore?.format(),
    left = left?.formatSigned(),
    leftNegative = (left?.cents ?: 0) < 0,
    balanceText = balanceBefore?.plainShort().orEmpty(),
    monthTitle = Formatters.monthTitle(month),
)

/** The card sheet's starting state: its amount field ("" when a posted transaction fills it). */
val BillCard.amountInputText: String get() = amount?.takeIf { !fromLabel }?.plainShort().orEmpty()
val BillCard.isWithholding: Boolean get() = kind == BillKind.Withholding

/** A typed bill or withholding amount: $0 is allowed (nothing held back this month); negative or too large isn't. */
fun billAmountInput(text: String): Money? = Money.parse(text)?.takeIf { it.cents == 0L || GoalMath.isValidAmount(it) }

/** What typing [draft] into "Balance before" means. */
sealed interface BalanceInput {
    /** Not an amount: show the field's error. */
    data object Invalid : BalanceInput
    /** Same as saved: nothing to send. */
    data object Unchanged : BalanceInput
    /** Save it ([amount] null clears it). */
    data class Save(val amount: Money?) : BalanceInput
}

fun BillMonth?.balanceInput(draft: String): BalanceInput {
    val amount = if (draft.isBlank()) null else Money.parse(draft)
    if (draft.isNotBlank() && (amount == null || !GoalMath.isValidAmount(amount.abs))) return BalanceInput.Invalid
    return if (amount == this?.balanceBefore) BalanceInput.Unchanged else BalanceInput.Save(amount)
}

/** One bar of a bill's chart: its height (0.015…1 of the tallest), null for a month with no amount (a dashed stub). */
fun List<BillPoint>.barHeights(): List<Float?> {
    val max = maxOfOrNull { it.amount?.cents ?: 0 }?.coerceAtLeast(1) ?: 1
    return map { p -> p.amount?.cents?.let { (it.toFloat() / max).coerceIn(0.015f, 1f) } }
}

/** "N" for November, under its bar. */
val BillPoint.monthInitial: String get() = month.month.name.take(1)
/** "$455.00", or "" for a month with no amount (the bar's spoken value). */
val BillPoint.amountText: String get() = amount?.format().orEmpty()

/** The sheet's subtitle: "Now: AT&T", or null when the payee is just the card's name. */
fun billNowLine(name: String, payee: String?): String? = payee?.takeIf { !it.equals(name, ignoreCase = true) }?.let { "Now: $it" }

/** [billAmountInput] in cents (Swift sees `Money` only as `Any`). */
fun billAmountInputCents(text: String): Long? = billAmountInput(text)?.cents
