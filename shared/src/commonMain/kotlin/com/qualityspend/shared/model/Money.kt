package com.qualityspend.shared.model

import kotlin.jvm.JvmInline
import kotlin.math.abs

/**
 * An amount in integer cents. Positive is money spent; negative is a refund or payment
 * (the backend's and Plaid's sign convention). Formatting is en-US.
 */
@JvmInline
value class Money(val cents: Long) : Comparable<Money> {
    operator fun plus(o: Money) = Money(cents + o.cents)
    operator fun minus(o: Money) = Money(cents - o.cents)
    operator fun unaryMinus() = Money(-cents)
    override fun compareTo(other: Money) = cents.compareTo(other.cents)
    val abs: Money get() = Money(abs(cents))
    val isZero: Boolean get() = cents == 0L
    val isNegative: Boolean get() = cents < 0

    /** "$2,219.36", "-$12.00". */
    fun format(): String = (if (cents < 0) "-" else "") + "$" + group(abs(cents) / 100) + "." + (abs(cents) % 100).toString().padStart(2, '0')

    /** Drops ".00" on whole dollars: "$2,800", "$23.85". */
    fun formatShort(): String =
        if (cents % 100 == 0L) (if (cents < 0) "-" else "") + "$" + group(abs(cents) / 100) else format()

    /** "23.85" — for editing in a text field. */
    fun toPlainString(): String = (if (cents < 0) "-" else "") + (abs(cents) / 100) + "." + (abs(cents) % 100).toString().padStart(2, '0')

    override fun toString() = format()

    companion object {
        val ZERO = Money(0)

        fun dollars(d: Long) = Money(d * 100)

        /** Parses what a person types: "23.85", "$1,200", "12.5", "-4". Null when it isn't an amount. */
        fun parse(text: String): Money? {
            val t = text.trim().replace(",", "").replace("$", "").replace(" ", "")
            if (t.isEmpty()) return null
            val neg = t.startsWith("-")
            val body = t.removePrefix("-")
            if (!Regex("""\d*(\.\d{0,2})?""").matches(body) || body == "." ) return null
            val parts = body.split('.')
            val whole = parts[0].ifEmpty { "0" }.toLongOrNull() ?: return null
            val frac = parts.getOrNull(1).orEmpty().padEnd(2, '0').ifEmpty { "00" }.toLong()
            val c = whole * 100 + frac
            return Money(if (neg) -c else c)
        }

        private fun group(n: Long): String {
            val s = n.toString()
            val sb = StringBuilder()
            s.forEachIndexed { i, ch ->
                if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
                sb.append(ch)
            }
            return sb.toString()
        }
    }
}

fun Iterable<Money>.sum(): Money = Money(sumOf { it.cents })
