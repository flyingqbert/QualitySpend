package com.qualityspend

import com.qualityspend.service.RecurringDetector
import com.qualityspend.service.RecurringDetector.Cadence
import com.qualityspend.service.RecurringDetector.Charge
import com.qualityspend.service.UpcomingPlanner
import com.qualityspend.shared.model.UpcomingDateKind as DateKind
import com.qualityspend.shared.model.UpcomingSection as Section
import com.qualityspend.shared.model.UpcomingStatus as Status
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/upcoming-expenses/plan.md §2, as pure functions. 2026-11-02 is a Monday. */
class UpcomingPlannerTest {
    private fun d(s: String) = LocalDate.parse(s)

    private fun charges(merchant: String, dates: List<String>, cents: List<Long>, pendingLast: Boolean = false) =
        dates.zip(cents).mapIndexed { i, (date, c) -> Charge(UUID.randomUUID(), merchant, d(date), c, pending = pendingLast && i == dates.size - 1) }

    private fun series(merchant: String, dates: List<String>, cents: Long = 1_549, pendingLast: Boolean = false) =
        RecurringDetector.series(charges(merchant, dates, List(dates.size) { cents }, pendingLast)).single()

    private fun item(s: RecurringDetector.Series, today: String) = UpcomingPlanner.item(s.merchant, s, d(today))

    private fun plan(today: String, vararg s: RecurringDetector.Series) = UpcomingPlanner.plan(s.map { it.merchant to it }, d(today))

    private val netflix get() = series("Netflix", listOf("2026-09-05", "2026-10-05", "2026-11-05"))
    private val daycare get() = series("Little Sprouts", listOf("2026-11-02", "2026-11-09", "2026-11-16", "2026-11-23"), 32_500)

    @Test fun `next date per cadence`() {
        assertEquals(d("2026-12-05"), item(netflix, "2026-11-20")!!.expectedOn)
        assertEquals(d("2026-11-30"), item(daycare, "2026-11-24")!!.expectedOn)
        val biweekly = series("Sitter", listOf("2026-11-02", "2026-11-16", "2026-11-30"))
        assertEquals(Cadence.Biweekly, biweekly.cadence)
        assertEquals(d("2026-12-14"), item(biweekly, "2026-12-01")!!.expectedOn)
        val quarterly = series("Water", listOf("2026-03-15", "2026-06-15", "2026-09-15"))
        assertEquals(listOf("2026-12-15", "2027-03-15"), UpcomingPlanner.nextDates(quarterly, 2).map(LocalDate::toString))
        val yearly = series("Costco Membership", listOf("2025-03-10", "2026-03-12"), 6_500)
        val y = item(yearly, "2026-12-11")!!
        assertEquals(d("2027-03-12"), y.expectedOn) // usual day: the upper middle of 10 and 12
        assertEquals(d("2027-03-10"), y.earliest)
        assertEquals(Section.Later, y.section)
        assertEquals(DateKind.Around, y.dateKind) // exactly 2 charges: never a single date
    }

    @Test fun `month-end clamping and a leap day`() {
        val endOfMonth = series("Rent", listOf("2026-10-31", "2026-11-30", "2026-12-31"))
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31"), UpcomingPlanner.nextDates(endOfMonth, 3).map(LocalDate::toString))
        val leap = series("Domain", listOf("2024-02-29", "2025-02-28", "2026-02-28"))
        assertEquals(Cadence.Yearly, leap.cadence)
        assertEquals(listOf("2027-02-28", "2028-02-29"), UpcomingPlanner.nextDates(leap, 2).map(LocalDate::toString))
    }

    @Test fun `a 28-day cadence steps by days, a calendar bill with weekend slides stays calendar`() {
        val phone = series("Mint Mobile", listOf("2026-01-01", "2026-01-29", "2026-02-26", "2026-03-26", "2026-04-23", "2026-05-21"))
        val p = item(phone, "2026-06-01")!!
        assertEquals(Cadence.Monthly, p.cadence)
        assertEquals(28, p.stepDays)
        assertEquals(d("2026-06-18"), p.expectedOn)
        assertEquals(DateKind.Single, p.dateKind)

        val power = series("Xcel Energy", listOf("2026-06-03", "2026-07-05", "2026-08-03", "2026-09-04", "2026-10-02", "2026-11-03"))
        val x = item(power, "2026-11-20")!!
        assertNull(x.stepDays)
        assertEquals(d("2026-12-03"), x.expectedOn)
    }

