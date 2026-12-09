package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Split

/**
 * The Split editor's sums over typed text, for Swift (where `Money` is a bare Int64 and `List<Money>` can't be built).
 * Same rules as [splitBalance] / [splitAutoAmount], which Android calls directly.
 */
object SplitText {
    /** The amount typed in a line ("25.99", "$1,000"), or null when it isn't one. Negative counts as invalid. */
    fun cents(text: String): Long? = Money.parse(text)?.takeIf { !it.isNegative }?.cents

    /** "25.99" for an amount field. */
    fun plain(cents: Long): String = Money(cents).toPlainString()

    /** The balance for the typed lines (blank or invalid count as zero). */
    fun balance(totalCents: Long, lineTexts: List<String>): SplitBalance =
        splitBalance(Money(totalCents), lineTexts.map { Money.parse(it) ?: Money.ZERO })

    /** What the auto line gets: whatever the other lines leave, never negative, as field text. */
    fun autoAmount(totalCents: Long, otherLineTexts: List<String>): String =
        splitAutoAmount(Money(totalCents), otherLineTexts.map { Money.parse(it) ?: Money.ZERO }).toPlainString()

    /** "$64.19". */
    fun allocatedText(b: SplitBalance): String = b.allocated.format()

    /** One saved line (call only with text [cents] accepts). */
    fun line(categoryId: String, amountText: String): Split = Split(categoryId, Money.parse(amountText) ?: Money.ZERO)
}
