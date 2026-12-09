package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Typed answers, editor ranges and the editors' sentences (person settings and the Add person wizard). */
class RetirementInputTest {
    private val today = YearMonth(2026, 12)
    private val data = FakeQualitySpendData()
    private val matt = data.retirementMatt
    private val kelly = data.retirementKelly

    @Test fun `parsing amounts and percents uses the server's limits`() {
        assertEquals(Money(105_000_025), RetirementInput.parseAmount("$1,050,000.25"))
        assertNull(RetirementInput.parseAmount(""))
        assertNull(RetirementInput.parseAmount("lots"))
        assertNull(RetirementInput.parseAmount("-1"))
        assertNull(RetirementInput.parseAmount("1000000001")) // over $1B
        assertEquals(400, RetirementInput.parsePercent("4", RetirementMath.PERCENT_MAX_BP))
        assertEquals(250, RetirementInput.parsePercent("2.5%", RetirementMath.PERCENT_MAX_BP))
        assertEquals(0, RetirementInput.parsePercent(" ", RetirementMath.PERCENT_MAX_BP))
        assertNull(RetirementInput.parsePercent(" ", RetirementMath.TAX_MAX_BP, blankIsZero = false))
        assertNull(RetirementInput.parsePercent("101", RetirementMath.PERCENT_MAX_BP))
        assertEquals(20_000, RetirementInput.parsePercent("200", RetirementMath.MATCH_MAX_BP))
        assertNull(RetirementInput.parsePercent("200.5", RetirementMath.MATCH_MAX_BP))
        assertEquals("102,948", RetirementInput.amountText(kelly.salary))
        assertEquals("416,672.81", RetirementInput.amountText(kelly.balance))
        assertEquals("2.5", RetirementInput.percentText(250))
    }

    @Test fun `pay form validates per field and its values pass the server's check`() {
        val form = RetirementPayForm.from(kelly.toDraft())
        val (ok, values) = form.validate()
        assertNull(ok.salaryError)
        assertEquals(kelly.toDraft(), values!!.applyTo(kelly.toDraft()))
        val (bad, none) = form.copy(salaryText = "abc", matchText = "250").validate()
        assertNull(none)
        assertEquals("Enter an amount.", bad.salaryError)
        assertEquals("Enter a percent from 0 to 200%.", bad.matchError)
        assertNull(bad.contributionError)
        // Whatever the form accepts, RetirementMath.problem accepts.
        val edge = form.copy(salaryText = "1000000000", contributionText = "100", matchText = "200", matchUpToText = "100", pensionText = "100")
        assertNull(RetirementMath.problem(edge.values()!!.applyTo(kelly.toDraft()), today))
    }

    @Test fun `pay sentences`() {
        assertEquals("\$102,948 · 4%, employer 75% up to 4%", RetirementDisplay.payText(kelly.toDraft(), AmountVisibility.Shown))
        assertEquals("\$182,199 · no contributions", RetirementDisplay.payText(matt.toDraft(), AmountVisibility.Shown))
        assertEquals("\$182,199 · pension 3%", RetirementDisplay.payText(matt.toDraft().copy(pensionBp = 300), AmountVisibility.Shown))
        assertEquals(
            "\$102,948 · 4%, employer 75% up to 4%, pension 2.5%",
            RetirementDisplay.payText(kelly.toDraft().copy(pensionBp = 250), AmountVisibility.Shown),
        )
        val form = RetirementPayForm.from(kelly.toDraft())
        assertEquals("\$7,206 a year goes in: \$4,118 contribution + \$3,088 match.", RetirementDisplay.paySummary(form))
        assertEquals(
            "\$9,350 a year goes in: \$6,050 contribution + \$3,300 match.",
            RetirementDisplay.paySummary(form.copy(salaryText = "110,000", contributionText = "5.5")),
        )
        assertEquals("Nothing goes in while working.", RetirementDisplay.paySummary(RetirementPayForm.from(matt.toDraft())))
        assertNull(RetirementDisplay.paySummary(form.copy(matchText = "x")))
    }

