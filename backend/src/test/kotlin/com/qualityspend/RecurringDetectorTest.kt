package com.qualityspend

import com.qualityspend.service.RecurringDetector
import com.qualityspend.service.RecurringDetector.Charge
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecurringDetectorTest {
    private fun charges(merchant: String, cents: List<Long>, dates: List<String>) =
        cents.zip(dates) { c, d -> Charge(UUID.randomUUID(), merchant, LocalDate.parse(d), c) }

    @Test fun `monthly bill with a late month and a varying amount is recurring`() {
        val power = charges("Xcel Energy", listOf(8_210, 9_340, 7_980, 10_120), listOf("2026-07-03", "2026-08-04", "2026-09-08", "2026-10-03"))
        assertEquals(power.map { it.id }.toSet(), RecurringDetector.recurringIds(power))
    }

    @Test fun `weekly daycare and a yearly renewal are recurring`() {
        val daycare = charges("Little Sprouts", List(4) { 32_500L }, listOf("2026-11-02", "2026-11-09", "2026-11-16", "2026-11-23"))
        val costco = charges("Costco Membership", listOf(6_500, 6_500), listOf("2025-03-10", "2026-03-12"))
        assertEquals((daycare + costco).map { it.id }.toSet(), RecurringDetector.recurringIds(daycare + costco))
    }

    @Test fun `irregular shopping and a one-off big charge are not`() {
        val amazon = charges("Amazon", listOf(3_499, 12_900, 899, 4_210), listOf("2026-11-01", "2026-11-03", "2026-11-19", "2026-11-20"))
        val two = charges("Netflix", listOf(1_549, 1_549), listOf("2026-10-05", "2026-11-05")) // monthly needs 3
        assertTrue(RecurringDetector.recurringIds(amazon + two).isEmpty())
    }

    @Test fun `a one-off at a recurring merchant is left out, and store numbers are ignored`() {
        val netflix = charges("NETFLIX #1234", List(3) { 1_549L }, listOf("2026-09-05", "2026-10-05", "2026-11-05"))
        val giftCard = charges("Netflix", listOf(10_000), listOf("2026-11-10"))
        assertEquals(netflix.map { it.id }.toSet(), RecurringDetector.recurringIds(netflix + giftCard))
    }

    @Test fun `a charge labeled by hand makes its merchant recurring for similar amounts`() {
        val gym = charges("Life Time", listOf(18_900, 18_900, 4_500), listOf("2026-10-01", "2026-11-14", "2026-11-20"))
        val ids = RecurringDetector.recurringIds(gym, markedByHand = setOf(gym[0].id))
        assertEquals(setOf(gym[0].id, gym[1].id), ids) // the $45 smoothie isn't the membership
    }

    // ---------- Phase 1 refactor: series(...) must label exactly what the old detector labeled

    /** The fixtures above, as (charges, marked by hand). None has a price change. */
    private fun fixtures(): List<Pair<List<Charge>, Set<UUID>>> {
        val power = charges("Xcel Energy", listOf(8_210, 9_340, 7_980, 10_120), listOf("2026-07-03", "2026-08-04", "2026-09-08", "2026-10-03"))
        val daycare = charges("Little Sprouts", List(4) { 32_500L }, listOf("2026-11-02", "2026-11-09", "2026-11-16", "2026-11-23"))
        val costco = charges("Costco Membership", listOf(6_500, 6_500), listOf("2025-03-10", "2026-03-12"))
        val amazon = charges("Amazon", listOf(3_499, 12_900, 899, 4_210), listOf("2026-11-01", "2026-11-03", "2026-11-19", "2026-11-20"))
        val two = charges("Netflix", listOf(1_549, 1_549), listOf("2026-10-05", "2026-11-05"))
        val netflix = charges("NETFLIX #1234", List(3) { 1_549L }, listOf("2026-09-05", "2026-10-05", "2026-11-05"))
        val giftCard = charges("Netflix", listOf(10_000), listOf("2026-11-10"))
        val gym = charges("Life Time", listOf(18_900, 18_900, 4_500), listOf("2026-10-01", "2026-11-14", "2026-11-20"))
        return listOf(
            power to emptySet(), daycare + costco to emptySet(), amazon + two to emptySet(), netflix + giftCard to emptySet(),
            gym to setOf(gym[0].id), power + daycare + costco + amazon + netflix + giftCard + gym to setOf(gym[0].id),
        )
    }

    /**
     * Generated histories with no price change: each merchant either repeats one amount at a steady cadence (with
     * jitter, skipped cycles and far-off one-offs) or is irregular. Some steady merchants have charges marked by hand.
     */
    private fun generated(seed: Int): Pair<List<Charge>, Set<UUID>> {
        val r = Random(seed)
        val out = mutableListOf<Charge>()
        val marked = mutableSetOf<UUID>()
        val start = LocalDate.parse("2024-01-01")
        repeat(r.nextInt(1, 7)) { m ->
            val name = listOf("Netflix", "SPOTIFY #${r.nextInt(100)}", "Xcel Energy", "Daycare", "Gym", "Costco", "Amazon", "Target")[m]
            fun add(date: LocalDate, cents: Long, pending: Boolean = false) =
                Charge(UUID(seed.toLong(), out.size.toLong()), name, date, cents, pending).also { out += it }
            if (r.nextInt(4) == 0) {
                repeat(r.nextInt(1, 8)) { add(start.plusDays(r.nextLong(0, 700)), r.nextLong(100, 30_000)) }
            } else {
                val step = listOf(7L, 14L, 30L, 91L, 365L)[r.nextInt(5)]
                val amount = r.nextLong(500, 40_000)
                val n = r.nextInt(2, 9)
                val series = (0 until n).mapNotNull { i ->
                    if (i > 0 && r.nextInt(8) == 0) return@mapNotNull null // a skipped cycle
                    val jitter = if (r.nextBoolean()) r.nextLong(-2, 3) else 0L
                    add(start.plusDays(i * step + jitter), amount, pending = i == n - 1 && r.nextInt(3) == 0)
                }
                repeat(r.nextInt(0, 3)) { add(start.plusDays(r.nextLong(0, n * step)), amount * 3 + r.nextLong(1_000, 9_000)) }
                if (r.nextInt(3) == 0 && series.isNotEmpty()) marked += series[r.nextInt(series.size)].id
                if (r.nextInt(6) == 0) add(start.plusDays(r.nextLong(0, 700)), -amount) // a refund
            }
        }
        return out to marked
    }

    @Test fun `regression - recurringIds from series matches the old detector on fixtures and generated histories`() {
        val cases = fixtures() + (1..400).map(::generated)
        var nonEmpty = 0
        cases.forEachIndexed { i, (charges, marked) ->
            val expected = LegacyRecurring.recurringIds(charges, marked)
            if (expected.isNotEmpty()) nonEmpty++
            assertEquals(expected, RecurringDetector.recurringIds(charges, marked), "case $i")
            assertEquals(expected, RecurringDetector.series(charges, marked).flatMap { s -> s.charges.map { it.id } }.toSet(), "case $i")
        }
        assertTrue(nonEmpty > 100, "the generator should produce plenty of series ($nonEmpty)")
    }

    @Test fun `a price change keeps new charges in the series`() {
        // $10.00 for six months, then $13.50: the old detector dropped the new price (outside $10 +/- $3).
        val dates = listOf("2026-03-05", "2026-04-05", "2026-05-05", "2026-06-05", "2026-07-05", "2026-08-05", "2026-09-05", "2026-10-05")
        val sub = charges("Hulu", listOf(1_000, 1_000, 1_000, 1_000, 1_000, 1_000, 1_350, 1_350), dates)
        assertEquals(sub.take(6).map { it.id }.toSet(), LegacyRecurring.recurringIds(sub, emptySet()))
        val series = RecurringDetector.series(sub).single()
        assertEquals(sub.map { it.id }.toSet(), series.charges.map { it.id }.toSet())
        assertEquals(1_350L, RecurringDetector.usualAmount(series))
        assertEquals(RecurringDetector.Cadence.Monthly, series.cadence)

        // A gradual change on a merchant taught by hand: $10 -> $12.50 (in the old window) -> $14 (only near $12.50).
        val gym = charges(
            "Gym", listOf(1_000, 1_000, 1_250, 1_250, 1_400),
            listOf("2026-01-20", "2026-03-02", "2026-05-11", "2026-06-30", "2026-09-14"),
        )
        val marked = setOf(gym[0].id)
        assertEquals(gym.take(4).map { it.id }.toSet(), LegacyRecurring.recurringIds(gym, marked))
        assertEquals(gym.map { it.id }.toSet(), RecurringDetector.recurringIds(gym, marked))
        // A one-off far from both prices still stays out.
        val shake = charges("Gym", listOf(500), listOf("2026-09-15"))
        assertEquals(gym.map { it.id }.toSet(), RecurringDetector.recurringIds(gym + shake, marked))
    }

    @Test fun `series carries its cadence, gap, newest-first charges and whether it was taught`() {
        val netflix = charges("NETFLIX #1234", List(3) { 1_549L }, listOf("2026-09-05", "2026-10-05", "2026-11-05"))
        val s = RecurringDetector.series(netflix).single()
        assertEquals("netflix", s.key)
        assertEquals(RecurringDetector.Cadence.Monthly, s.cadence)
        assertEquals(31, s.gapDays)
        assertEquals(listOf("2026-11-05", "2026-10-05", "2026-09-05"), s.charges.map { it.date.toString() })
        assertEquals(false, s.taught)
        assertEquals(true, s.detected)

        val gym = charges("Life Time", listOf(18_900, 18_900, 4_500), listOf("2026-10-01", "2026-11-14", "2026-11-20"))
        val taught = RecurringDetector.series(gym, setOf(gym[0].id)).single()
        assertTrue(taught.taught)
        assertEquals(false, taught.detected)
        assertNull(taught.cadence) // two charges 44 days apart: no cadence
    }

    @Test fun `usualAmount - the newer of two close last charges, else the median, posted only`() {
        fun amounts(vararg cents: Long, pendingLast: Boolean = false) = cents.mapIndexed { i, c ->
            Charge(UUID.randomUUID(), "X", LocalDate.parse("2026-01-01").plusMonths(i.toLong()), c, pending = pendingLast && i == cents.size - 1)
        }
        assertEquals(1_799L, RecurringDetector.usualAmount(amounts(1_549, 1_799, 1_799)))
        assertEquals(1_799L, RecurringDetector.usualAmount(amounts(1_549, 1_549, 1_798, 1_799))) // within $0.50
        assertEquals(100_500L, RecurringDetector.usualAmount(amounts(90_000, 100_000, 100_500))) // within 1%
        assertEquals(9_340L, RecurringDetector.usualAmount(amounts(8_210, 9_340, 7_980, 10_120))) // median, upper middle
        assertEquals(1_549L, RecurringDetector.usualAmount(amounts(1_549, 1_549, 2_000, pendingLast = true))) // pending left out
        assertEquals(2_000L, RecurringDetector.usualAmount(amounts(2_000, pendingLast = true))) // nothing posted yet
    }
}

