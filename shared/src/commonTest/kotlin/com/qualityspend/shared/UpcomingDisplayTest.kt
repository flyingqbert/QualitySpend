package com.qualityspend.shared

import com.qualityspend.shared.api.UpcomingItemDto
import com.qualityspend.shared.display.UpcomingDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.DismissedSeries
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import com.qualityspend.shared.model.toDomain
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Upcoming's words (plan §5, §6) as of the mockup's day, Fri, Dec 11, 2026. */
class UpcomingDisplayTest {
    private val today = LocalDate(2026, 12, 11)
    private fun d(s: String) = LocalDate.parse(s)

    private fun item(
        kind: UpcomingDateKind = UpcomingDateKind.Single,
        expected: String? = "2026-12-14",
        earliest: String? = expected,
        latest: String? = expected,
        status: UpcomingStatus = UpcomingStatus.Upcoming,
        cadence: UpcomingCadence? = UpcomingCadence.Monthly,
        stepDays: Int? = null,
        usual: Long = 1549,
        varies: Boolean = false,
        min: Long? = usual,
        max: Long? = usual,
        merchant: String = "Netflix",
        dropAfter: String? = null,
        last: String = "2026-11-14",
        pending: Boolean = false,
        source: UpcomingSource = UpcomingSource.Detected,
        recent: Int = 6,
    ) = UpcomingCharge(
        id = "s_x", merchant = merchant, status = status,
        section = when (status) { UpcomingStatus.Late -> UpcomingSection.Late; UpcomingStatus.Unknown -> UpcomingSection.Unknown; else -> UpcomingSection.Next30 },
        onCard = true, cadence = cadence, stepDays = stepDays, expectedOn = expected?.let(::d), earliest = earliest?.let(::d),
        latest = latest?.let(::d), dateKind = kind, dropAfter = dropAfter?.let(::d), usual = Money(usual), amountVaries = varies,
        min = min?.let(::Money), max = max?.let(::Money), recentCount = recent, lastChargedOn = d(last), last = Money(usual), lastPending = pending, source = source,
    )

    private fun single(date: String, fresh: Boolean = true) = UpcomingDisplay.dateText(item(expected = date), today, fresh)
    private fun range(a: String, b: String, fresh: Boolean = true) =
        UpcomingDisplay.dateText(item(UpcomingDateKind.Range, expected = a, earliest = a, latest = b), today, fresh)

    private val xcel = item(UpcomingDateKind.Range, "2026-12-17", "2026-12-16", "2026-12-19", usual = 8400, varies = true, min = 7140, max = 9712, merchant = "Xcel Energy")
    private val spotify = item(expected = "2026-12-03", status = UpcomingStatus.Late, usual = 1199, merchant = "Spotify", dropAfter = "2027-01-02", last = "2026-11-03")
    private val costco = item(
        UpcomingDateKind.Unknown, expected = null, status = UpcomingStatus.Unknown, cadence = null, usual = 6500,
        merchant = "Costco Membership", last = "2026-02-09", source = UpcomingSource.Labeled,
    )

    @Test fun `single dates are Today, Tomorrow, a weekday within 6 days, then the date`() {
        assertEquals("Today", single("2026-12-11"))
        assertEquals("Tomorrow", single("2026-12-12"))
        assertEquals("Mon, Dec 14", single("2026-12-14"))
        assertEquals("Thu, Dec 17", single("2026-12-17"))
        assertEquals("Dec 18", single("2026-12-18"))
        assertEquals("Jan 3", single("2027-01-03"))
        assertEquals("Mar 2", single("2027-03-02"))
        assertEquals("Mar 2, 2028", single("2028-03-02"))
    }

