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
    const val MONTHLY_PROBLEM = "Enter an amount up to $10,000,000 a month."
    const val BIRTH_PROBLEM = "Pick the birth month."

    /** How long the money lasts: the quick picks (the years editor and the wizard), plus a stepper for any number. */
    val YEARS_PRESETS = listOf(25, 30, 35, 40)

    /** The Add person wizard's birth grid opens on the year someone this old was born (fewer taps than starting at 18). */
    const val BIRTH_START_AGE = 40

    /** "Enter a name." / "Names can be up to 40 characters."; null when [name] is fine. */
    fun nameProblem(name: String): String? = when {
        name.isBlank() -> "Enter a name."
        name.trim().length > RetirementMath.NAME_MAX -> "Names can be up to ${RetirementMath.NAME_MAX} characters."
        else -> null
    }

    /** "Enter a percent from 0 to 100%." */
    fun percentProblem(maxBp: Int) = "Enter a percent from 0 to ${RetirementDisplay.percent(maxBp)}."

    /** A typed amount (salary, balance): "$1,050,000.25" → cents, within 0..$1B; null when it isn't one (or is blank). */
    fun parseAmount(text: String): Money? =
        text.takeIf { it.isNotBlank() }?.let(Money::parse)?.takeIf { it.cents in 0..RetirementMath.MAX_CENTS }

    /** [parseAmount] in cents, for Swift (a nullable Money has no type there). */
    fun parseAmountCents(text: String): Long? = parseAmount(text)?.cents

    /** A typed monthly contribution ("500", "$412.50") within 0..$10M; blank is $0 (like the optional percent fields). */
    fun parseMonthly(text: String): Money? =
        if (text.isBlank()) Money.ZERO else Money.parse(text)?.takeIf { it.cents in 0..RetirementMath.MAX_MONTHLY_CENTS }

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
        val all = birthRange(today)
        return all.start..minOf(all.endInclusive, p.stopWorkMonth)
    }

    /** Birth months the Add person wizard offers (no stop month yet): 18 to 100 years old today, never before 1900. */
    fun birthRange(today: YearMonth): ClosedRange<YearMonth> =
        maxOf(YearMonth(today.year - MAX_AGE_YEARS, today.month), RetirementMath.MIN_BIRTH_MONTH)..YearMonth(today.year - MIN_AGE_YEARS, today.month)

    /** The year the wizard's birth grid opens on before a month is picked. */
    fun birthStartYear(today: YearMonth): Int = today.year - BIRTH_START_AGE

    /**
     * The wizard's stop month before one is picked: when withdrawals start (the month the person turns the withdrawal
     * age), or this month when that's past.
     */
    fun defaultStopMonth(birth: YearMonth, withdrawalAge: Int, today: YearMonth): YearMonth =
        maxOf(RetirementMath.turns(birth, withdrawalAge), today)

    /**
     * Stop months the wizard offers: from this month to the latest the server accepts. Unlike [stopRange], months after
     * withdrawals would start are allowed: picking one shows the one-tap fix ([withdrawalFixAge]) and blocks Next.
     */
    fun wizardStopRange(birth: YearMonth, today: YearMonth): ClosedRange<YearMonth> =
        today..maxOf(RetirementMath.turns(birth, RetirementMath.WITHDRAWAL_AGE_MAX), today)

    /** The wizard's withdrawal-age stepper: from today's age (at least 1) to 120. */
    fun wizardAgeRange(birth: YearMonth, today: YearMonth): IntRange =
        maxOf(RetirementMath.ageAt(birth, today), RetirementMath.WITHDRAWAL_AGE_MIN)..RetirementMath.WITHDRAWAL_AGE_MAX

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

