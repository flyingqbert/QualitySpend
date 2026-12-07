package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility.Hidden
import com.qualityspend.shared.display.AmountVisibility.Shown
import com.qualityspend.shared.display.Plan529Display
import com.qualityspend.shared.display.Plan529ViewKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Input
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** §3–§5 copy: readouts, summaries (singular forms), the example, states, hidden variants and spoken strings. */
class Plan529DisplayTest {
    private val dec26 = YearMonth(2026, 12)
    private val saved = Plan529(600, 25_000, YearMonth(2031, 8), 4)
    private val balance = Money(3_241_000)

    @Test fun `saved plan, shown`() {
        val v = Plan529Display.view(saved, balance, dec26, Shown)
        assertEquals(Plan529ViewKind.Projection, v.kind)
        assertFalse(v.example)
        assertEquals("Peaks at \$58.6K in Aug 2031", v.readout)
        assertEquals("Peaks at \$58,587 in August 2031", v.readoutSpoken)
        val s = v.summary!!
        assertEquals("\$15,951 a year", s.headline)
        assertEquals("for 4 years, Aug 2031 – Jul 2035", s.detail)
        assertEquals("Based on today's balance of \$32,410", s.basis)
        assertEquals("\$15,951 a year for 4 years, August 2031 to July 2035, based on today's balance of \$32,410", s.spoken)
        val c = v.chart!!
        assertEquals(
            "Projected balance. \$32,410 today, grows to \$58,587 by August 2031, then pays \$15,951 a year for 4 years, reaching \$0 in August 2034.",
            c.description,
        )
        assertEquals(listOf("2026", "2031", "2034"), c.xTicks.map { it.label })
        assertEquals(listOf("2026", "2034"), c.xTicksLarge.map { it.label })
        assertEquals(listOf("Today", "Draws start"), c.keys)
        assertEquals(listOf(false, true), c.markers.map { it.filled })
        assertEquals("Dec 2026 · \$32.4K", c.scrubReadouts.first())
        assertEquals("August 2034, \$0", c.scrubSpoken.last())
        assertEquals(c.x.size, c.scrubReadouts.size)
        assertEquals(listOf("Year", "Added", "Drawn", "End balance"), v.table!!.header)
        assertEquals("–", v.table!!.rows.first().drawn)
    }

    @Test fun `one year of draws reads singular`() {
        val v = Plan529Display.view(saved.copy(drawYears = 1), balance, dec26, Shown)
        assertEquals("for 1 year, Aug 2031 – Jul 2032", v.summary!!.detail)
        assertTrue(v.chart!!.description.contains("a year for 1 year,"))
    }

    @Test fun `draws running and the last draw`() {
        val running = Plan529Display.view(Plan529(600, 0, YearMonth(2025, 9), 4), Money(3_000_000), dec26, Shown)
        assertEquals("\$30.0K today", running.readout)
        assertEquals("for the 2 draws left, last in Sep 2028", running.summary!!.detail)
        assertEquals(listOf("Today"), running.chart!!.keys)
        val last = Plan529Display.view(Plan529(600, 0, YearMonth(2025, 9), 4), Money(800_000), YearMonth(2028, 9), Shown)
        assertEquals("for the last draw, in Sep 2028", last.summary!!.detail)
        assertEquals("\$8,000 a year", last.summary!!.headline)
        assertTrue(last.chart!!.description.contains("pays \$8,000 in its last draw"))
    }

    @Test fun `ended, no balance, nothing to draw`() {
        val ended = Plan529Display.view(Plan529(600, 0, YearMonth(2020, 9), 4), Money(120_000), dec26, Shown)
        assertEquals(Plan529ViewKind.Ended, ended.kind)
        assertEquals("The last draw was in Sep 2023.", ended.message)
        assertNull(ended.chart)
        // Ended needs no balance.
        assertEquals(Plan529ViewKind.Ended, Plan529Display.view(Plan529(600, 0, YearMonth(2020, 9), 4), null, dec26, Shown).kind)
        val none = Plan529Display.view(saved, null, dec26, Shown)
        assertEquals(Plan529ViewKind.NoBalance, none.kind)
        assertEquals("The projection starts once the bank reports a balance.", none.message)
        assertNull(none.summary)
        val zero = Plan529Display.view(saved.copy(monthlyContributionCents = 0), Money.ZERO, dec26, Shown)
        assertEquals("Nothing to draw yet. Add money each month to see a payout.", zero.summary!!.headline)
        assertNull(zero.summary!!.detail)
    }

    @Test fun `example before setup`() {
        val v = Plan529Display.view(null, balance, dec26, Shown)
        assertTrue(v.example)
        assertEquals("Example: peaks at \$56.9K in Aug 2036", v.readout)
        assertEquals("Example with 6% growth", v.summary!!.basis)
        assertEquals("for 4 years, Aug 2036 – Jul 2040", v.summary!!.detail)
        assertTrue(v.chart!!.description.startsWith("Example projection. "))
        assertEquals(Plan529ViewKind.NoBalance, Plan529Display.view(null, null, dec26, Shown).kind)
    }

    @Test fun `hidden masks amounts only`() {
        val v = Plan529Display.view(saved, balance, dec26, Hidden)
        assertEquals("Peaks at \$•••• in Aug 2031", v.readout)
        assertEquals("Peaks at hidden in August 2031", v.readoutSpoken)
        assertEquals("\$•••• a year", v.summary!!.headline)
        assertEquals("Based on today's balance of \$••••", v.summary!!.basis)
        assertTrue(v.chart!!.axis.ticks.all { it.label.isEmpty() })
        assertEquals(Plan529Display.view(saved, balance, dec26, Shown).chart!!.values, v.chart!!.values) // shape stays
        assertEquals("2026", v.table!!.rows.first().year)
        assertEquals("Dec 2026 · \$••••", v.chart!!.scrubReadouts.first())
    }