    @Test fun `a late charge keeps the usual day, an early one counts for the next month`() {
        val late = series("Spotify", listOf("2026-08-03", "2026-09-03", "2026-10-03", "2026-11-03", "2026-12-06"))
        assertEquals(d("2027-01-03"), item(late, "2026-12-11")!!.expectedOn)
        val early = series("Gym", listOf("2026-08-01", "2026-09-01", "2026-10-01", "2026-11-01", "2026-11-29"))
        assertEquals(d("2027-01-01"), item(early, "2026-11-30")!!.expectedOn)
    }

    @Test fun `the usual day moves only when most of the last 6 move`() {
        val months = listOf("2026-05", "2026-06", "2026-07", "2026-08", "2026-09", "2026-10")
        fun on(vararg days: Int) = series("Hulu", months.zip(days.toList()) { m, day -> "$m-${"%02d".format(day)}" })
        assertEquals(d("2026-11-03"), item(on(3, 3, 3, 3, 5, 5), "2026-10-20")!!.expectedOn)
        assertEquals(d("2026-11-05"), item(on(3, 3, 5, 5, 5, 5), "2026-10-20")!!.expectedOn)
    }

    @Test fun `spread gives single, range, around and by, with weekly thresholds`() {
        // Usual day 17, charges a day early to two days late: Dec 16-19.
        val power = RecurringDetector.series(
            charges("Xcel Energy", listOf("2026-08-16", "2026-09-17", "2026-10-19", "2026-11-17"), listOf(7_140, 9_712, 8_400, 9_112)),
        ).single()
        val x = item(power, "2026-12-11")!!
        assertEquals(DateKind.Range, x.dateKind)
        assertEquals(Triple(d("2026-12-16"), d("2026-12-17"), d("2026-12-19")), Triple(x.earliest, x.expectedOn, x.latest))
        assertEquals(DateKind.By, item(power, "2026-12-17")!!.dateKind) // today inside the range
        assertEquals(DateKind.By, item(power, "2026-12-16")!!.dateKind)
        assertEquals(DateKind.Single, item(netflix, "2026-11-20")!!.dateKind)
        assertEquals(DateKind.Single, item(netflix, "2026-12-05")!!.dateKind) // today is the date: still "Today"

        val wide = series("Venmo Rent", listOf("2026-08-14", "2026-09-17", "2026-10-20", "2026-11-17"))
        assertEquals(DateKind.Around, item(wide, "2026-12-01")!!.dateKind) // -3..+3: spread 6

        // Day-step: one charge 10 days late is capped at 7 days either side.
        val phone = series("Mint Mobile", listOf("2026-01-01", "2026-01-29", "2026-03-08", "2026-04-05", "2026-05-03", "2026-05-31"))
        val p = item(phone, "2026-06-01")!!
        assertEquals(28, p.stepDays)
        assertEquals(d("2026-06-28"), p.expectedOn)
        assertEquals(d("2026-07-05"), p.latest)
        assertEquals(DateKind.Around, p.dateKind)

        // Weekly: spread 0 with 4 posted is single; a day off is a range (it would be single for monthly); 3 posted is around.
        assertEquals(DateKind.Single, item(daycare, "2026-11-24")!!.dateKind)
        val tuesday = series("Piano", listOf("2026-11-02", "2026-11-10", "2026-11-16", "2026-11-23"))
        assertEquals(DateKind.Range, item(tuesday, "2026-11-24")!!.dateKind)
        val three = series("Piano", listOf("2026-11-09", "2026-11-16", "2026-11-23"))
        assertEquals(DateKind.Around, item(three, "2026-11-24")!!.dateKind)
    }