/** The detector exactly as it was before the Phase 1 refactor (Upcoming), kept as the regression reference. */
private object LegacyRecurring {
    private enum class Cadence(val days: IntRange) {
        Weekly(6..8), Biweekly(13..16), Monthly(26..35), Quarterly(84..98), Yearly(350..380),
    }

    fun recurringIds(charges: List<Charge>, markedByHand: Set<UUID>): Set<UUID> =
        charges.filter { it.amountCents > 0 }
            .groupBy { RecurringDetector.merchantKey(it.merchant) }
            .values
            .flatMap { group ->
                val marked = group.filter { it.id in markedByHand }
                if (marked.isEmpty()) seriesIds(group) else seriesIds(group) + nearAmount(group, median(marked.map { it.amountCents }))
            }
            .toSet()

    private fun nearAmount(group: List<Charge>, usual: Long): List<UUID> =
        group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }.map { it.id }

    private fun seriesIds(group: List<Charge>): List<UUID> = series(group)?.first?.map { it.id }.orEmpty()

    private fun series(group: List<Charge>): Pair<List<Charge>, Int>? {
        if (group.isEmpty()) return null
        val usual = median(group.map { it.amountCents })
        val similar = group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }
        if (similar.size < 2 || similar.size * 3 < group.size * 2) return null
        val dates = similar.map { it.date }.distinct().sorted()
        if (dates.size < 2) return null
        val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }
        val gap = median(gaps.map(Int::toLong)).toInt()
        val cadence = Cadence.entries.firstOrNull { gap in it.days } ?: return null
        if (cadence != Cadence.Yearly && dates.size < 3) return null
        if (gaps.count { it in cadence.days } * 3 < gaps.size * 2) return null
        return similar to gap
    }

    private fun median(values: List<Long>): Long = values.sorted().let { it[it.size / 2] }
}
