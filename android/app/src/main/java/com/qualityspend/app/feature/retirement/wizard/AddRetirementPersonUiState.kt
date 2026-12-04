package com.qualityspend.app.feature.retirement.wizard

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.display.RetirementWithdrawalFix
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.asPerson
import kotlinx.datetime.YearMonth

/*
 * Add person (wireframe v5, Design A): five steps and a review. Each step reuses the person-settings editor control
 * from RetirementFields.kt. Copy rule: the name appears only in a step's title.
 */

// ---------------------------------------------------------------------------------------------
// UI state: immutable and already formatted
// ---------------------------------------------------------------------------------------------

@Immutable
data class AddRetirementPersonUiState(
    val step: RetirementWizardStep = RetirementWizardStep.Who,
    /** "Step 2 of 5" / "Review". */
    val stepLabel: UiText = UiText.res(R.string.retirement_wizard_step, 1, RetirementWizardStep.COUNT),
    val title: UiText = UiText.res(R.string.retirement_wizard_q_who),
    /** The first step's top-bar button leaves the wizard (Close) instead of going back a step. */
    val closes: Boolean = true,
    /** "Next" / "Save". */
    val primary: UiText = UiText.res(R.string.retirement_wizard_next),
    /** Off only while withdrawals would start before the stop month (the one-tap fix is shown). */
    val primaryEnabled: Boolean = true,
    val saving: Boolean = false,
    val content: WizardStepUi,
    /** Saved: the Route returns to Retirement. */
    val done: Boolean = false,
    val message: UiMessage? = null,
)

@Immutable
sealed interface WizardStepUi {
    data class Who(
        val name: String,
        val nameError: UiText?,
        val birth: YearMonth?,
        val earliest: YearMonth,
        val latest: YearMonth,
        /** The year the grid opens on before a month is picked. */
        val startYear: Int,
        /** "45 today. The day isn't needed." */
        val help: UiText,
        val birthError: UiText?,
    ) : WizardStepUi

    data class Pay(val form: RetirementPayForm, val summary: String?) : WizardStepUi

    data class Balance(val text: String, val error: UiText?) : WizardStepUi

    data class Dates(
        val stop: YearMonth,
        val earliest: YearMonth,
        val latest: YearMonth,
        val age: Int,
        /** "Jul 2041, at 60". */
        val startText: UiText,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
        /** "Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60, 4 yrs later"; null while [fix] shows. */
        val summary: String?,
        /** Withdrawals would start before the stop month: the reason and "Start at 62". Next is off. */
        val fix: RetirementWithdrawalFix?,
    ) : WizardStepUi

    data class Years(
        val years: Int,
        val presets: List<Int>,
        /** "until Jul 2081, at 100". */
        val untilText: UiText,
        val canDecrease: Boolean,
        val canIncrease: Boolean,
    ) : WizardStepUi

    data class Review(
        val rows: List<ReviewRow>,
        /** "At 7% / 5%: $1,258,855 in Jul 2041, $4,402/mo after tax if spent down." */
        val projection: String,
        /** The bold parts of [projection]. */
        val emphasis: List<String>,
    ) : WizardStepUi
}

/** A review row; tapping it jumps back to [step]. */
@Immutable data class ReviewRow(val step: RetirementWizardStep, val title: UiText, val value: String)

// ---------------------------------------------------------------------------------------------
// Screen-local state. The answers and step logic are shared ([RetirementWizard]); this adds the save in flight.
// ---------------------------------------------------------------------------------------------

data class AddPersonLocal(
    val answers: RetirementWizardAnswers = RetirementWizardAnswers(),
    val saving: Boolean = false,
    val done: Boolean = false,
    val message: UiMessage? = null,
)

// ---------------------------------------------------------------------------------------------
// Pure mapper: local answers → UI state. Used by the VM, previews and snapshot tests
// ---------------------------------------------------------------------------------------------

