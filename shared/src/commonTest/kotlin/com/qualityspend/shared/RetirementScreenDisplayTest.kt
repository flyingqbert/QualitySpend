package com.qualityspend.shared

import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.display.RetirementStepper
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Retirement screen's timeline lanes and editor values. */
class RetirementScreenDisplayTest {
    private val today = YearMonth(2026, 12)
    private val data = FakeQualitySpendData()
    private val matt = data.retirementMatt
    private val kelly = data.retirementKelly
    private val settings = RetirementSettings()

    @Test fun `lanes share one scale, the longest span filling it`() {
        val h = RetirementMath.household(listOf(matt, kelly), settings, today)
        val lanes = RetirementScreenDisplay.lanes(h)
        assertEquals(2, lanes.size)
        val totals = lanes.map { it.working + it.waiting + it.drawing }
        assertEquals(1.0, totals.max(), 1e-9)
        h.people.zip(lanes).forEach { (p, l) -> assertEquals(p.yearsWorking / h.people.maxOf { it.span }, l.working, 1e-9) }
    }

    @Test fun `returns reset and tax choices`() {
        assertFalse(RetirementScreenDisplay.returnsChanged(settings))
        assertTrue(RetirementScreenDisplay.returnsChanged(settings.copy(roiAfterBp = 400)))
        val preset = RetirementScreenDisplay.taxChoices(settings.copy(taxRateBp = 2200))
        assertEquals(listOf("15%", "20%", "22%", "25%", "28%", "32%"), preset.presets.map { it.text })
        assertEquals(listOf(2200), preset.presets.filter { it.selected }.map { it.bp })
        assertFalse(preset.otherSelected)
        assertEquals("", preset.otherText)
        val other = RetirementScreenDisplay.taxChoices(settings.copy(taxRateBp = 1850))
        assertTrue(other.otherSelected)
        assertEquals("18.5%", other.otherText)
        assertTrue(other.presets.none { it.selected })
    }

    @Test fun `steppers stop at the limits`() {
        val proj = RetirementMath.project(kelly, settings, today)
        val atStop = kelly.copy(withdrawalAge = proj.stopAge)
        assertEquals(RetirementStepper(canDecrease = false, canIncrease = true),
            RetirementScreenDisplay.withdrawalAgeStepper(atStop, RetirementMath.project(atStop, settings, today), today))
        val oldest = kelly.copy(withdrawalAge = RetirementMath.WITHDRAWAL_AGE_MAX)
        assertFalse(RetirementScreenDisplay.withdrawalAgeStepper(oldest, RetirementMath.project(oldest, settings, today), today).canIncrease)
        assertFalse(RetirementScreenDisplay.canWorkLonger(oldest))
        assertTrue(RetirementScreenDisplay.canWorkLonger(kelly))
        assertEquals(RetirementStepper(canDecrease = false, canIncrease = true), RetirementScreenDisplay.yearsStepper(kelly.copy(retirementYears = 1)))
        assertEquals(RetirementStepper(canDecrease = true, canIncrease = false),
            RetirementScreenDisplay.yearsStepper(kelly.copy(retirementYears = RetirementMath.RETIREMENT_YEARS_MAX)))
    }

    @Test fun `stop sheet opens on the stop year and caps at when withdrawals start`() {
        val range = RetirementInput.stopRange(kelly, today)
        assertEquals(kelly.stopWorkMonth.year.coerceIn(range.start.year, range.endInclusive.year), RetirementScreenDisplay.stopShownYear(kelly, null, range))
        assertEquals(2040, RetirementScreenDisplay.stopShownYear(kelly, 2040, range))
        assertEquals(RetirementMath.turns(kelly.birthMonth, kelly.withdrawalAge), RetirementScreenDisplay.latestStopMonth(kelly, today))
        val past = kelly.copy(withdrawalAge = RetirementMath.ageAt(kelly.birthMonth, today) - 1)
        assertEquals(today, RetirementScreenDisplay.latestStopMonth(past, today))
    }
}