    @Test fun `editor ranges`() {
        val birth = RetirementInput.birthRange(kelly, today)
        assertEquals(YearMonth(1926, 12), birth.start)
        assertEquals(YearMonth(2008, 12), birth.endInclusive)
        // Never after the stop month.
        assertEquals(YearMonth(2000, 1), RetirementInput.birthRange(kelly.copy(stopWorkMonth = YearMonth(2000, 1)), today).endInclusive)
        val stop = RetirementInput.stopRange(kelly, today)
        assertEquals(today, stop.start)
        assertEquals(YearMonth(2041, 7), stop.endInclusive) // turns 60
        // Already past the withdrawal age: this month is still offered.
        assertEquals(today, RetirementInput.stopRange(kelly.copy(withdrawalAge = 40), today).endInclusive)
    }

    @Test fun `withdrawal fix`() {
        val late = kelly.copy(stopWorkMonth = YearMonth(2043, 7))
        assertEquals(62, RetirementInput.withdrawalFixAge(late, today))
        assertEquals(
            "Turns 60 in Jul 2041, before stopping work in Jul 2043. Move the stop date or start withdrawals at 62.",
            RetirementDisplay.withdrawalFixText(late, 62),
        )
        assertNull(RetirementInput.withdrawalFixAge(kelly, today))
        // A stop month in the past needs no fix (withdrawals start now at the latest).
        assertNull(RetirementInput.withdrawalFixAge(kelly.copy(stopWorkMonth = YearMonth(2026, 3), withdrawalAge = 30), today))
    }

    @Test fun `wizard ranges and defaults`() {
        assertEquals(YearMonth(1926, 12)..YearMonth(2008, 12), RetirementInput.birthRange(today))
        assertEquals(1986, RetirementInput.birthStartYear(today))
        // Withdrawals start the month Kelly turns 60; a person already past it stops this month.
        assertEquals(YearMonth(2041, 7), RetirementInput.defaultStopMonth(kelly.birthMonth, 60, today))
        assertEquals(today, RetirementInput.defaultStopMonth(YearMonth(1960, 1), 60, today))
        assertEquals(today..YearMonth(2101, 7), RetirementInput.wizardStopRange(kelly.birthMonth, today))
        assertEquals(45..120, RetirementInput.wizardAgeRange(kelly.birthMonth, today))
        assertEquals("Enter a name.", RetirementInput.nameProblem("  "))
        assertNotNull(RetirementInput.nameProblem("x".repeat(41)))
        assertNull(RetirementInput.nameProblem(" Kelly "))
    }

    @Test fun `wizard range boundaries`() {
        // birthRange(today): exactly 18 and 100 today, never before 1900.
        assertEquals(YearMonth(1926, 1)..YearMonth(2008, 1), RetirementInput.birthRange(YearMonth(2026, 1)))
        assertEquals(RetirementMath.MIN_BIRTH_MONTH..YearMonth(1972, 6), RetirementInput.birthRange(YearMonth(1990, 6)))
        // defaultStopMonth: the month they turn the age, or this month once that's past (equal counts as now).
        assertEquals(today, RetirementInput.defaultStopMonth(YearMonth(1966, 12), 60, today))
        assertEquals(YearMonth(2027, 1), RetirementInput.defaultStopMonth(YearMonth(1967, 1), 60, today))
        assertEquals(today, RetirementInput.defaultStopMonth(YearMonth(1966, 11), 60, today))
        // wizardStopRange: this month to turning 120; the oldest birth month offered still has room.
        assertEquals(today..YearMonth(2046, 12), RetirementInput.wizardStopRange(YearMonth(1926, 12), today))
        // Already past 120 (only reachable through stale data): this month only.
        assertEquals(today..today, RetirementInput.wizardStopRange(YearMonth(1900, 1), today))
        // wizardAgeRange: from today's age (birthday this month counts), never below 1.
        assertEquals(60..120, RetirementInput.wizardAgeRange(YearMonth(1966, 12), today))
        assertEquals(59..120, RetirementInput.wizardAgeRange(YearMonth(1967, 1), today))
        assertEquals(1..120, RetirementInput.wizardAgeRange(today, today))
    }