    @Test fun `inputs and member rows`() {
        val i = Plan529Display.inputs(saved)
        assertEquals("Aug 2031", i.drawStart)
        assertEquals("Draws start, August 2031", i.drawStartSpoken)
        assertEquals("4 years", i.yearsSpoken)
        assertEquals("1 year", Plan529Display.inputs(saved.copy(drawYears = 1)).yearsSpoken)
        assertEquals("6% a year growth", i.growthSpoken)
        assertEquals("6.5%", Plan529Display.inputs(saved.copy(growthBp = 650)).growth)
        assertEquals("250", i.contribution)
        val shown = Plan529Display.memberValues(saved, Shown)
        assertEquals(listOf("Aug 2031", "4", "6% a year", "\$250"), shown.map { it.value })
        assertEquals("\$••••", Plan529Display.memberValues(saved, Hidden).last().value)
        assertEquals("No projection yet. Matt can set one up on this account.", Plan529Display.notSavedMember("Matt"))
        assertEquals("Only Matt can change this plan.", Plan529Display.memberNote("Matt"))
        assertEquals("Only the family owner can change this plan.", Plan529Display.memberNote(null))
    }

    @Test fun `compact amounts`() {
        assertEquals("\$950", Plan529Display.compact(Money(95_000)))
        assertEquals("\$1.0K", Plan529Display.compact(Money(99_950)))
        assertEquals("\$84.2K", Plan529Display.compact(Money(8_421_049)))
        assertEquals("\$1.00M", Plan529Display.compact(Money(99_995_000)))
        assertEquals("\$1.23M", Plan529Display.compact(Money(123_456_789)))
    }
}

/** §2.2 contribution field rules. */
class Plan529InputTest {
    private fun parse(t: String) = Plan529Input.parseContribution(t)
    private val format = "Enter an amount like 250 or 250.00."
    private val max = "Enter an amount up to \$100,000."

    @Test fun `empty is zero`() {
        assertEquals(0L, parse("").cents)
        assertEquals(0L, parse("   ").cents)
    }

    @Test fun `commas and up to two decimals`() {
        assertEquals(125_050L, parse("1,250.50").cents)
        assertEquals(125_050L, parse("1250.5").cents)
        assertEquals(25_000L, parse("250").cents)
    }

    @Test fun `format errors`() {
        listOf("250.005", "-1", "abc", "12a").forEach { assertEquals(format, parse(it).error, it); assertNull(parse(it).cents) }
    }

    @Test fun `the max is inclusive`() {
        assertEquals(10_000_000L, parse("100,000.00").cents)
        assertEquals(max, parse("100,000.01").error)
        assertEquals(max, parse("5000000000").error)
    }

    @Test fun `field text for a saved amount`() {
        assertEquals("", Plan529Input.contributionText(0))
        assertEquals("1,250.50", Plan529Input.contributionText(125_050))
    }
}

class Plan529SectionTest {
    private val today = YearMonth(2026, 12)
    private val saved = Plan529(600, 25_000, YearMonth(2031, 8), 4)

    @Test fun `owner, member and not-a-529`() {
        val owner = Plan529Display.section(true, saved, editable = true, ownerName = "Matt", today = today)!!
        assertTrue(owner.showView); assertFalse(owner.showSetupButton); assertEquals("250", owner.contributionText)
        val example = Plan529Display.section(true, null, editable = true, ownerName = "Matt", today = today)!!
        assertTrue(example.showSetupButton); assertNull(example.chartPlan); assertNull(example.inputs)
        val member = Plan529Display.section(true, saved, editable = false, ownerName = "Matt", today = today)!!
        assertTrue(member.showMemberValues); assertNull(member.inputs); assertEquals("Only Matt can change this plan.", member.memberNote)
        val memberNone = Plan529Display.section(true, null, editable = false, ownerName = "Matt", today = today)!!
        assertFalse(memberNone.showView); assertEquals("No projection yet. Matt can set one up on this account.", memberNone.notSavedText)
        assertNull(Plan529Display.section(false, saved, editable = true, ownerName = "Matt", today = today))
    }

    @Test fun `years limits, live edits and the editor`() {
        val one = Plan529Display.section(true, saved.copy(drawYears = 1), true, null, today)!!
        assertFalse(one.canFewerYears); assertTrue(one.canMoreYears)
        val ten = Plan529Display.section(true, saved.copy(drawYears = 10), true, null, today)!!
        assertTrue(ten.canFewerYears); assertFalse(ten.canMoreYears)
        val live = Plan529Display.section(true, saved, true, null, today, com.qualityspend.shared.display.Plan529Edits(growthDragBp = 950, contributionText = "1,250.50"))!!
        assertEquals(saved.copy(growthBp = 950, monthlyContributionCents = 125_050), live.chartPlan)
        val failed = Plan529Display.section(true, saved, true, null, today, com.qualityspend.shared.display.Plan529Edits(contributionText = "400", contributionError = "x"))!!
        assertEquals(saved, failed.chartPlan); assertEquals("400", failed.contributionText)
        val editor = Plan529Display.section(true, null, true, null, today, com.qualityspend.shared.display.Plan529Edits(drawStartOpen = true))!!.editor!!
        assertEquals(YearMonth(2036, 8), editor.hint); assertNull(editor.selected); assertEquals(YearMonth(2016, 12), editor.rangeStart); assertEquals(YearMonth(2066, 12), editor.rangeEnd)
        assertNull(Plan529Display.section(true, saved, false, null, today, com.qualityspend.shared.display.Plan529Edits(drawStartOpen = true))!!.editor)
    }
}
