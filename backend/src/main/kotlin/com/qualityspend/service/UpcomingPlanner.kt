package com.qualityspend.service

import com.qualityspend.service.RecurringDetector.Cadence
import com.qualityspend.service.RecurringDetector.Charge
import com.qualityspend.service.RecurringDetector.Series
import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Upcoming expenses (design/upcoming-expenses/plan.md §2): when each recurring series is next charged and about how
 * much, as of the client's [today]. Every date and status rule lives here; clients only turn the result into words.
 * Pure, so it's tested without a database; [UpcomingService] feeds it the owner's series.
 */
object UpcomingPlanner {
    /** Next 30 days: [today, today + 29]. */
    const val HORIZON_DAYS = 30
    /** Rows on Overview's card, of which at most [CARD_LATE] are late. */
    const val CARD_ROWS = 4
    const val CARD_LATE = 1
    /** How far the date bounds reach either side of the expected date. */
    const val MAX_SIDE_DAYS = 7
    /** A late series leaves the list `min(gap, this)` days after its latest expected date. */
    const val MAX_LATE_GRACE_DAYS = 45
    /** Spread, amount range and the usual day/weekday look at this many newest posted charges. */
    const val RECENT = 6

    // Status, section, date kind, cadence and source are the shared enums (`shared.model.Upcoming*`), whose `wire`
    // values are the API's, so the server and the apps read the same set.

    /** The detector's cadence as the API's. */
    fun upcomingCadence(c: Cadence): UpcomingCadence = when (c) {
        Cadence.Weekly -> UpcomingCadence.Weekly
        Cadence.Biweekly -> UpcomingCadence.Biweekly
        Cadence.Monthly -> UpcomingCadence.Monthly
        Cadence.Quarterly -> UpcomingCadence.Quarterly
        Cadence.Yearly -> UpcomingCadence.Yearly
    }

    data class Item(
        val id: String,
        val merchant: String,
        val status: UpcomingStatus,
        val section: UpcomingSection,
        val onCard: Boolean,
        val cadence: Cadence?,
        /** Day-step monthly only ("Every 28 days"); null for calendar cadences and weekly/biweekly. */
        val stepDays: Int?,
        val expectedOn: LocalDate?,
        val earliest: LocalDate?,
        val latest: LocalDate?,
        val dateKind: UpcomingDateKind,
        val dropAfter: LocalDate?,
        val usualCents: Long,
        val amountVaries: Boolean,
        val minCents: Long?,
        val maxCents: Long?,
        /** How many posted charges [minCents]..[maxCents] cover. */
        val recentCount: Int,
        val lastChargedOn: LocalDate,
        val lastCents: Long,
        val lastPending: Boolean,
        /** True when the merchant's history repeats on its own; false when only a hand label makes it a series. */
        val detected: Boolean,
    ) {
        val source: UpcomingSource get() = if (detected) UpcomingSource.Detected else UpcomingSource.Labeled
    }

    data class Plan(val today: LocalDate, val items: List<Item>, val totalCents: Long, val totalApprox: Boolean)

    /** Plans every series in [series] (id to series; already filtered to the listed ones) and drops the gone ones. */
    fun plan(series: List<Pair<String, Series>>, today: LocalDate): Plan {
        val planned = series.mapNotNull { (id, s) -> planOne(id, s, today) }
        var total = 0L
        var approx = false
        planned.filter { it.item.status == UpcomingStatus.Upcoming }.forEach { p ->
            val n = p.chargesInWindow(today)
            if (n > 0) {
                total += n * p.item.usualCents
                if (p.item.amountVaries || p.item.dateKind != UpcomingDateKind.Single) approx = true
            }
        }
        val items = planned.map { it.item }
        val late = items.filter { it.section == UpcomingSection.Late }.sortedWith(compareByDescending<Item> { it.latest }.thenBy { it.merchant.lowercase() })
        val next = items.filter { it.section == UpcomingSection.Next30 }.sortedWith(compareBy<Item> { it.expectedOn }.thenBy { it.merchant.lowercase() })
        val later = items.filter { it.section == UpcomingSection.Later }.sortedWith(compareBy<Item> { it.expectedOn }.thenBy { it.merchant.lowercase() })
        val unknown = items.filter { it.section == UpcomingSection.Unknown }.sortedWith(compareByDescending<Item> { it.lastChargedOn }.thenBy { it.merchant.lowercase() })
        val card = (late.take(CARD_LATE) + next).take(CARD_ROWS).map { it.id }.toSet()
        return Plan(today, (late + next + later + unknown).map { it.copy(onCard = it.id in card) }, total, approx)
    }

    /** One series as of [today], or null when it's gone (late past its grace). */
    fun item(id: String, series: Series, today: LocalDate): Item? = planOne(id, series, today)?.item

    /** The series' next [count] predicted dates (the expected one first), or empty without a cadence. For tests. */
    internal fun nextDates(series: Series, count: Int): List<LocalDate> =
        schedule(series)?.let { sc -> (0 until count).map { sc.cycle(it) } }.orEmpty()