    @Test fun `wizard sentences`() {
        val r = RetirementMath.project(kelly, RetirementSettings(), today)
        assertEquals("Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60, 4 yrs later", RetirementDisplay.wizardStopSummary(r))
        val now = RetirementMath.project(kelly.copy(withdrawalAge = 56), RetirementSettings(), today)
        assertEquals("Stops at 56 in Jul 2037 · withdrawals start Jul 2037 at 56", RetirementDisplay.wizardStopSummary(now))

        val review = RetirementDisplay.review(kelly.toDraft(), RetirementSettings(), today)
        assertEquals("Kelly, Jul 1981 (45)", review.nameAndBirth)
        assertEquals("$102,948 · 4%, employer 75% up to 4%", review.pay)
        assertEquals("$416,672.81", review.balance)
        assertEquals("Jul 2037 · withdrawals Jul 2041 at 60", review.stop)
        assertEquals("40 years", review.years)
        assertEquals("At 7% / 5%: $1,258,855 in Jul 2041, $4,402/mo after tax if spent down.", review.projection)
        assertEquals(listOf("$1,258,855", "$4,402/mo"), review.projectionEmphasis)
        assertEquals("1 year", RetirementDisplay.review(kelly.toDraft().copy(retirementYears = 1), RetirementSettings(), today).years)
    }

    @Test fun `visit message names the newest change`() {
        val d = kelly.toDraft()
        assertEquals("Kelly's withdrawals now start at 61", RetirementDisplay.visitMessage("Kelly", d, d.copy(withdrawalAge = 61, stopWorkMonth = YearMonth(2042, 7))))
        assertEquals("Kelly stops working Jul 2038", RetirementDisplay.visitMessage("Kelly", d, d.copy(stopWorkMonth = YearMonth(2038, 7))))
        assertEquals("Kelly's birth date is now Aug 1981", RetirementDisplay.visitMessage("Kelly", d, d.copy(birthMonth = YearMonth(1981, 8))))
        assertEquals("Kelly's money now lasts 31 years", RetirementDisplay.visitMessage("Kelly", d, d.copy(retirementYears = 31)))
    }

    @Test fun `chart series stacks bands and places markers`() {
        val people = listOf(matt, kelly)
        val c = RetirementMath.chart(people, RetirementSettings(), today)
        val s = RetirementDisplay.chartSeries(c, people, AmountVisibility.Shown)
        assertEquals(c.values[0], s.tops[0])
        assertEquals(c.totals, s.tops[1])
        assertEquals(4, s.markers.size)
        val kellyDraws = s.markers.single { it.position == 1 && !it.stop }
        assertEquals(c.stackedAt(1, c.withdrawalYears[1]), kellyDraws.value)
        assertEquals(c.years.size, s.scrubReadouts.size)
        assertEquals(RetirementDisplay.chartScrubReadout(c, people, 2041, AmountVisibility.Shown), s.scrubReadouts[c.years.indexOf(2041)])
        // Stopped already: no stop marker.
        val past = listOf(matt.copy(stopWorkMonth = YearMonth(2026, 3)))
        val sp = RetirementDisplay.chartSeries(RetirementMath.chart(past, RetirementSettings(), today), past, AmountVisibility.Shown)
        assertNotNull(sp.markers.single { !it.stop })
        assertEquals(1, sp.markers.size)
    }

    @Test fun `match applies once something goes in`() {
        val form = RetirementPayForm()
        assertEquals(
            listOf(false, false, false, true, true),
            listOf("", "0", "0.0", "abc", "3").map { RetirementDisplay.payMatchApplies(form.copy(contributionText = it)) },
        )
        val amount = form.copy(contributionKind = ContributionKind.Amount, contributionText = "3")
        assertEquals(
            listOf(false, false, true, true),
            listOf("", "0", "abc", "250").map { RetirementDisplay.payMatchApplies(amount.copy(contributionAmountText = it)) },
        )
    }

