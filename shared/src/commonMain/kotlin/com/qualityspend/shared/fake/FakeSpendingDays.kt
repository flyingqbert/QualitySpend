package com.qualityspend.shared.fake

import com.qualityspend.shared.model.SpendingDays

/**
 * The Spent card's sample graph: [totalCents] spread over the month's first [days] days (the sample purchases alone
 * don't add up to it), ending exactly at it, against a made-up month before ([previousCents] in all, when given).
 */
internal fun sampleSpendingDays(totalCents: Long, days: Int, previousCents: Long = PREVIOUS.sum()): SpendingDays {
    val shape = SHAPE.take(days)
    val sum = shape.sum()
    return SpendingDays(
        totals = shape.runningReduce(Long::plus).map { totalCents * it / sum },
        previousTotals = PREVIOUS.runningReduce(Long::plus).map { previousCents * it / PREVIOUS.sum() },
    )
}

private val SHAPE = listOf<Long>(62, 56, 192, 24, 0, 66, 222, 52, 70, 18, 0, 95, 41, 130, 12, 0, 38, 76, 20, 64, 180, 33, 0, 48, 27, 90, 55, 31, 40, 22, 35)
private val PREVIOUS = listOf<Long>(
    4_000, 5_500, 4_500, 28_000, 3_500, 5_500, 13_000, 14_000, 12_500, 5_500, 5_000, 18_000, 5_000, 6_500, 2_500, 9_000,
    5_500, 13_500, 5_000, 4_200, 8_800, 6_000, 13_500, 5_500, 7_000, 8_000, 7_000, 13_000, 5_000, 7_900, 6_112,
)
