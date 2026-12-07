package com.qualityspend.shared

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.fake.FakeAppClock
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Math
import com.qualityspend.shared.model.Plan529Phase
import com.qualityspend.shared.model.Plan529Problem
import com.qualityspend.shared.model.Plan529Projection
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** design/529-projection/projection.md §7.1 and §8: the golden vectors' shape, phase edges, rounding and validation. */
class Plan529MathTest {
    private val dec26 = YearMonth(2026, 12)
    private fun plan(start: YearMonth, years: Int = 4, growthBp: Int = 600, contribution: Long = 0) = Plan529(growthBp, contribution, start, years)
    private fun project(p: Plan529, balance: Long?, today: YearMonth = dec26) = Plan529Math.project(p, balance?.let(::Money), today)

    /** Every projection ends at exactly $0 on the last draw month, and draws add up to what was there plus growth. */
    private fun assertEndsAtZero(r: Plan529Projection) {
        assertEquals(Money.ZERO, r.points.last().balance)
        assertEquals(r.lastDrawMonth.year * 12 + r.lastDrawMonth.month.ordinal, r.points.last().month)
        assertEquals(Money.ZERO, r.years.last().endBalance)
        val drawn = r.years.sumOf { it.drawn.cents }
        assertEquals(r.yearlyDraw!!.cents * (r.drawsLeft - 1) + r.lastDraw!!.cents, drawn)
        assertTrue(kotlin.math.abs(r.lastDraw!!.cents - r.yearlyDraw!!.cents) <= 10, "last draw ${r.lastDraw} vs ${r.yearlyDraw}")
    }

    @Test fun `G2 no growth, four even draws of exactly 2500`() {
        val r = project(plan(YearMonth(2027, 9), growthBp = 0), 1_000_000)!!
        assertEquals(Plan529Phase.Growing, r.phase)
        assertEquals(Money(1_000_000), r.peak)
        assertEquals(Money(250_000), r.yearlyDraw)
        assertEquals(Money(250_000), r.lastDraw)
        assertEndsAtZero(r)
    }

    @Test fun `G3 the last draw absorbs the leftover cent`() {
        val r = project(plan(YearMonth(2027, 9), years = 3, growthBp = 0), 1_000_000)!!
        assertEquals(Money(333_333), r.yearlyDraw)
        assertEquals(Money(333_334), r.lastDraw)
        assertEndsAtZero(r)
    }

    @Test fun `G4 a single draw is the whole grown balance`() {
        val r = project(plan(YearMonth(2027, 8), years = 1, growthBp = 700), 2_500_000)!!
        assertEquals(r.peak, r.lastDraw)
        assertEquals(r.peak, r.yearlyDraw)
        // 8 months at 7% a year: 25,000 × 1.07^(8/12).
        assertEquals(2_500_000 * 1.07.pow(8.0 / 12), r.peak!!.cents.toDouble(), 1.0)
        assertEndsAtZero(r)
    }

    @Test fun `G1 growing with contributions, the peak is the closed form`() {
        val r = project(plan(YearMonth(2031, 8), contribution = 25_000), 3_241_000)!!
        val q = 1.06.pow(1.0 / 12)
        val months = 56
        val closed = 3_241_000 * q.pow(months.toDouble()) + 25_000 * (q.pow(months.toDouble()) - 1) / (q - 1)
        assertEquals(closed, r.peak!!.cents.toDouble(), 1.0)
        assertEquals(YearMonth(2031, 8), r.peakMonth)
        assertEquals(Money(25_000L * months), r.years.fold(Money.ZERO) { a, y -> a + y.added })
        // Annuity-due at 6%: D = P · R / ((1 − 1.06^−4) · 1.06).
        val d = closed * 0.06 / ((1 - 1.06.pow(-4.0)) * 1.06)
        assertEquals(d, r.yearlyDraw!!.cents.toDouble(), 1.0)
        assertEquals(r.points.first(), com.qualityspend.shared.model.Plan529Point(dec26.year * 12 + 11, Money(3_241_000)))
        assertEndsAtZero(r)
    }

    @Test fun `G5 start this month draws now, no growth phase`() {
        val r = project(plan(dec26), 2_500_000)!!
        assertEquals(Plan529Phase.Drawing, r.phase)
        assertNull(r.peak)
        assertEquals(4, r.drawsLeft)
        assertEquals(dec26, r.firstDrawMonth)
        // Today's point, then the same month after its draw.
        assertEquals(Money(2_500_000), r.points[0].balance)
        assertEquals(Money(2_500_000) - r.yearlyDraw!!, r.points[1].balance)
        assertEndsAtZero(r)
    }

