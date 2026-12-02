package com.qualityspend.shared.model

import com.qualityspend.shared.display.RetirementDisplay
import kotlinx.datetime.YearMonth

/**
 * What a person types and picks for a retirement answer (person settings' editors and the Add person wizard), with the
 * same limits as [RetirementMath.problem], so a value the editors accept is one the server accepts.
 */
object RetirementInput {
    /** The birth month editor offers people 18 to 100 years old today. */
    const val MIN_AGE_YEARS = 18
    const val MAX_AGE_YEARS = 100

    const val AMOUNT_PROBLEM = "Enter an amount."

    /** "Enter a percent from 0 to 100%." */
    fun percentProblem(maxBp: Int) = "Enter a percent from 0 to ${RetirementDisplay.percent(maxBp)}."

    /** A typed amount (salary, balance): "$1,050,000.25" → cents, within 0..$1B; null when it isn't one (or is blank). */
    fun parseAmount(text: String): Money? =
        text.takeIf { it.isNotBlank() }?.let(Money::parse)?.takeIf { it.cents in 0..RetirementMath.MAX_CENTS }

    /**
     * A typed percent in basis points ("4" → 400, "2.5" → 250, "7%" → 700) within 0..[maxBp]; null when it isn't one.
     * Blank is 0 when [blankIsZero] (the optional contribution fields).
     */
    fun parsePercent(text: String, maxBp: Int, blankIsZero: Boolean = true): Int? {
        if (text.isBlank()) return if (blankIsZero) 0 else null
        val v = Money.parse(text.replace("%", ""))?.cents ?: return null
        return v.toInt().takeIf { v in 0..maxBp.toLong() }
    }

    /** "102,948" / "416,672.81": an amount to edit (the field shows the "$"). */
    fun amountText(m: Money): String = m.formatShort().removePrefix("$")

    /** "4", "2.5", "75": basis points to edit as a percent (the field shows the "%"). */
    fun percentText(bp: Int): String = RetirementDisplay.percent(bp).removeSuffix("%")

    /** Birth months the editor offers: 18 to 100 years old today (never before 1900), and not after the stop month. */
    fun birthRange(p: RetirementPerson, today: YearMonth): ClosedRange<YearMonth> {
        val earliest = maxOf(YearMonth(today.year - MAX_AGE_YEARS, today.month), RetirementMath.MIN_BIRTH_MONTH)
        val latest = minOf(YearMonth(today.year - MIN_AGE_YEARS, today.month), p.stopWorkMonth)
        return earliest..latest
    }

    /** Stop months the editor offers: from this month to when withdrawals start (this month at least). */
    fun stopRange(p: RetirementPerson, today: YearMonth): ClosedRange<YearMonth> =
        today..maxOf(RetirementMath.turns(p.birthMonth, p.withdrawalAge), today)

    /**
     * The one-tap fix when withdrawals would start before a future stop month: the youngest age that doesn't
     * ([RetirementMath.earliestWithdrawalAge]); null when nothing needs fixing.
     */
    fun withdrawalFixAge(p: RetirementPerson, today: YearMonth): Int? {
        if (RetirementMath.turns(p.birthMonth, p.withdrawalAge) >= p.stopWorkMonth || p.stopWorkMonth <= today) return null
        return RetirementMath.earliestWithdrawalAge(p.birthMonth, p.stopWorkMonth)
    }
}

/** Pay and contributions as typed, with an error sentence per field once [validate] ran. */
data class RetirementPayForm(
    val salaryText: String = "",
    val contributionText: String = "",
    val matchText: String = "",
    val matchUpToText: String = "",
    val pensionText: String = "",
    val salaryError: String? = null,
    val contributionError: String? = null,
    val matchError: String? = null,
    val matchUpToError: String? = null,
    val pensionError: String? = null,
) {
    /** The typed values, or null while one of them isn't valid. */
    fun values(): RetirementPay? = RetirementPay(
        RetirementInput.parseAmount(salaryText) ?: return null,
        RetirementInput.parsePercent(contributionText, RetirementMath.PERCENT_MAX_BP) ?: return null,
        RetirementInput.parsePercent(matchText, RetirementMath.MATCH_MAX_BP) ?: return null,
        RetirementInput.parsePercent(matchUpToText, RetirementMath.PERCENT_MAX_BP) ?: return null,
        RetirementInput.parsePercent(pensionText, RetirementMath.PERCENT_MAX_BP) ?: return null,
    )

    /** This form with an error on every wrong field, and the values when there are none. */
    fun validate(): Pair<RetirementPayForm, RetirementPay?> {
        fun pct(text: String, max: Int) = if (RetirementInput.parsePercent(text, max) == null) RetirementInput.percentProblem(max) else null
        val checked = copy(
            salaryError = if (RetirementInput.parseAmount(salaryText) == null) RetirementInput.AMOUNT_PROBLEM else null,
            contributionError = pct(contributionText, RetirementMath.PERCENT_MAX_BP),
            matchError = pct(matchText, RetirementMath.MATCH_MAX_BP),
            matchUpToError = pct(matchUpToText, RetirementMath.PERCENT_MAX_BP),
            pensionError = pct(pensionText, RetirementMath.PERCENT_MAX_BP),
        )
        return checked to values()
    }

    companion object {
        fun from(d: RetirementPersonDraft) = RetirementPayForm(
            salaryText = RetirementInput.amountText(d.salary),
            contributionText = RetirementInput.percentText(d.contributionBp),
            matchText = RetirementInput.percentText(d.matchBp),
            matchUpToText = RetirementInput.percentText(d.matchUpToBp),
            pensionText = RetirementInput.percentText(d.pensionBp),
        )
    }
}

data class RetirementPay(val salary: Money, val contributionBp: Int, val matchBp: Int, val matchUpToBp: Int, val pensionBp: Int) {
    fun applyTo(d: RetirementPersonDraft) =
        d.copy(salary = salary, contributionBp = contributionBp, matchBp = matchBp, matchUpToBp = matchUpToBp, pensionBp = pensionBp)
    val contribution: RetirementContribution get() = RetirementMath.yearlyContribution(salary, contributionBp, matchBp, matchUpToBp, pensionBp)
}
