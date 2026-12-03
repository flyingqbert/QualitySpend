package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import kotlin.math.roundToLong

/**
 * The amount a count-up shows [fraction] (0..1) of the way from [from] to this (Free to spend, goal totals).
 * A whole-dollar target steps in whole dollars, so "$1,700" never flickers cents on the way; 1 is exactly this.
 */
fun Money.countUpFrom(from: Money, fraction: Float): Money {
    val f = fraction.coerceIn(0f, 1f)
    if (f >= 1f) return this
    val raw = from.cents + ((cents - from.cents) * f.toDouble()).roundToLong()
    return if (cents % 100 == 0L) Money((raw / 100.0).roundToLong() * 100) else Money(raw)
}
