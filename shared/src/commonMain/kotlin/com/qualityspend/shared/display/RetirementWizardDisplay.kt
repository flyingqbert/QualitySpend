package com.qualityspend.shared.display

import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.asPerson
import kotlinx.datetime.YearMonth

/*
 * Add person (wireframe v5, Design A): five steps and a review, as the apps draw them. The answers and step logic are in
 * [RetirementWizard]. Copy rule: the name appears only in a step's title.
 */

/** One step of the Add person wizard, ready to draw: its question, its control ([content]) and the bottom button. */
data class RetirementWizardView(
    val step: RetirementWizardStep,
    /** "Step 2 of 5" / "Review". */
    val stepLabel: String,
    val title: String,
    /** The first step's top-bar button leaves the wizard (Close) instead of going back a step. */
    val closes: Boolean,
    /** "Next" / "Save". */
    val primary: String,
    /** Off only while withdrawals would start before the stop month (the one-tap fix is shown). */
    val primaryEnabled: Boolean,
    val content: RetirementWizardContent,
)

sealed interface RetirementWizardContent {
    data class Who(
        val name: String,
        val nameError: String?,
        val birth: YearMonth?,
        val earliest: YearMonth,
        val latest: YearMonth,
        /** The year the grid opens on before a month is picked. */
        val startYear: Int,
        /** "45 today. The day isn't needed." */
        val help: String,
        val birthError: String?,
    ) : RetirementWizardContent

    data class Pay(val form: RetirementPayForm, val summary: String?) : RetirementWizardContent

    data class Balance(val text: String, val error: String?) : RetirementWizardContent

    data class Dates(
        val stop: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        val age: Int,
        /** "Jul 2041, at 60". */
        val startText: String,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
        /** "Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60, 4 yrs later"; null while [fix] shows. */
        val summary: String?,
        /** Withdrawals would start before the stop month: the reason and "Start at 62". Next is off. */
        val fix: RetirementWithdrawalFix?,
    ) : RetirementWizardContent

    data class Years(
        val years: Int,
        val presets: List<Int>,
        /** "until Jul 2081, at 100". */
        val untilText: String,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : RetirementWizardContent

    data class Review(
        val rows: List<RetirementReviewRow>,
        /** "At 7% / 5%: $1,258,855 in Jul 2041, $4,402/mo after tax if spent down." */
        val projection: String,
        /** The bold parts of [projection]. */
        val emphasis: List<String>,
    ) : RetirementWizardContent
}

/** A review row; tapping it jumps back to [step]. */
data class RetirementReviewRow(val step: RetirementWizardStep, val title: String, val value: String)

fun retirementWizardView(a: RetirementWizardAnswers, settings: RetirementSettings, today: YearMonth): RetirementWizardView {
    val draft = RetirementWizard.draft(a, today)
    val name = a.name.trim()
    val content: RetirementWizardContent = when (a.step) {
        RetirementWizardStep.Who -> {
            val range = RetirementInput.birthRange(today)
            RetirementWizardContent.Who(
                name = a.name,
                nameError = a.nameError,
                birth = a.birth,
                earliest = range.start,
                latest = range.endInclusive,
                startYear = a.birth?.year ?: RetirementInput.birthStartYear(today),
                help = draft?.let { "${RetirementDisplay.ageTodayText(it.asPerson(), today)}. The day isn't needed." }
                    ?: "The day isn't needed.",
                birthError = a.birthError,
            )
        }
        RetirementWizardStep.Pay -> RetirementWizardContent.Pay(a.pay, RetirementDisplay.paySummary(a.pay))
        RetirementWizardStep.Balance -> RetirementWizardContent.Balance(a.balanceText, a.balanceError)
        RetirementWizardStep.Dates -> datesUi(draft ?: return missingBirth(a, settings, today), settings, today)
        RetirementWizardStep.Years -> {
            val d = draft ?: return missingBirth(a, settings, today)
            val r = RetirementMath.project(d.asPerson(), settings, today)
            RetirementWizardContent.Years(
                years = d.retirementYears,
                presets = RetirementInput.YEARS_PRESETS,
                untilText = "until ${Formatters.monthShort(r.endMonth)}, at ${r.endAge}",
                canDecrease = d.retirementYears > 1,
                canIncrease = d.retirementYears < RetirementMath.RETIREMENT_YEARS_MAX,
            )
        }
        RetirementWizardStep.Review -> {
            val d = draft ?: return missingBirth(a, settings, today)
            val review = RetirementDisplay.review(d, settings, today)
            RetirementWizardContent.Review(
                rows = listOf(
                    RetirementReviewRow(RetirementWizardStep.Who, "Name and birth date", review.nameAndBirth),
                    RetirementReviewRow(RetirementWizardStep.Pay, "Pay and contributions", review.pay),
                    RetirementReviewRow(RetirementWizardStep.Balance, "Balance today", review.balance),
                    RetirementReviewRow(RetirementWizardStep.Dates, "Stops working", review.stop),
                    RetirementReviewRow(RetirementWizardStep.Years, "Money lasts", review.years),
                ),
                projection = review.projection,
                emphasis = review.projectionEmphasis,
            )
        }
    }
    val review = a.step == RetirementWizardStep.Review
    return RetirementWizardView(
        step = a.step,
        stepLabel = if (review) "Review" else "Step ${a.step.number} of ${RetirementWizardStep.COUNT}",
        title = when (a.step) {
            RetirementWizardStep.Who -> "Who are you adding?"
            RetirementWizardStep.Pay -> "Pay and contributions"
            RetirementWizardStep.Balance -> "Retirement balance today"
            RetirementWizardStep.Dates -> "When does ${name} stop working?"
            RetirementWizardStep.Years -> "How long should the money last?"
            RetirementWizardStep.Review -> "Check the answers"
        },
        closes = a.step == RetirementWizardStep.Who,
        primary = if (review) "Save" else "Next",
        primaryEnabled = (content as? RetirementWizardContent.Dates)?.fix == null,
        content = content,
    )
}

/** Defensive: a later step without a birth month (can't happen through Next) shows step 1. */
private fun missingBirth(a: RetirementWizardAnswers, settings: RetirementSettings, today: YearMonth) =
    retirementWizardView(a.copy(step = RetirementWizardStep.Who), settings, today)

private fun datesUi(d: RetirementPersonDraft, settings: RetirementSettings, today: YearMonth): RetirementWizardContent.Dates {
    val p = d.asPerson()
    val range = RetirementInput.wizardStopRange(d.birthMonth, today)
    val ages = RetirementInput.wizardAgeRange(d.birthMonth, today)
    val r = RetirementMath.project(p, settings, today)
    val fix = RetirementDisplay.withdrawalFix(p, today)
    return RetirementWizardContent.Dates(
        stop = d.stopWorkMonth,
        earliest = range.start,
        latest = range.endInclusive,
        age = d.withdrawalAge,
        startText = if (RetirementScreenDisplay.withdrawalStartsAtAge(d.birthMonth, d.withdrawalAge, r)) {
            "${Formatters.monthShort(r.withdrawalMonth)}, at ${d.withdrawalAge}"
        } else {
            "${Formatters.monthShort(r.withdrawalMonth)}, at the stop date"
        },
        canDecrease = d.withdrawalAge > ages.first,
        canIncrease = d.withdrawalAge < ages.last,
        summary = if (fix == null) RetirementDisplay.wizardStopSummary(r) else null,
        fix = fix,
    )
}