    @Test fun `a stale list never uses relative words`() {
        assertEquals("Fri, Dec 11", single("2026-12-11", fresh = false))
        assertEquals("Sat, Dec 12", single("2026-12-12", fresh = false))
        assertEquals("Fri, Dec 18", single("2026-12-18", fresh = false))
        assertEquals("Dec 12–15", range("2026-12-12", "2026-12-15", fresh = false))
        assertEquals("Around Dec 12", UpcomingDisplay.dateText(item(UpcomingDateKind.Around, expected = "2026-12-12"), today, fresh = false))
        assertEquals("By Dec 11", UpcomingDisplay.dateText(item(UpcomingDateKind.By, "2026-12-10", "2026-12-09", "2026-12-11"), today, fresh = false))
    }

    @Test fun `ranges within and across months and years`() {
        assertEquals("Dec 16–19", range("2026-12-16", "2026-12-19"))
        assertEquals("Dec 30–Jan 2", range("2026-12-30", "2027-01-02"))
        assertEquals("Tomorrow–Dec 15", range("2026-12-12", "2026-12-15"))
        assertEquals("Mar 2–5, 2028", range("2028-03-02", "2028-03-05"))
        assertEquals("Dec 30, 2027–Jan 2, 2028", range("2027-12-30", "2028-01-02"))
    }