    @Test fun `exactly two charges - yearly reads around, monthly isn't a series`() {
        assertEquals(DateKind.Around, item(series("Prime", listOf("2025-03-02", "2026-03-02"), 13_900), "2026-12-11")!!.dateKind)
        assertTrue(RecurringDetector.series(charges("Netflix", listOf("2026-10-05", "2026-11-05"), listOf(1_549, 1_549))).isEmpty())
    }

    @Test fun `labeled by hand with no cadence is date unknown`() {
        val c = charges("Costco Membership", listOf("2026-02-09"), listOf(6_500))
        val s = RecurringDetector.series(c, setOf(c[0].id)).single()
        val u = item(s, "2026-12-11")!!
        assertEquals(Status.Unknown, u.status)
        assertEquals(Section.Unknown, u.section)
        assertEquals(DateKind.Unknown, u.dateKind)
        assertNull(u.expectedOn)
        assertNull(u.dropAfter)
        assertFalse(u.detected)
        assertEquals(d("2026-02-09"), u.lastChargedOn)
        assertEquals(6_500L, u.usualCents)
        // A single yearly charge labeled by hand: still unknown (yearly needs two a year apart).
        assertEquals(Status.Unknown, plan("2027-06-01", s).items.single().status)
    }

    @Test fun `price change reads the latest amount, a varying bill reads about`() {
        val sub = RecurringDetector.series(
            charges("Hulu", listOf("2026-06-05", "2026-07-05", "2026-08-05", "2026-09-05", "2026-10-05", "2026-11-05"), listOf(1_549, 1_549, 1_549, 1_549, 1_799, 1_799)),
        ).single()
        val h = item(sub, "2026-11-20")!!
        assertEquals(1_799L, h.usualCents)
        assertFalse(h.amountVaries) // measured from the change on: exact $17.99, not "about $18"
        assertEquals(1_799L to 1_799L, h.minCents to h.maxCents)
        assertEquals(2, h.recentCount) // only the charges since the change
        // A real spread after a change still varies: $10 x3, then $18.00-$21.99 around a usual $20.
        val changed = charges("Gas Co", listOf("2026-05-05", "2026-06-05", "2026-07-05", "2026-08-05", "2026-09-05", "2026-10-05", "2026-11-05"), listOf(1_000, 1_000, 1_000, 1_800, 2_199, 2_000, 2_000))
        val spread = RecurringDetector.Series("gas co", "Gas Co", changed.reversed(), Cadence.Monthly, 31, taught = false, detected = true)
        val g = item(spread, "2026-11-20")!!
        assertEquals(2_000L, g.usualCents)
        assertTrue(g.amountVaries)
        assertEquals(1_800L to 2_199L, g.minCents to g.maxCents)
        assertEquals(4, g.recentCount)
        val power = RecurringDetector.series(
            charges("Xcel Energy", listOf("2026-08-17", "2026-09-17", "2026-10-17", "2026-11-17"), listOf(7_140, 9_712, 8_400, 9_112)),
        ).single()
        val x = item(power, "2026-12-11")!!
        assertTrue(x.amountVaries)
        assertEquals(7_140L to 9_712L, x.minCents to x.maxCents)
        assertEquals(4, x.recentCount) // a 4-charge series: "over the last 4 charges"
        assertEquals(9_112L, x.lastCents)
        assertFalse(item(netflix, "2026-11-20")!!.amountVaries)
        // Under max(10% of usual, $2): steady.
        val small = RecurringDetector.series(charges("Water", listOf("2026-09-05", "2026-10-05", "2026-11-05"), listOf(3_000, 3_150, 3_100))).single()
        assertFalse(item(small, "2026-11-20")!!.amountVaries)
    }

    @Test fun `a pending last charge counts for its cycle, not for spread or amount`() {
        val s = RecurringDetector.series(
            charges("Netflix", listOf("2026-09-05", "2026-10-05", "2026-11-05", "2026-12-09"), listOf(1_549, 1_549, 1_549, 1_700), pendingLast = true),
        ).single()
        val n = item(s, "2026-12-11")!!
        assertEquals(d("2027-01-05"), n.expectedOn) // December's charge has come (pending)
        assertEquals(DateKind.Single, n.dateKind) // four days late, but pending: not in the spread
        assertEquals(1_549L, n.usualCents)
        assertFalse(n.amountVaries)
        assertEquals(Triple(d("2026-12-09"), 1_700L, true), Triple(n.lastChargedOn, n.lastCents, n.lastPending))
    }