    @Test fun `G6 past start mid-year, the next draw is September and contributions are ignored`() {
        val r = project(plan(YearMonth(2025, 9), contribution = 25_000), 3_000_000)!!
        assertEquals(Plan529Phase.Drawing, r.phase)
        assertEquals(YearMonth(2027, 9), r.firstDrawMonth)
        assertEquals(2, r.drawsLeft) // 2027-09 and 2028-09 are left of 2025-09 … 2028-09
        assertTrue(r.years.all { it.added.isZero })
        assertEndsAtZero(r)
    }

    @Test fun `G7 and G8 on a draw month this month's draw is still to come`() {
        val g7 = project(plan(YearMonth(2025, 9)), 3_000_000, YearMonth(2026, 9))!!
        assertEquals(3, g7.drawsLeft)
        assertEquals(YearMonth(2026, 9), g7.firstDrawMonth)
        assertEndsAtZero(g7)
        val g8 = project(plan(YearMonth(2025, 9)), 800_000, YearMonth(2028, 9))!!
        assertEquals(1, g8.drawsLeft)
        assertEquals(Money(800_000), g8.lastDraw)
        assertEquals(listOf(Money(800_000), Money.ZERO), g8.points.map { it.balance })
    }

    @Test fun `G9 ended has no points`() {
        val r = project(plan(YearMonth(2020, 9)), 120_000)!!
        assertEquals(Plan529Phase.Ended, r.phase)
        assertEquals(YearMonth(2023, 9), r.lastDrawMonth)
        assertTrue(r.points.isEmpty())
        assertNull(r.yearlyDraw)
    }

    @Test fun `G10 and G11 zero balance`() {
        val flat = project(plan(YearMonth(2031, 8)), 0)!!
        assertTrue(flat.points.all { it.balance.isZero })
        assertEquals(Money.ZERO, flat.yearlyDraw)
        val added = project(plan(YearMonth(2031, 8), contribution = 25_000), 0)!!
        assertTrue(added.peak!! > Money(25_000L * 56))
        assertEndsAtZero(added)
    }

    @Test fun `G12 the largest plan doesn't overflow`() {
        val r = project(plan(YearMonth(2066, 12), years = 10, growthBp = 1200, contribution = 10_000_000), 100_000_000)!!
        assertTrue(r.peak!!.cents > 0)
        assertEndsAtZero(r)
    }

    @Test fun `G14 no balance, no projection, but the phase still shows`() {
        assertNull(project(plan(YearMonth(2031, 8)), null))
        assertEquals(Plan529Phase.Growing, Plan529Math.phase(plan(YearMonth(2031, 8)), dec26))
    }

    @Test fun `a negative balance projects from zero`() {
        val r = project(plan(YearMonth(2028, 8)), -5_000)!!
        assertEquals(Money.ZERO, r.balanceToday)
        assertEquals(Money.ZERO, r.points.first().balance)
    }

    @Test fun `phase edges T = S - 1, S, L, L + 1`() {
        val p = plan(YearMonth(2030, 8), years = 2) // L = 2031-08
        assertEquals(Plan529Phase.Growing, Plan529Math.phase(p, YearMonth(2030, 7)))
        assertEquals(Plan529Phase.Drawing, Plan529Math.phase(p, YearMonth(2030, 8)))
        assertEquals(Plan529Phase.Drawing, Plan529Math.phase(p, YearMonth(2031, 8)))
        assertEquals(Plan529Phase.Ended, Plan529Math.phase(p, YearMonth(2031, 9)))
        // A month before the start: one contribution, then draws.
        val r = project(p.copy(monthlyContributionCents = 10_000), 1_000_000, YearMonth(2030, 7))!!
        assertEquals(Money(10_000), r.years.fold(Money.ZERO) { a, y -> a + y.added })
        assertEndsAtZero(r)
    }