    @Test fun `around, by and unknown`() {
        assertEquals("Around Dec 22", UpcomingDisplay.dateText(item(UpcomingDateKind.Around, expected = "2026-12-22"), today, true))
        assertEquals("Around tomorrow", UpcomingDisplay.dateText(item(UpcomingDateKind.Around, expected = "2026-12-12"), today, true))
        assertEquals("By Dec 19", UpcomingDisplay.dateText(item(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-19"), today, true))
        assertEquals("By tomorrow", UpcomingDisplay.dateText(item(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-12"), today, true))
        assertEquals("Today", UpcomingDisplay.dateText(item(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-11"), today, true))
        assertEquals("Date unknown", UpcomingDisplay.dateText(costco, today, true))
    }

    @Test fun cadences() {
        fun c(cadence: UpcomingCadence?, step: Int? = null) = UpcomingDisplay.cadenceText(item(cadence = cadence, stepDays = step))
        assertEquals(
            listOf("Weekly", "Every 2 weeks", "Every 28 days", "Monthly", "Every 3 months", "Yearly", null),
            listOf(
                c(UpcomingCadence.Weekly), c(UpcomingCadence.Biweekly), c(UpcomingCadence.Monthly, 28), c(UpcomingCadence.Monthly),
                c(UpcomingCadence.Quarterly), c(UpcomingCadence.Yearly), c(null),
            ),
        )
    }

    @Test fun amounts() {
        assertEquals("$15.49", UpcomingDisplay.amountText(item()))
        assertEquals("$310.00", UpcomingDisplay.amountText(item(usual = 31000)))
        assertEquals("about $84", UpcomingDisplay.amountText(xcel))
        assertEquals("about $85", UpcomingDisplay.amountText(item(usual = 8450, varies = true)))
    }

    @Test fun subtitles() {
        assertEquals("Tomorrow · Weekly", UpcomingDisplay.subtitle(item(expected = "2026-12-12", cadence = UpcomingCadence.Weekly), today, true, onCard = true))
        assertEquals("Sat, Dec 12 · Weekly", UpcomingDisplay.subtitle(item(expected = "2026-12-12", cadence = UpcomingCadence.Weekly), today, false, onCard = true))
        assertEquals("Mon, Dec 14 · Monthly", UpcomingDisplay.subtitle(item(), today, true, onCard = false))
        assertEquals("Dec 16–19 · Monthly", UpcomingDisplay.subtitle(xcel, today, true, onCard = true))
        assertEquals("Late · expected Dec 3", UpcomingDisplay.subtitle(spotify, today, true, onCard = true))
        assertEquals("Expected Dec 3 · Monthly", UpcomingDisplay.subtitle(spotify, today, true, onCard = false))
        assertEquals("Last charged Feb 9 · labeled Recurring", UpcomingDisplay.subtitle(costco, today, true, onCard = false))
        assertEquals("Last charged Feb 9", UpcomingDisplay.subtitle(costco.copy(source = UpcomingSource.Detected), today, true, onCard = false))
    }

    @Test fun `spoken rows`() {
        assertEquals("Xcel Energy, about 84 dollars, expected between December 16 and 19, monthly", UpcomingDisplay.accessibilityText(xcel, today, true))
        assertEquals("Spotify, late, expected December 3, $11.99, monthly", UpcomingDisplay.accessibilityText(spotify, today, true))
        assertEquals("Costco Membership, $65.00, date unknown, last charged February 9", UpcomingDisplay.accessibilityText(costco, today, true))
        assertEquals("Netflix, $15.49, expected tomorrow, monthly", UpcomingDisplay.accessibilityText(item(expected = "2026-12-12"), today, true))
        assertEquals("Netflix, $15.49, expected Saturday, December 12, monthly", UpcomingDisplay.accessibilityText(item(expected = "2026-12-12"), today, false))
        assertEquals("Netflix, $15.49, expected Monday, December 14, monthly", UpcomingDisplay.accessibilityText(item(), today, true))
        assertEquals(
            "Netflix, $15.49, expected between December 30 and January 2, monthly",
            UpcomingDisplay.accessibilityText(item(UpcomingDateKind.Range, "2026-12-31", "2026-12-30", "2027-01-02"), today, true),
        )
        assertEquals(
            "Netflix, $15.49, expected between tomorrow and December 15, monthly",
            UpcomingDisplay.accessibilityText(item(UpcomingDateKind.Range, "2026-12-13", "2026-12-12", "2026-12-15"), today, true),
        )
        assertEquals(
            "Netflix, $15.49, expected between March 2 and 5, 2028, monthly",
            UpcomingDisplay.accessibilityText(item(UpcomingDateKind.Range, "2028-03-03", "2028-03-02", "2028-03-05"), today, true),
        )
        assertEquals("Netflix, $15.49, expected around December 22, monthly", UpcomingDisplay.accessibilityText(item(UpcomingDateKind.Around, expected = "2026-12-22"), today, true))
        assertEquals(
            "Netflix, $15.49, expected by December 19, monthly",
            UpcomingDisplay.accessibilityText(item(UpcomingDateKind.By, "2026-12-10", "2026-12-08", "2026-12-19"), today, true),
        )
    }

    private fun list(total: Long, approx: Boolean, items: List<UpcomingCharge> = listOf(xcel)) =
        UpcomingList(today, 30, items, Money(total), approx, listOf(DismissedSeries("s_v", "Venmo")))

    @Test fun `totals and section titles, none when stale`() {
        assertEquals("About $2,356 in the next 30 days", UpcomingDisplay.totalText(list(235649, true), fresh = true))
        assertEquals("$1,612.49 in the next 30 days", UpcomingDisplay.totalText(list(161249, false), fresh = true))
        assertNull(UpcomingDisplay.totalText(list(235649, true), fresh = false))
        assertNull(UpcomingDisplay.totalText(list(0, false), fresh = true))
        assertEquals("Next 30 days · about $2,356", UpcomingDisplay.sectionTitle(UpcomingSection.Next30, list(235649, true), true))
        assertEquals("Next 30 days · $1,612.49", UpcomingDisplay.sectionTitle(UpcomingSection.Next30, list(161249, false), true))
        assertEquals("Next 30 days", UpcomingDisplay.sectionTitle(UpcomingSection.Next30, list(235649, true), false))
        assertEquals(
            listOf("Late", "Later", "Date unknown"),
            listOf(UpcomingSection.Late, UpcomingSection.Later, UpcomingSection.Unknown).map { UpcomingDisplay.sectionTitle(it, list(1, true), true) },
        )
        assertNull(UpcomingDisplay.cardEmptyText(list(235649, true)))
        assertEquals("Nothing due in the next 30 days.", UpcomingDisplay.cardEmptyText(list(0, false, listOf(spotify))))
        assertEquals(listOf(UpcomingSection.Late, UpcomingSection.Next30, UpcomingSection.Unknown), UpcomingDisplay.sections(list(1, true, listOf(spotify, xcel, costco))))
    }

    @Test fun `series sheet`() {
        val v = UpcomingDisplay.sheetModel(xcel, today, true)
        assertEquals(listOf("Xcel Energy", "Dec 16–19", "about $84", "Monthly"), listOf(v.title, v.nextCharge, v.usually, v.howOften))
        assertEquals("Between $71.40 and $97.12 over the last 6 charges.", v.rangeNote)
        assertNull(v.lateNote)
        assertEquals("Between $71.40 and $97.12 over the last 3 charges.", UpcomingDisplay.sheetModel(xcel.copy(recentCount = 3), today, true).rangeNote)
        assertEquals(
            "Next charge, between December 16 and 19. Usually, about 84 dollars. How often, monthly. Between $71.40 and $97.12 over the last 6 charges.",
            v.accessibilityText,
        )

        val late = UpcomingDisplay.sheetModel(spotify, today, true)
        assertEquals("Late", late.nextCharge)
        assertEquals("Expected Dec 3, no charge yet. It leaves this list if nothing comes by Jan 2.", late.lateNote)
        assertNull(late.rangeNote)
        assertEquals(
            "Next charge, late. Usually, $11.99. How often, monthly. Expected December 3, no charge yet. It leaves this list if nothing comes by January 2.",
            late.accessibilityText,
        )

        val unknown = UpcomingDisplay.sheetModel(costco, today, true)
        assertEquals(listOf("Date unknown", "$65.00", null), listOf(unknown.nextCharge, unknown.usually, unknown.howOften))
        assertEquals("Not enough charges yet to tell when it repeats.", unknown.unknownNote)

        val pending = UpcomingDisplay.sheetModel(item(expected = "2027-01-11", last = "2026-12-11", pending = true), today, true)
        assertEquals("Charged Dec 11 · pending", pending.pendingNote)
        assertEquals("Next charge, January 11. Usually, $15.49. How often, monthly. Charged December 11, pending.", pending.accessibilityText)
    }

    @Test fun `snackbars and fixed copy`() {
        assertEquals("Xcel Energy won't show as upcoming.", UpcomingDisplay.dismissedMessage("Xcel Energy"))
        assertEquals("Xcel Energy is back in Upcoming.", UpcomingDisplay.restoredMessage("Xcel Energy"))
        assertEquals("Found from charges that repeat. Label a purchase Recurring to add its merchant.", UpcomingDisplay.INFO_NOTE)
        assertEquals("Stop showing it here and stop labeling new charges Recurring", UpcomingDisplay.NOT_RECURRING_SUBTITLE)
    }

    @Test fun `the sample data reads like the mockup's card`() {
        val data = FakeQualitySpendData()
        val list = data.upcoming
        assertEquals("About $2,356 in the next 30 days", UpcomingDisplay.totalText(list, fresh = true))
        assertEquals(
            listOf(
                "Spotify" to "Late · expected Nov 20",
                "Little Sprouts Daycare" to "Tomorrow · Weekly",
                "Netflix" to "Tue, Dec 1 · Monthly",
                "Xcel Energy" to "Dec 3–6 · Monthly",
            ),
            list.cardItems.map { it.merchant to UpcomingDisplay.subtitle(it, data.today, true, onCard = true) },
        )
    }

    @Test fun `unknown wire values read as safe defaults`() {
        val dto = UpcomingItemDto(
            "s_x", "New", status = "paused", section = "someday", onCard = false, cadence = "fortnightly", stepDays = null,
            expectedOn = null, earliest = null, latest = null, dateKind = "vague", dropAfter = null, usualCents = 100,
            amountVaries = false, minCents = null, maxCents = null, recentCount = 0, lastChargedOn = "2026-12-01", lastCents = 100,
            lastPending = false, source = "magic",
        ).toDomain()
        assertEquals(
            listOf<Any?>(UpcomingStatus.Unknown, UpcomingSection.Later, null, UpcomingDateKind.Unknown, UpcomingSource.Detected),
            listOf(dto.status, dto.section, dto.cadence, dto.dateKind, dto.source),
        )
    }
}