    // ---------- internals

    private class Planned(val item: Item, val schedule: Schedule?, val lo: Long, val hi: Long) {
        /**
         * How many of the series' predicted charges fall in the next 30 days. One rule for the section and the total:
         * a cycle counts when its bounds touch [today, today + 29] (latest ≥ today and earliest ≤ today + 29).
         */
        fun chargesInWindow(today: LocalDate): Int {
            val sc = schedule ?: return 0
            val end = today.plusDays(HORIZON_DAYS - 1L)
            var n = 0
            var k = 0
            while (true) {
                val date = sc.cycle(k)
                if (date.plusDays(lo) > end) return n
                if (date.plusDays(hi) >= today) n++
                k++
            }
        }
    }

    /** A cadence's grid of predicted dates. [cycle] 0 is the next expected charge, 1 the one after, and so on. */
    private interface Schedule {
        /** Days a past posted charge was off its predicted date (negative = early), for the newest posted ones. */
        val deviations: List<Long>
        val stepDays: Int?
        fun cycle(k: Int): LocalDate
    }

    private fun planOne(id: String, s: Series, today: LocalDate): Planned? {
        val newest = s.charges.first()
        val posted = s.charges.filter { !it.pending }
        val recent = posted.take(RECENT)
        val usual = RecurringDetector.usualAmount(s)
        val tolerance = maxOf(usual / 10, 200L)
        // After a price change (usual = the newest price), measure only the charges from the change on: the newest run
        // within the varies tolerance of usual. So $15.49 x4 then $17.99 x2 reads an exact $17.99, not "about $18".
        val measured = if (RecurringDetector.lastTwoAgree(posted)) recent.takeWhile { abs(it.amountCents - usual) <= tolerance } else recent
        val min = measured.minOfOrNull { it.amountCents }
        val max = measured.maxOfOrNull { it.amountCents }
        val varies = min != null && max != null && max - min > tolerance
        fun item(status: UpcomingStatus, section: UpcomingSection, sc: Schedule?, expected: LocalDate?, earliest: LocalDate?, latest: LocalDate?, kind: UpcomingDateKind, drop: LocalDate?) = Item(
            id = id, merchant = s.merchant, status = status, section = section, onCard = false,
            cadence = s.cadence, stepDays = sc?.stepDays, expectedOn = expected, earliest = earliest, latest = latest,
            dateKind = kind, dropAfter = drop, usualCents = usual, amountVaries = varies, minCents = min, maxCents = max, recentCount = measured.size,
            lastChargedOn = newest.date, lastCents = newest.amountCents, lastPending = newest.pending, detected = s.detected,
        )

        val sc = schedule(s)
            ?: return Planned(item(UpcomingStatus.Unknown, UpcomingSection.Unknown, null, null, null, null, UpcomingDateKind.Unknown, null), null, 0, 0)
        val devs = sc.deviations
        val lo = maxOf(minOf(0L, devs.minOrNull() ?: 0L), -MAX_SIDE_DAYS.toLong())
        val hi = minOf(maxOf(0L, devs.maxOrNull() ?: 0L), MAX_SIDE_DAYS.toLong())
        val expected = sc.cycle(0)
        val earliest = expected.plusDays(lo)
        val latest = expected.plusDays(hi)
        val spread = hi - lo
        val weekly = s.cadence == Cadence.Weekly || s.cadence == Cadence.Biweekly
        val baseKind = when {
            weekly && posted.size < 4 -> UpcomingDateKind.Around
            weekly -> when (spread) { 0L -> UpcomingDateKind.Single; in 1L..2L -> UpcomingDateKind.Range; else -> UpcomingDateKind.Around }
            posted.size < 3 -> UpcomingDateKind.Around
            else -> when (spread) { in 0L..1L -> UpcomingDateKind.Single; in 2L..4L -> UpcomingDateKind.Range; else -> UpcomingDateKind.Around }
        }
        // Today inside the bounds: "By Dec 19", so the row never shows a date that has passed.
        val kind = when {
            today > latest || today < earliest -> baseKind
            baseKind == UpcomingDateKind.Single -> if (today > expected) UpcomingDateKind.By else baseKind
            else -> UpcomingDateKind.By
        }
        val gap = (s.gapDays ?: MAX_LATE_GRACE_DAYS).coerceAtMost(MAX_LATE_GRACE_DAYS)
        val drop = latest.plusDays(gap.toLong())
        val (status, section) = when {
            today <= latest -> {
                val inWindow = earliest <= today.plusDays(HORIZON_DAYS - 1L)
                UpcomingStatus.Upcoming to (if (inWindow) UpcomingSection.Next30 else UpcomingSection.Later)
            }
            today <= drop -> UpcomingStatus.Late to UpcomingSection.Late
            else -> return null
        }
        return Planned(item(status, section, sc, expected, earliest, latest, kind, drop), sc, lo, hi)
    }