    @Test fun `a refund is ignored and doesn't undo the cycle`() {
        val c = charges("Netflix", listOf("2026-09-05", "2026-10-05", "2026-11-05", "2026-12-05", "2026-12-06"), listOf(1_549, 1_549, 1_549, 1_549, -1_549))
        val s = RecurringDetector.series(c).single()
        assertEquals(4, s.charges.size)
        assertEquals(d("2027-01-05"), item(s, "2026-12-11")!!.expectedOn)
    }

    @Test fun `late, then gone at dropAfter - weekly is late for 7 days`() {
        val late = item(daycare, "2026-12-01")!! // Monday Nov 30 passed with no charge
        assertEquals(Status.Late, late.status)
        assertEquals(Section.Late, late.section)
        assertEquals(d("2026-12-07"), late.dropAfter)
        assertEquals(Status.Late, item(daycare, "2026-12-07")!!.status)
        assertNull(item(daycare, "2026-12-08"))
        assertTrue(plan("2026-12-08", daycare).items.isEmpty())

        assertEquals(Status.Upcoming, item(netflix, "2026-12-05")!!.status)
        assertEquals(Status.Late, item(netflix, "2026-12-06")!!.status)
        assertEquals(d("2027-01-05"), item(netflix, "2026-12-06")!!.dropAfter) // gap 31
        assertNull(item(netflix, "2027-01-06"))
        // Quarterly and yearly: 45 days.
        val water = series("Water", listOf("2026-03-15", "2026-06-15", "2026-09-15"))
        assertEquals(d("2027-01-29"), item(water, "2026-12-16")!!.dropAfter)
    }

    @Test fun `next 30 days vs later uses the earliest date`() {
        assertEquals(Section.Next30, item(netflix, "2026-11-06")!!.section) // Dec 5 = today + 29
        assertEquals(Section.Later, item(netflix, "2026-11-05")!!.section) // Dec 5 = today + 30
    }

    @Test fun `card - at most 4 rows, at most 1 late (the most recent), then by date`() {
        fun monthly(name: String, day: Int) = series(name, listOf(9, 10, 11).map { "2026-%02d-%02d".format(it, day) })
        val lateOld = monthly("Late old", 1) // expected Dec 1
        val lateNew = monthly("Late new", 3) // expected Dec 3
        val next = listOf(monthly("A", 20), monthly("B", 15), monthly("C", 25), monthly("D", 12))
        val p = plan("2026-12-10", lateOld, lateNew, *next.toTypedArray())
        assertEquals(listOf("Late new", "Late old", "D", "B", "A", "C"), p.items.map { it.merchant })
        assertEquals(listOf("Late new", "D", "B", "A"), p.items.filter { it.onCard }.map { it.merchant })
    }

    @Test fun `the total counts a weekly series each time it falls in the window, and says when it's approximate`() {
        val p = plan("2026-11-24", daycare, netflix) // Nov 30, Dec 7, 14, 21 + Netflix Dec 5
        assertEquals(4 * 32_500L + 1_549L, p.totalCents)
        assertFalse(p.totalApprox)
        val power = RecurringDetector.series(
            charges("Xcel Energy", listOf("2026-08-16", "2026-09-17", "2026-10-19", "2026-11-17"), listOf(7_140, 9_712, 8_400, 9_112)),
        ).single()
        val withPower = plan("2026-11-24", daycare, netflix, power)
        assertTrue(withPower.totalApprox) // a range and a varying amount
        assertEquals(4 * 32_500L + 1_549L + RecurringDetector.usualAmount(power), withPower.totalCents)
        // Late and unknown series aren't counted.
        assertEquals(0L, plan("2026-12-01", daycare).totalCents)
        assertNotNull(plan("2026-12-01", daycare).items.single())
    }
}