    @Test fun `G13 month boundary from the clock, one fewer contribution`() {
        val p = plan(YearMonth(2031, 8), contribution = 25_000)
        fun clock(d: LocalDate) = FakeAppClock(Instant.parse("${d}T12:00:00Z"), d)
        val dec = project(p, 3_241_000, clock(LocalDate(2026, 12, 31)).currentMonth())!!
        val jan = project(p, 3_241_000, clock(LocalDate(2027, 1, 1)).currentMonth())!!
        assertEquals(Money(25_000L * 56), dec.years.fold(Money.ZERO) { a, y -> a + y.added })
        assertEquals(Money(25_000L * 55), jan.years.fold(Money.ZERO) { a, y -> a + y.added })
        assertTrue(jan.peak!! < dec.peak!!)
    }

    @Test fun `table years run from this year to the last draw's year`() {
        val r = project(plan(YearMonth(2031, 8), contribution = 25_000), 3_241_000)!!
        assertEquals((2026..2034).toList(), r.years.map { it.year })
        assertEquals(Money(25_000), r.years.first().added) // December only
    }

    @Test fun `example and ranges`() {
        assertEquals(YearMonth(2036, 8), Plan529Math.exampleDrawStart(dec26))
        assertEquals(YearMonth(2037, 8), Plan529Math.exampleDrawStart(YearMonth(2027, 1)))
        assertEquals(Plan529(600, 0, YearMonth(2036, 8), 4), Plan529Math.example(dec26))
        assertEquals(YearMonth(2016, 12)..YearMonth(2066, 12), Plan529Math.drawStartRange(dec26))
        assertEquals(YearMonth(2016, 11)..YearMonth(2067, 1), Plan529Math.drawStartRange(dec26, Plan529Math.SERVER_SLACK_MONTHS))
    }

    @Test fun `G16 problems`() {
        val ok = plan(YearMonth(2031, 8))
        fun problem(p: Plan529, slack: Int = 0) = Plan529Math.problem(p, dec26, slack)
        assertNull(problem(ok))
        assertEquals(Plan529Problem("growthBp", "Growth must be 0% to 12% in 0.5% steps."), problem(ok.copy(growthBp = 650 + 25)))
        assertNull(problem(ok.copy(growthBp = 650)))
        assertEquals("growthBp", problem(ok.copy(growthBp = 1250))?.field)
        assertEquals(Plan529Problem("monthlyContributionCents", "Monthly amount must be \$0 to \$100,000."), problem(ok.copy(monthlyContributionCents = -100)))
        assertEquals("monthlyContributionCents", problem(ok.copy(monthlyContributionCents = 10_000_001))?.field)
        assertNull(problem(ok.copy(monthlyContributionCents = 10_000_000)))
        assertEquals(Plan529Problem("drawYears", "Years of draws must be 1 to 10."), problem(ok.copy(drawYears = 0)))
        assertEquals("drawYears", problem(ok.copy(drawYears = 11))?.field)
        val range = Plan529Problem("drawStartMonth", "Draw start must be within 10 years before and 40 years after this month.")
        assertEquals(range, problem(ok.copy(drawStartMonth = YearMonth(2016, 11))))
        assertNull(problem(ok.copy(drawStartMonth = YearMonth(2016, 12))))
        assertNull(problem(ok.copy(drawStartMonth = YearMonth(2066, 12))))
        assertEquals(range, problem(ok.copy(drawStartMonth = YearMonth(2067, 1))))
        assertNull(problem(ok.copy(drawStartMonth = YearMonth(2067, 1)), slack = 1))
        assertEquals(
            Plan529Problem("drawStartMonth", "Draw start must be a month like 2031-08."),
            Plan529Math.problem(600, 0, "2066-13", 4, dec26),
        )
    }

    /** The wire DTO maps to the model and back; an account without one has no plan. */
    @Test fun `plan529 maps from the account DTO and back`() {
        val dto = Plan529Dto(600, 25_000, "2031-08", 4)
        val account = QualitySpendJson.decodeFromString(
            AccountDto.serializer(),
            """{"id":"a","name":"Kids 529","mask":"5521","type":"investment","subtype":"529","plan529":{"growthBp":600,"monthlyContributionCents":25000,"drawStartMonth":"2031-08","drawYears":4}}""",
        ).toDomain()
        assertEquals(plan(YearMonth(2031, 8), contribution = 25_000), account.plan529)
        assertEquals(dto, account.plan529!!.toDto())
        assertNull(AccountDto("b", "Visa", null, "credit", "credit card").toDomain().plan529)
        assertNull(dto.copy(drawStartMonth = "2031-8").toDomain())
    }
}