    private fun schedule(s: Series): Schedule? {
        val cadence = s.cadence ?: return null
        val basis = s.charges.filter { !it.pending }.ifEmpty { s.charges }.take(RECENT).reversed() // oldest first
        val newest = s.charges.first()
        return when (cadence) {
            Cadence.Weekly -> weekdaySchedule(basis, newest, 7)
            Cadence.Biweekly -> weekdaySchedule(basis, newest, 14)
            Cadence.Monthly -> if (isCalendarMonthly(basis)) calendarSchedule(basis, newest, 1) else dayStepSchedule(basis, newest, s.gapDays ?: 30)
            Cadence.Quarterly -> calendarSchedule(basis, newest, 3)
            Cadence.Yearly -> calendarSchedule(basis, newest, 12)
        }
    }

    /** A charge on a month's last day counts as day 31, so "the last day of the month" stays the last day. */
    private fun dayOf(d: LocalDate) = if (d.dayOfMonth == d.lengthOfMonth()) 31 else d.dayOfMonth

    /** The median day of the month (upper middle for an even count, as the detector's median). */
    private fun usualDay(basis: List<Charge>) = basis.map { dayOf(it.date) }.sorted().let { it[it.size / 2] }

    /** Calendar monthly when every recent day of the month sits within 3 of the usual day (around the month end). */
    private fun isCalendarMonthly(basis: List<Charge>): Boolean {
        val usual = usualDay(basis)
        return basis.all { val d = abs(dayOf(it.date) - usual); minOf(d, 31 - d) <= 3 }
    }

    private fun dateIn(month: YearMonth, usualDay: Int): LocalDate = month.atDay(minOf(usualDay, month.lengthOfMonth()))

    /**
     * Monthly, quarterly and yearly: a charge belongs to the cycle whose date (the usual day, clamped to the month's
     * length) is nearest to it, ties to the earlier one. The grid runs every [stepMonths] from the newest charge's cycle.
     */
    private fun calendarSchedule(basis: List<Charge>, newest: Charge, stepMonths: Int): Schedule {
        val day = usualDay(basis)
        // The newest charge's cycle month: the nearest usual-day date to it (a charge on the 2nd can be last month's 31st).
        val anchor = nearest(newest.date, (-1..1).map { YearMonth.from(newest.date).plusMonths(it.toLong()) }) { dateIn(it, day) }
        fun cycleMonth(d: LocalDate): YearMonth {
            val diff = ChronoUnit.MONTHS.between(anchor, YearMonth.from(d)).toInt()
            val k = diff.floorDiv(stepMonths)
            return nearest(d, (k - 1..k + 2).map { anchor.plusMonths(it.toLong() * stepMonths) }) { dateIn(it, day) }
        }
        val devs = basis.filter { !it.pending }.map { ChronoUnit.DAYS.between(dateIn(cycleMonth(it.date), day), it.date) }
        return object : Schedule {
            override val deviations = devs
            override val stepDays: Int? = null
            override fun cycle(k: Int) = dateIn(anchor.plusMonths((k + 1L) * stepMonths), day)
        }
    }

    /** Weekly and biweekly: a charge's cycle is the nearest usual weekday; next = that date + [step] days. */
    private fun weekdaySchedule(basis: List<Charge>, newest: Charge, step: Int): Schedule {
        val counts = basis.groupingBy { it.date.dayOfWeek }.eachCount()
        val top = counts.values.max()
        val tied = counts.filterValues { it == top }.keys
        val weekday: DayOfWeek = if (tied.size == 1) tied.single() else basis.last().date.dayOfWeek
        fun cycleOf(d: LocalDate): LocalDate {
            val ahead = ((weekday.value - d.dayOfWeek.value) + 7) % 7
            return if (ahead <= 3) d.plusDays(ahead.toLong()) else d.plusDays(ahead - 7L)
        }
        val first = cycleOf(newest.date).plusDays(step.toLong())
        val devs = basis.filter { !it.pending }.map { ChronoUnit.DAYS.between(cycleOf(it.date), it.date) }
        return object : Schedule {
            override val deviations = devs
            override val stepDays: Int? = null
            override fun cycle(k: Int) = first.plusDays(k.toLong() * step)
        }
    }

    /** Every N days (a 28-day bill): next = the last charge + step; deviations compare each charge with the one before. */
    private fun dayStepSchedule(basis: List<Charge>, newest: Charge, step: Int): Schedule {
        val posted = basis.filter { !it.pending }
        val devs = posted.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date.plusDays(step.toLong()), b.date) }
        return object : Schedule {
            override val deviations = devs
            override val stepDays: Int? = step
            override fun cycle(k: Int) = newest.date.plusDays((k + 1L) * step)
        }
    }

    /** The candidate whose date is nearest to [d]; candidates are in date order, so a tie goes to the earlier one. */
    private fun <T> nearest(d: LocalDate, candidates: List<T>, date: (T) -> LocalDate): T =
        candidates.minBy { abs(ChronoUnit.DAYS.between(date(it), d)) }
}
