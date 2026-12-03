package com.qualityspend.shared.display

import com.qualityspend.shared.model.BillCard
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