fun addRetirementPersonUiState(local: AddPersonLocal, settings: RetirementSettings, today: YearMonth): AddRetirementPersonUiState {
    val a = local.answers
    val draft = RetirementWizard.draft(a, today)
    val name = a.name.trim()
    val content: WizardStepUi = when (a.step) {
        RetirementWizardStep.Who -> {
            val range = RetirementInput.birthRange(today)
            WizardStepUi.Who(
                name = a.name,
                nameError = a.nameError?.let(UiText::Plain),
                birth = a.birth,
                earliest = range.start,
                latest = range.endInclusive,
                startYear = a.birth?.year ?: RetirementInput.birthStartYear(today),
                help = draft?.let { UiText.res(R.string.retirement_wizard_age_today, RetirementDisplay.ageTodayText(it.asPerson(), today)) }
                    ?: UiText.res(R.string.retirement_wizard_day_not_needed),
                birthError = a.birthError?.let(UiText::Plain),
            )
        }
        RetirementWizardStep.Pay -> WizardStepUi.Pay(a.pay, RetirementDisplay.paySummary(a.pay))
        RetirementWizardStep.Balance -> WizardStepUi.Balance(a.balanceText, a.balanceError?.let(UiText::Plain))
        RetirementWizardStep.Dates -> datesUi(draft ?: return missingBirth(local, settings, today), settings, today)
        RetirementWizardStep.Years -> {
            val d = draft ?: return missingBirth(local, settings, today)
            val r = RetirementMath.project(d.asPerson(), settings, today)
            WizardStepUi.Years(
                years = d.retirementYears,
                presets = RetirementInput.YEARS_PRESETS,
                untilText = UiText.res(R.string.retirement_years_until, Formatters.monthShort(r.endMonth), r.endAge),
                canDecrease = d.retirementYears > 1,
                canIncrease = d.retirementYears < RetirementMath.RETIREMENT_YEARS_MAX,
            )
        }
        RetirementWizardStep.Review -> {
            val d = draft ?: return missingBirth(local, settings, today)
            val review = RetirementDisplay.review(d, settings, today)
            WizardStepUi.Review(
                rows = listOf(
                    ReviewRow(RetirementWizardStep.Who, UiText.res(R.string.retirement_wizard_name_birth), review.nameAndBirth),
                    ReviewRow(RetirementWizardStep.Pay, UiText.res(R.string.retirement_pay), review.pay),
                    ReviewRow(RetirementWizardStep.Balance, UiText.res(R.string.retirement_balance_today), review.balance),
                    ReviewRow(RetirementWizardStep.Dates, UiText.res(R.string.retirement_stops_working), review.stop),
                    ReviewRow(RetirementWizardStep.Years, UiText.res(R.string.retirement_wizard_money_lasts), review.years),
                ),
                projection = review.projection,
                emphasis = review.projectionEmphasis,
            )
        }
    }
    val review = a.step == RetirementWizardStep.Review
    return AddRetirementPersonUiState(
        step = a.step,
        stepLabel = if (review) UiText.res(R.string.retirement_wizard_review) else UiText.res(R.string.retirement_wizard_step, a.step.number, RetirementWizardStep.COUNT),
        title = when (a.step) {
            RetirementWizardStep.Who -> UiText.res(R.string.retirement_wizard_q_who)
            RetirementWizardStep.Pay -> UiText.res(R.string.retirement_pay)
            RetirementWizardStep.Balance -> UiText.res(R.string.retirement_wizard_q_balance)
            RetirementWizardStep.Dates -> UiText.res(R.string.retirement_wizard_q_stop, name)
            RetirementWizardStep.Years -> UiText.res(R.string.retirement_wizard_q_years)
            RetirementWizardStep.Review -> UiText.res(R.string.retirement_wizard_q_review)
        },
        closes = a.step == RetirementWizardStep.Who,
        primary = UiText.res(if (review) R.string.common_save else R.string.retirement_wizard_next),
        primaryEnabled = (content as? WizardStepUi.Dates)?.fix == null,
        saving = local.saving,
        content = content,
        done = local.done,
        message = local.message,
    )
}

/** Defensive: a later step without a birth month (can't happen through Next) shows step 1. */
private fun missingBirth(local: AddPersonLocal, settings: RetirementSettings, today: YearMonth) =
    addRetirementPersonUiState(local.copy(answers = local.answers.copy(step = RetirementWizardStep.Who)), settings, today)

private fun datesUi(d: RetirementPersonDraft, settings: RetirementSettings, today: YearMonth): WizardStepUi.Dates {
    val p = d.asPerson()
    val range = RetirementInput.wizardStopRange(d.birthMonth, today)
    val ages = RetirementInput.wizardAgeRange(d.birthMonth, today)
    val r = RetirementMath.project(p, settings, today)
    val fix = RetirementDisplay.withdrawalFix(p, today)
    return WizardStepUi.Dates(
        stop = d.stopWorkMonth,
        earliest = range.start,
        latest = range.endInclusive,
        age = d.withdrawalAge,
        startText = if (RetirementScreenDisplay.withdrawalStartsAtAge(d.birthMonth, d.withdrawalAge, r)) {
            UiText.res(R.string.retirement_start_label, Formatters.monthShort(r.withdrawalMonth), d.withdrawalAge)
        } else {
            UiText.res(R.string.retirement_start_label_stop, Formatters.monthShort(r.withdrawalMonth))
        },
        canDecrease = d.withdrawalAge > ages.first,
        canIncrease = d.withdrawalAge < ages.last,
        summary = if (fix == null) RetirementDisplay.wizardStopSummary(r) else null,
        fix = fix,
    )
}