/**
 * Pay and contributions as typed, with an error sentence per field once [validate] ran. "Puts in" is either a percent
 * of pay ([contributionText]) or a monthly amount ([contributionAmountText]), per [contributionKind]; the other one
 * keeps what it had, so switching back and forth loses nothing. [contributionError] is the shown one's. "Employer
 * adds" works the same way ([matchText] / [matchAmountText] per [matchKind]); with an amount, "Match stops at" is
 * hidden and neither checked nor saved.
 */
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
    val contributionKind: ContributionKind = ContributionKind.Percent,
    val contributionAmountText: String = "",
    val matchKind: ContributionKind = ContributionKind.Percent,
    val matchAmountText: String = "",
) {
    /** "Match stops at" only applies to a percent match. */
    val showsMatchCap: Boolean get() = matchKind == ContributionKind.Percent

    // Each edit clears its field's error. "Puts in" and "Employer adds" type into whichever kind is shown.
    fun withSalary(text: String) = copy(salaryText = text, salaryError = null)
    fun withContributionKind(kind: ContributionKind) = copy(contributionKind = kind, contributionError = null)
    fun withContribution(text: String) = when (contributionKind) {
        ContributionKind.Percent -> copy(contributionText = text, contributionError = null)
        ContributionKind.Amount -> copy(contributionAmountText = text, contributionError = null)
    }
    fun withMatchKind(kind: ContributionKind) = copy(matchKind = kind, matchError = null, matchUpToError = null)
    fun withMatch(text: String) = when (matchKind) {
        ContributionKind.Percent -> copy(matchText = text, matchError = null)
        ContributionKind.Amount -> copy(matchAmountText = text, matchError = null)
    }
    fun withMatchUpTo(text: String) = copy(matchUpToText = text, matchUpToError = null)
    fun withPension(text: String) = copy(pensionText = text, pensionError = null)

    /** The typed values, or null while one of them isn't valid. */
    fun values(): RetirementPay? = RetirementPay(
        RetirementInput.parseAmount(salaryText) ?: return null,
        contributionKind,
        RetirementInput.parsePercent(contributionText, RetirementMath.PERCENT_MAX_BP)
            ?: if (contributionKind == ContributionKind.Percent) return null else 0,
        RetirementInput.parseMonthly(contributionAmountText)
            ?: if (contributionKind == ContributionKind.Amount) return null else Money.ZERO,
        RetirementInput.parsePercent(matchText, RetirementMath.MATCH_MAX_BP)
            ?: if (matchKind == ContributionKind.Percent) return null else 0,
        RetirementInput.parsePercent(matchUpToText, RetirementMath.PERCENT_MAX_BP)
            ?: if (matchKind == ContributionKind.Percent) return null else 0,
        RetirementInput.parsePercent(pensionText, RetirementMath.PERCENT_MAX_BP) ?: return null,
        matchKind,
        RetirementInput.parseMonthly(matchAmountText) ?: if (matchKind == ContributionKind.Amount) return null else Money.ZERO,
    )

    /** This form with an error on every wrong field, and the values when there are none. */
    fun validate(): Pair<RetirementPayForm, RetirementPay?> {
        fun pct(text: String, max: Int) = if (RetirementInput.parsePercent(text, max) == null) RetirementInput.percentProblem(max) else null
        val checked = copy(
            salaryError = if (RetirementInput.parseAmount(salaryText) == null) RetirementInput.AMOUNT_PROBLEM else null,
            contributionError = when (contributionKind) {
                ContributionKind.Percent -> pct(contributionText, RetirementMath.PERCENT_MAX_BP)
                ContributionKind.Amount -> if (RetirementInput.parseMonthly(contributionAmountText) == null) RetirementInput.MONTHLY_PROBLEM else null
            },
            matchError = when (matchKind) {
                ContributionKind.Percent -> pct(matchText, RetirementMath.MATCH_MAX_BP)
                ContributionKind.Amount -> if (RetirementInput.parseMonthly(matchAmountText) == null) RetirementInput.MONTHLY_PROBLEM else null
            },
            matchUpToError = if (showsMatchCap) pct(matchUpToText, RetirementMath.PERCENT_MAX_BP) else null,
            pensionError = pct(pensionText, RetirementMath.PERCENT_MAX_BP),
        )
        return checked to values()
    }

    companion object {
        fun from(d: RetirementPersonDraft) = RetirementPayForm(
            salaryText = RetirementInput.amountText(d.salary),
            contributionText = RetirementInput.percentText(d.contributionBp),
            contributionKind = d.contributionKind,
            contributionAmountText = RetirementInput.amountText(d.contributionMonthly),
            matchKind = d.matchKind,
            matchAmountText = RetirementInput.amountText(d.matchMonthly),
            matchText = RetirementInput.percentText(d.matchBp),
            matchUpToText = RetirementInput.percentText(d.matchUpToBp),
            pensionText = RetirementInput.percentText(d.pensionBp),
        )
    }
}

/**
 * Valid pay answers. Only the [contributionKind] value is used; the other one is what was typed in its field (0 when
 * that isn't valid), and [applyTo] leaves the draft's own there. Likewise for [matchKind] (an amount leaves the
 * draft's match percent and its cap).
 */
data class RetirementPay(
    val salary: Money,
    val contributionKind: ContributionKind,
    val contributionBp: Int,
    val contributionMonthly: Money,
    val matchBp: Int,
    val matchUpToBp: Int,
    val pensionBp: Int,
    val matchKind: ContributionKind = ContributionKind.Percent,
    val matchMonthly: Money = Money.ZERO,
) {
    fun applyTo(d: RetirementPersonDraft) = d.copy(
        salary = salary,
        contributionKind = contributionKind,
        contributionBp = if (contributionKind == ContributionKind.Percent) contributionBp else d.contributionBp,
        contributionMonthly = if (contributionKind == ContributionKind.Amount) contributionMonthly else d.contributionMonthly,
        matchKind = matchKind,
        matchBp = if (matchKind == ContributionKind.Percent) matchBp else d.matchBp,
        matchUpToBp = if (matchKind == ContributionKind.Percent) matchUpToBp else d.matchUpToBp,
        matchMonthly = if (matchKind == ContributionKind.Amount) matchMonthly else d.matchMonthly,
        pensionBp = pensionBp,
    )
    val contribution: RetirementContribution
        get() = RetirementMath.yearlyContribution(
            RetirementPersonDraft(
                name = "", birthMonth = RetirementMath.MIN_BIRTH_MONTH, salary = salary, contributionBp = contributionBp, matchBp = matchBp,
                matchUpToBp = matchUpToBp, pensionBp = pensionBp, balance = Money.ZERO, stopWorkMonth = RetirementMath.MIN_BIRTH_MONTH,
                contributionKind = contributionKind, contributionMonthly = contributionMonthly, matchKind = matchKind, matchMonthly = matchMonthly,
            ),
        )
}
