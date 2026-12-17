package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPhase
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Checks against the reference calc.js (which reproduces Matt's sheet to the cent) and the v4 brief's numbers. */
class RetirementMathTest {
    private val today = YearMonth(2026, 12) // Dec 2, 2026
    private val data = FakeQualitySpendData()
    private val matt = data.retirementMatt
    private val kelly = data.retirementKelly
    private val both = listOf(matt, kelly)
    private fun rates(before: Int, after: Int) = RetirementSettings(before, after, 2800)
    private fun c(dollarsAndCents: String) = Money.parse(dollarsAndCents)!!

    @Test fun `sheet parity at 9 and 6 percent`() {
        // The sheet puts in a fixed $305 a paycheck for Kelly ($7,320 a year): 4% of $183,000, no match.
        val sheetKelly = kelly.copy(salary = Money.dollars(183_000), contributionBp = 400, matchBp = 0, matchUpToBp = 0)
        val h = RetirementMath.household(listOf(matt, sheetKelly), rates(900, 600), today)
        assertEquals(c("3,023,565.33"), h.people[0].atWithdrawal)
        assertEquals(c("1,635,190.34"), h.people[1].atWithdrawal)
        assertEquals(c("25,802.34"), h.spendDown.beforeTax)
    }

    @Test fun `v4 check numbers at 7 and 5 percent`() {
        val h = RetirementMath.household(both, rates(700, 500), today)
        val (m, k) = h.people
        assertEquals(c("2,387,672.04"), m.atWithdrawal)
        assertEquals(YearMonth(2039, 9), m.withdrawalMonth)
        assertEquals(c("139,149.14"), m.spendDownYearly)
        assertEquals(c("119,383.60"), m.keepPrincipalYearly)
        assertEquals(c("1,258,854.57"), k.atWithdrawal)
        assertEquals(YearMonth(2041, 7), k.withdrawalMonth)
        assertEquals(c("73,363.73"), k.spendDownYearly)
        assertEquals(c("62,942.73"), k.keepPrincipalYearly)
        assertEquals(c("17,709.41"), h.spendDown.beforeTax)
        assertEquals(c("12,750.77"), h.spendDown.afterTax)
        assertEquals(c("15,193.86"), h.keepPrincipal.beforeTax)
        assertEquals(c("10,939.58"), h.keepPrincipal.afterTax)
        assertEquals(c("1,424,373.39"), h.balanceToday)
        assertEquals(YearMonth(2041, 7), h.fullFrom)
        // Kelly: 4% + 75% match capped at 4% = $7,206.36 a year for 10 yrs 7 mo.
        assertEquals(c("7,206.36"), k.yearlyContribution)
        assertEquals(10 + 7 / 12.0, k.yearsWorking)
        assertEquals(4.0, k.yearsWaiting)
        assertEquals(c("76,267.31"), k.parts.added)
        assertEquals(c("765,914.45"), k.parts.growth)
        assertEquals(c("3,646,526.61"), h.sumAtStarts)
    }

    @Test fun `v4 check numbers at 9 and 6, and 15 and 12 percent`() {
        val h9 = RetirementMath.household(both, rates(900, 600), today)
        assertEquals(c("3,023,565.33"), h9.people[0].atWithdrawal)
        assertEquals(c("25,787.64"), h9.spendDown.beforeTax)
        assertEquals(c("18,567.10"), h9.spendDown.afterTax)
        assertEquals(c("23,280.51"), h9.keepPrincipal.beforeTax)
        assertEquals(c("16,761.96"), h9.keepPrincipal.afterTax)
        val h15 = RetirementMath.household(both, rates(1500, 1200), today)
        assertEquals(c("95,736.29"), h15.spendDown.beforeTax)
        assertEquals(c("68,930.13"), h15.spendDown.afterTax)
        assertEquals(c("94,707.43"), h15.keepPrincipal.beforeTax)
        assertEquals(c("68,189.35"), h15.keepPrincipal.afterTax)
    }

    @Test fun `employer match is capped at what the person puts in`() {
        val p = kelly.copy(salary = Money.dollars(100_000), contributionBp = 200, matchBp = 10_000, matchUpToBp = 600, pensionBp = 100)
        val y = RetirementMath.yearlyContribution(p)
        assertEquals(Money.dollars(2_000), y.you)
        assertEquals(Money.dollars(2_000), y.match) // not 6%: only 2% goes in
        assertEquals(Money.dollars(1_000), y.pension)
        assertEquals(Money.dollars(5_000), y.total)
    }

    @Test fun `a monthly amount puts in 12 times it, matched up to the cap's share of salary`() {
        val p = kelly.copy(
            salary = Money.dollars(100_000), contributionKind = ContributionKind.Amount, contributionMonthly = Money.dollars(250),
            contributionBp = 9_000, matchBp = 5_000, matchUpToBp = 600, pensionBp = 100,
        )
        val y = RetirementMath.yearlyContribution(p)
        assertEquals(Money.dollars(3_000), y.you) // the kept 90% doesn't count
        assertEquals(Money.dollars(1_500), y.match)
        assertEquals(Money.dollars(1_000), y.pension)
        // Over the cap: $12,000 in, match on 6% of $100,000 only.
        val over = RetirementMath.yearlyContribution(p.copy(contributionMonthly = Money.dollars(1_000)))
        assertEquals(Money.dollars(12_000), over.you)
        assertEquals(Money.dollars(3_000), over.match)
        // The same yearly amount as a percent projects the same plan (to a cent of float noise).
        val asAmount = kelly.copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money(34_316))
        val a = RetirementMath.project(asAmount, rates(700, 500), today)
        val b = RetirementMath.project(kelly, rates(700, 500), today)
        assertEquals(b.yearlyContribution, a.yearlyContribution)
        assertTrue(kotlin.math.abs(a.atWithdrawal.cents - b.atWithdrawal.cents) <= 1)
        // Checked like the server: $10M a month at most.
        assertEquals("Check the monthly contribution.", RetirementMath.problem(asAmount.copy(contributionMonthly = Money(1_000_000_001)).toDraft(), today))
    }

    @Test fun `0 percent returns, nothing grows and spend it down is an even split`() {
        val h = RetirementMath.household(listOf(matt), rates(0, 0), today)
        val r = h.people.single()
        assertEquals(matt.balance, r.atWithdrawal)
        assertEquals(Money.ZERO, r.parts.growth)
        assertEquals(c("25,192.51"), r.spendDownYearly) // 1,007,700.58 / 40
        assertEquals(Money.ZERO, r.keepPrincipalYearly)
        assertEquals(c("1,511.55"), h.spendDown.afterTax)
    }

    @Test fun `a stop date in the past means no working years, withdrawals at the withdrawal age`() {
        val p = kelly.copy(stopWorkMonth = YearMonth(2020, 1))
        val r = RetirementMath.project(p, rates(700, 500), today)
        assertEquals(0.0, r.yearsWorking)
        assertEquals(14 + 7 / 12.0, r.yearsWaiting)
        assertEquals(today, r.stopMonth)
        assertEquals(YearMonth(2041, 7), r.withdrawalMonth)
        assertEquals(c("1,117,657.11"), r.atWithdrawal)
        assertEquals(Money.ZERO, r.parts.added)
        assertEquals("Stopped Jan 2020 · waits 14 yrs 7 mo · draws 40 yrs", RetirementDisplay.phaseCaption(p, r, today))
    }

    @Test fun `a withdrawal age before the stop month starts withdrawals at the stop month`() {
        val p = kelly.copy(withdrawalAge = 50)
        val r = RetirementMath.project(p, rates(700, 500), today)
        assertEquals(YearMonth(2037, 7), r.withdrawalMonth)
        assertEquals(0.0, r.yearsWaiting)
        assertEquals(c("960,374.12"), r.atWithdrawal)
        assertEquals(c("55,968.84"), r.spendDownYearly)
        assertEquals(56, r.withdrawalStartAge)
        assertEquals("Works to Jul 2037 · no wait · draws 40 yrs", RetirementDisplay.phaseCaption(p, r, today))
        // A stop month this month and a past withdrawal age: withdrawals start now.
        val now = RetirementMath.project(matt.copy(stopWorkMonth = today, withdrawalAge = 40), rates(700, 500), today)
        assertEquals(today, now.withdrawalMonth)
        assertEquals(matt.balance, now.atWithdrawal)
    }

    @Test fun `one person gets a household, a chart and no Together card`() {
        val r = Retirement(RetirementSettings(), listOf(matt))
        val h = RetirementMath.household(r.people, r.settings, today)
        assertEquals(YearMonth(2039, 9), h.fullFrom)
        assertNull(RetirementDisplay.together(r.people, h, AmountVisibility.Shown))
        val chart = RetirementMath.chart(r.people, r.settings, today)
        assertTrue(RetirementDisplay.chartReadout(chart, r.people, AmountVisibility.Shown).startsWith("Peaks at "))
        assertEquals(listOf("Year", "Matt"), RetirementDisplay.chartTable(chart, r.people, AmountVisibility.Shown).header)
    }

    @Test fun `series follows the phases and ends at 0`() {
        val s = RetirementMath.series(kelly, rates(700, 500), today)
        assertEquals(2026.0, s.first().year)
        assertEquals(kelly.balance, s.first().balance)
        assertEquals(RetirementPhase.Drawing, s.last().phase)
        assertEquals(Money.ZERO, s.last().balance)
        assertEquals(2080.6, s.last().year) // today's year + 10 yrs 7 mo working + 4 waiting + 40 drawing
        val start = s.first { it.phase == RetirementPhase.Waiting && it.year == 2040.6 }
        assertEquals(c("1,258,854.57"), start.balance)
    }

    @Test fun `chart peak month is the withdrawal month, not the rounded point year`() {
        // Matt starts Sep 2039 (12 yrs 9 mo out); the point year rounds to x.8, which once read as Oct.
        val chart = RetirementMath.chart(listOf(matt), rates(700, 500), today)
        assertEquals(YearMonth(2039, 9), chart.peakMonth)
    }

    @Test fun `chart peaks at Kelly's withdrawal start and reaches 0 in 2081`() {
        val chart = RetirementMath.chart(both, rates(700, 500), today)
        assertEquals(c("3,610,158.03"), chart.peak)
        assertEquals(YearMonth(2041, 7), chart.peakMonth)
        assertEquals(2081, chart.endYear)
        assertEquals(2026, chart.years.first())
        assertEquals(c("1,320,889.90"), chart.values[0][chart.years.indexOf(2030)])
        assertEquals(c("1,210,138.35"), chart.values[1][chart.years.indexOf(2040)])
        assertEquals(c("1,424,373.39"), chart.totals.first())
        assertEquals(Money.ZERO, chart.totals.last())
        assertTrue(chart.stopYears.all { it != null })
        assertEquals("Together, peaks at \$3.61M in Jul 2041", RetirementDisplay.chartReadout(chart, both, AmountVisibility.Shown))
        assertEquals(
            "Stacked balance over time for Matt and Kelly. Peaks at \$3.61M in Jul 2041, reaches \$0 by 2081.",
            RetirementDisplay.chartDescription(chart, both, AmountVisibility.Shown),
        )
        assertEquals("2030 · Matt \$1.32M · Kelly \$578K · together \$1.90M", RetirementDisplay.chartScrubReadout(chart, both, 2030, AmountVisibility.Shown))
        val table = RetirementDisplay.chartTable(chart, both, AmountVisibility.Shown)
        assertEquals(listOf("Year", "Matt", "Kelly", "Together"), table.header)
        assertEquals(listOf("2026", "2030", "2035", "2040"), table.rows.take(4).map { it.first() })
        assertEquals(listOf("2081", "\$0", "\$0", "\$0"), table.rows.last())
        assertEquals(listOf("2026", "\$1.01M", "\$417K", "\$1.42M"), table.rows.first())
    }

    @Test fun `person card, Together card, dock and Overview strings`() {
        val zone = TimeZone.of("America/Chicago")
        val settings = rates(700, 500)
        val h = RetirementMath.household(both, settings, today)
        val m = RetirementDisplay.personCard(matt, h.people[0], today, zone, AmountVisibility.Shown)
        assertEquals("47", m.age)
        assertEquals("\$1,007,700.58", m.balance)
        assertEquals("Matt's balance today \$1,007,700.58, updated Nov 3, 2026. Update", m.balanceDescription)
        assertEquals("Works to Sep 2035 · waits 4 yrs · draws 40 yrs", m.phaseCaption)
        assertEquals("At withdrawals, Sep 2039", m.atWithdrawalLabel)
        assertEquals("\$2,387,672", m.atWithdrawal)
        assertEquals(listOf("Today \$1.01M", "Growth \$1.38M"), m.parts.map { "${it.label} ${it.text}" }) // nothing added
        assertEquals("Sep 2079", m.endLabel)
        assertEquals(
            "Matt: works until September 2035, withdrawals from September 2039 at 60, money lasts until September 2079.",
            m.timelineDescription,
        )
        assertEquals("45 today", RetirementDisplay.ageTodayText(kelly, today))
        assertEquals("Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60", RetirementDisplay.stopSummary(h.people[1]))

        val t = assertNotNull(RetirementDisplay.together(both, h, AmountVisibility.Shown))
        assertEquals("\$1,424,373.39", t.balanceToday)
        assertEquals("\$3,646,527", t.sumAtStarts)
        assertEquals("Matt Sep 2039 + Kelly Jul 2041", t.starts)

        val dock = assertNotNull(RetirementDisplay.income(h, settings, AmountVisibility.Shown))
        assertEquals("Per month from Jul 2041, after", dock.fromPrefix)
        assertEquals("28% tax", dock.taxLink)
        assertEquals("\$12,751", dock.spendDownAfterTax)
        assertEquals("\$17,709 before tax", dock.spendDownBeforeTax)
        assertEquals("\$10,940", dock.keepPrincipalAfterTax)
        assertEquals("\$15,194 before tax", dock.keepPrincipalBeforeTax)
        assertEquals("7.5% · 5%", RetirementDisplay.returnsSummary(settings.copy(roiBeforeBp = 750)))

        val ov = assertNotNull(RetirementDisplay.overview(Retirement(settings, both), today, AmountVisibility.Shown))
        assertEquals("Retirement savings today", ov.title)
        assertEquals("\$1,424,373.39", ov.balance)
        assertEquals("\$12,751/mo after tax starting in 2041", ov.line)
        assertEquals(
            "Retirement savings today \$1,424,373.39. \$12,751 a month after tax starting in 2041. Open Retirement",
            ov.description,
        )
        assertNull(RetirementDisplay.overview(Retirement(), today, AmountVisibility.Shown))
    }

    @Test fun `formatting helpers`() {
        assertEquals("\$0", RetirementDisplay.dollars(Money(49)))
        assertEquals("\$1", RetirementDisplay.dollars(Money(50)))
        assertEquals("\$12,751", RetirementDisplay.dollars(c("12,750.77")))
        assertEquals("\$950", RetirementDisplay.compact(Money.dollars(950)))
        assertEquals("\$1K", RetirementDisplay.compact(Money.dollars(1_000)))
        assertEquals("\$3.61M", RetirementDisplay.compact(c("3,610,158.03")))
        assertEquals("1 yr", RetirementDisplay.yearsMonths(1.0))
        assertEquals("10 yrs 7 mo", RetirementDisplay.yearsMonths(10 + 7 / 12.0))
        assertEquals("0 mo", RetirementDisplay.yearsMonths(0.0))
    }

    @Test fun `validation matches the server's`() {
        val d = kelly.toDraft()
        assertNull(RetirementMath.problem(d, today))
        assertEquals("Enter a name.", RetirementMath.problem(d.copy(name = "  "), today))
        assertEquals("Check the birth date.", RetirementMath.problem(d.copy(birthMonth = YearMonth(2027, 1)), today))
        assertEquals("Check the stop date.", RetirementMath.problem(d.copy(stopWorkMonth = YearMonth(1980, 1)), today))
        assertEquals("Check the contribution percentages.", RetirementMath.problem(d.copy(contributionBp = 10_001), today))
        assertEquals("Check the balance.", RetirementMath.problem(d.copy(balance = Money(-1)), today))
        // Withdrawals before the stop month are fine (the math clamps them).
        assertNull(RetirementMath.problem(d.copy(withdrawalAge = 30), today))
        assertNull(RetirementMath.problem(RetirementSettings(1500, 1200, 9900)))
        assertNotNull(RetirementMath.problem(RetirementSettings(1550, 500, 2800)))
        assertNotNull(RetirementMath.problem(RetirementSettings(700, 1250, 2800)))
    }

    @Test fun `earliest withdrawal age that doesn't start before the stop month`() {
        // Kelly (Jul 1981) stopping Jul 2043 turns 62 that month; stopping Aug 2043 needs 63.
        assertEquals(62, RetirementMath.earliestWithdrawalAge(YearMonth(1981, 7), YearMonth(2043, 7)))
        assertEquals(63, RetirementMath.earliestWithdrawalAge(YearMonth(1981, 7), YearMonth(2043, 8)))
        assertEquals(62, RetirementMath.earliestWithdrawalAge(YearMonth(1981, 7), YearMonth(2043, 1)))
        // Typed answers: Kelly's $102,948 at 4% with a 75% match up to 4% is $7,206 a year.
        val c = RetirementMath.yearlyContribution(kelly.toDraft().copy(salary = Money.dollars(102_948)))
        assertEquals(RetirementMath.yearlyContribution(kelly), c)
        assertEquals("\$7,206", RetirementDisplay.dollars(c.total))
    }

    @Test fun `chart axes`() {
        val chart = RetirementMath.chart(both, rates(700, 500), today)
        val axis = RetirementDisplay.chartValueAxis(chart, AmountVisibility.Shown)
        assertEquals(listOf("\$0", "\$2M", "\$4M"), axis.ticks.map { it.label })
        assertEquals(Money.dollars(4_000_000), axis.max)
        val one = RetirementDisplay.chartValueAxis(RetirementMath.chart(listOf(matt), rates(700, 500), today), AmountVisibility.Shown)
        assertEquals(listOf("\$0", "\$1M", "\$2M", "\$3M"), one.ticks.map { it.label })
        val small = RetirementDisplay.chartValueAxis(RetirementMath.chart(listOf(matt.copy(balance = Money.dollars(1_000), salary = Money(0))), rates(0, 0), today), AmountVisibility.Shown)
        assertEquals(listOf("\$0", "\$10K"), small.ticks.map { it.label })
        val half = RetirementDisplay.chartValueAxis(RetirementMath.chart(listOf(matt.copy(balance = Money.dollars(1_000_000), salary = Money(0))), rates(0, 0), today), AmountVisibility.Shown)
        assertEquals("\$0.5M", half.ticks[1].label)
        assertEquals(listOf(2026, 2040, 2060, 2080), RetirementDisplay.chartYearTicks(chart))
        assertEquals(listOf(2026, 2060, 2080), RetirementDisplay.chartYearTicks(chart, minGapYears = 25))
    }

    // ---------- Synced balances grow from their date (Matt, Dec 17 2026); typed ones count as entered today ----------

    @Test fun `a synced balance grows from its date on the exact elapsed time, a typed or future one doesn't`() {
        val now = kotlin.time.Instant.parse("2026-12-17T12:00:00Z")
        val monthAgo = kotlin.time.Instant.parse("2026-11-17T12:00:00Z")
        assertEquals(30.0 / 365.0, RetirementMath.growthYears(monthAgo, now), 1e-12)
        assertEquals(0.0, RetirementMath.growthYears(null, now))
        assertEquals(0.0, RetirementMath.growthYears(kotlin.time.Instant.parse("2026-12-19T12:00:00Z"), now), "future-dated")

        val settings = RetirementSettings()
        val synced = matt.copy(growsFrom = monthAgo, growthYears = RetirementMath.growthYears(monthAgo, now))
        assertEquals(matt.balance.cents * 1.07.pow(30.0 / 365.0), RetirementMath.startBalance(synced, settings), 1e-6)
        assertEquals(matt.balance.cents.toDouble(), RetirementMath.startBalance(matt, settings))
        val grown = RetirementMath.project(synced, settings, today)
        val typed = RetirementMath.project(matt, settings, today)
        assertTrue(grown.atWithdrawal.cents > typed.atWithdrawal.cents)
        // "Today" is the balance as shown; the catch-up counts as growth.
        assertEquals(matt.balance, grown.parts.today)
        // A typed balance is exactly as before: nothing changes with growsFrom unset.
        assertEquals(typed, RetirementMath.project(matt.copy(growsFrom = null, growthYears = 0.0), settings, today))
        assertEquals(
            (matt.balance.cents * 1.07.pow(30.0 / 365.0)).roundToLong(),
            RetirementMath.series(synced, settings, today).first().balance.cents,
        )
    }
}
