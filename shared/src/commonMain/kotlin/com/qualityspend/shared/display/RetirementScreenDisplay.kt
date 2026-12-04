package com.qualityspend.shared.display

import com.qualityspend.shared.model.RetirementHousehold
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementProjection
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.datetime.YearMonth
import kotlin.math.max

/** A person's timeline lane: each phase as a share of the longest person's span, so both lanes line up. */
data class RetirementLane(val working: Double, val waiting: Double, val drawing: Double)

/** One tax-rate preset ("22%"), [selected] when it's the saved rate. */
data class RetirementTaxOption(val bp: Int, val text: String, val selected: Boolean)

/** The tax sheet: the presets, and "Other" with its rate when the saved rate isn't a preset. */
data class RetirementTaxChoices(val presets: List<RetirementTaxOption>, val otherText: String, val otherSelected: Boolean)

/** A − value + stepper's enabled buttons. */
data class RetirementStepper(val canDecrease: Boolean, val canIncrease: Boolean)

/** Derived values for the Retirement screen's timeline and editors (the words around them are per platform). */
object RetirementScreenDisplay {
    val TAX_PRESETS_BP = listOf(1500, 2000, 2200, 2500, 2800, 3200)

    /** One lane per person in [RetirementHousehold.people] order; a span under a year counts as one. */
    fun lanes(h: RetirementHousehold): List<RetirementLane> {
        val domain = max(1.0, h.people.maxOf { it.span })
        return h.people.map { RetirementLane(it.yearsWorking / domain, it.yearsWaiting / domain, it.retirementYears / domain) }
    }

    /** The returns aren't the defaults (7% / 5%): offer "Reset returns". */
    fun returnsChanged(s: RetirementSettings): Boolean {
        val d = RetirementSettings()
        return s.roiBeforeBp != d.roiBeforeBp || s.roiAfterBp != d.roiAfterBp
    }

    fun taxChoices(s: RetirementSettings): RetirementTaxChoices {
        val presets = TAX_PRESETS_BP.map { RetirementTaxOption(it, RetirementDisplay.percent(it), it == s.taxRateBp) }
        val other = presets.none { it.selected }
        return RetirementTaxChoices(presets, if (other) RetirementDisplay.percent(s.taxRateBp) else "", other)
    }

    /** Withdrawals can't start before the person stops working (or before today). */
    fun withdrawalAgeStepper(p: RetirementPerson, proj: RetirementProjection, today: YearMonth): RetirementStepper {
        val minAge = max(proj.stopAge, RetirementMath.ageAt(p.birthMonth, today))
        return RetirementStepper(
            canDecrease = p.withdrawalAge > max(minAge, RetirementMath.WITHDRAWAL_AGE_MIN),
            canIncrease = p.withdrawalAge < RetirementMath.WITHDRAWAL_AGE_MAX,
        )
    }

    fun yearsStepper(p: RetirementPerson): RetirementStepper =
        RetirementStepper(canDecrease = p.retirementYears > 1, canIncrease = p.retirementYears < RetirementMath.RETIREMENT_YEARS_MAX)

    /** The latest stop month: when withdrawals start (the person turns [RetirementPerson.withdrawalAge]), or today if that's past. */
    fun latestStopMonth(p: RetirementPerson, today: YearMonth): YearMonth =
        maxOf(RetirementMath.turns(p.birthMonth, p.withdrawalAge), today)

    /** The year the stop-month grid opens on: [year] once picked, else the stop month's year within [range]. */
    fun stopShownYear(p: RetirementPerson, year: Int?, range: ClosedRange<YearMonth>): Int =
        year ?: p.stopWorkMonth.year.coerceIn(range.start.year, range.endInclusive.year)

    /**
     * Withdrawals start the month the person turns [withdrawalAge] ("Jul 2041, at 60"); false when the stop month pushes
     * them later ("Jul 2043, at the stop date"). [r] is the person's projection.
     */
    fun withdrawalStartsAtAge(birthMonth: YearMonth, withdrawalAge: Int, r: RetirementProjection): Boolean =
        r.withdrawalMonth == RetirementMath.turns(birthMonth, withdrawalAge)

    /** "Work longer" (start withdrawals a year later) is offered below the oldest withdrawal age. */
    fun canWorkLonger(p: RetirementPerson): Boolean = p.withdrawalAge < RetirementMath.WITHDRAWAL_AGE_MAX
}