    @Test fun `employer adds as a monthly amount hides and skips the cap`() {
        val amount = kelly.toDraft().copy(matchKind = ContributionKind.Amount, matchMonthly = Money(20_000))
        assertEquals("\$102,948 · 4%, employer \$200 a month", RetirementDisplay.payText(amount, AmountVisibility.Shown))
        assertEquals("\$•••• · 4%, employer \$•••• a month", RetirementDisplay.payText(amount, AmountVisibility.Hidden))
        // Counts with nothing put in.
        assertEquals("\$102,948 · employer \$200 a month", RetirementDisplay.payText(amount.copy(contributionBp = 0), AmountVisibility.Shown))

        val form = RetirementPayForm.from(amount)
        assertEquals(ContributionKind.Amount, form.matchKind)
        assertEquals("200", form.matchAmountText)
        assertEquals(false, form.showsMatchCap)
        assertEquals("\$6,518 a year goes in: \$4,118 contribution + \$2,400 match.", RetirementDisplay.paySummary(form))
        // A bad (hidden) cap or match percent doesn't block; the amount is checked.
        val (ok, values) = form.copy(matchText = "x", matchUpToText = "y").validate()
        assertNull(ok.matchUpToError)
        assertEquals(amount, values!!.applyTo(amount))
        assertEquals(RetirementInput.MONTHLY_PROBLEM, form.copy(matchAmountText = "lots").validate().first.matchError)
        // Back to percent: 75% up to 4% as before, the $200 kept.
        assertEquals(kelly.toDraft().copy(matchMonthly = Money(20_000)), form.copy(matchKind = ContributionKind.Percent).values()!!.applyTo(amount))
        // The match fields stay on at 0% put in when the employer adds an amount.
        assertEquals(true, RetirementDisplay.payMatchApplies(form.copy(contributionText = "0")))
        assertEquals("Check the employer's monthly amount.", RetirementMath.problem(amount.copy(matchMonthly = Money(1_000_000_001)), today))
    }

    @Test fun `puts in as a monthly amount`() {
        assertEquals(Money(41_250), RetirementInput.parseMonthly("$412.50"))
        assertEquals(Money.ZERO, RetirementInput.parseMonthly(" "))
        assertNull(RetirementInput.parseMonthly("-5"))
        assertNull(RetirementInput.parseMonthly("10000000.01")) // over $10M a month
        val amount = kelly.toDraft().copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money(50_000))
        assertEquals("\$102,948 · \$500 a month, employer 75% up to 4%", RetirementDisplay.payText(amount, AmountVisibility.Shown))
        assertEquals("\$•••• · \$•••• a month, employer 75% up to 4%", RetirementDisplay.payText(amount, AmountVisibility.Hidden))
        assertEquals("hidden, hidden a month, employer 75% up to 4%", RetirementDisplay.paySpoken(amount, AmountVisibility.Hidden))
        assertEquals("\$102,948 · no contributions", RetirementDisplay.payText(amount.copy(contributionMonthly = Money.ZERO, pensionBp = 0), AmountVisibility.Shown))

        // The form opens on the saved kind; switching keeps both texts and only the shown one is checked and saved.
        val form = RetirementPayForm.from(amount)
        assertEquals(ContributionKind.Amount, form.contributionKind)
        assertEquals("500", form.contributionAmountText)
        assertEquals("4", form.contributionText)
        // $6,000 in, match on up to 4% of $102,948 ($4,117.92) at 75%.
        assertEquals("\$9,088 a year goes in: \$6,000 contribution + \$3,088 match.", RetirementDisplay.paySummary(form))
        assertEquals("\$4,200 a year goes in: \$2,400 contribution + \$1,800 match.", RetirementDisplay.paySummary(form.copy(contributionAmountText = "200")))
        val (bad, none) = form.copy(contributionAmountText = "lots").validate()
        assertNull(none)
        assertEquals(RetirementInput.MONTHLY_PROBLEM, bad.contributionError)
        // A wrong percent while the amount is shown doesn't block, and the saved percent stays.
        val saved = form.copy(contributionText = "abc", contributionAmountText = "250").values()!!.applyTo(amount)
        assertEquals(amount.copy(contributionMonthly = Money(25_000)), saved)
        // Back to percent: the amount is kept.
        val back = form.copy(contributionKind = ContributionKind.Percent).values()!!.applyTo(amount)
        assertEquals(kelly.toDraft().copy(contributionMonthly = Money(50_000)), back)
        assertNull(RetirementMath.problem(form.copy(contributionAmountText = "10,000,000").values()!!.applyTo(amount), today))
    }
}
