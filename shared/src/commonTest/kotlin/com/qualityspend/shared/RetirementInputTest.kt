package com.qualityspend.shared

import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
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
        assertEquals("\$102,948 · 4%, employer 75% up to 4%", RetirementDisplay.payText(kelly.toDraft()))
        assertEquals("\$182,199 · no contributions", RetirementDisplay.payText(matt.toDraft()))
        assertEquals("\$182,199 · pension 3%", RetirementDisplay.payText(matt.toDraft().copy(pensionBp = 300)))
        assertEquals(
            "\$102,948 · 4%, employer 75% up to 4%, pension 2.5%",
            RetirementDisplay.payText(kelly.toDraft().copy(pensionBp = 250)),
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
        val s = RetirementDisplay.chartSeries(c, people)
        assertEquals(c.values[0], s.tops[0])
        assertEquals(c.totals, s.tops[1])
        assertEquals(4, s.markers.size)
        val kellyDraws = s.markers.single { it.position == 1 && !it.stop }
        assertEquals(c.stackedAt(1, c.withdrawalYears[1]), kellyDraws.value)
        assertEquals(c.years.size, s.scrubReadouts.size)
        assertEquals(RetirementDisplay.chartScrubReadout(c, people, 2041), s.scrubReadouts[c.years.indexOf(2041)])
        // Stopped already: no stop marker.
        val past = listOf(matt.copy(stopWorkMonth = YearMonth(2026, 3)))
        val sp = RetirementDisplay.chartSeries(RetirementMath.chart(past, RetirementSettings(), today), past)
        assertNotNull(sp.markers.single { !it.stop })
        assertEquals(1, sp.markers.size)
    }
}
