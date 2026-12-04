package com.qualityspend.app.feature.goals

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.GoalAmountProblem
import com.qualityspend.shared.display.GoalInput
import com.qualityspend.shared.display.GoalFormField
import com.qualityspend.shared.display.GoalFormInput
import com.qualityspend.shared.display.GoalFormProblem
import com.qualityspend.shared.display.check
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.SavingsGoal

/**
 * The New / Edit goal form. Auto save on: an amount, when (day 1–28 or "last day of the month", or every N paychecks
 * from a payer) and an optional auto increase (a percent or a dollar amount, every N months). Off: none of those;
 * money is added by hand (a bonus).
 */
@Immutable
data class GoalForm(
    val name: String = "",
    val goalText: String = "",
    val accountId: String? = null,
    val autoSave: Boolean = true,
    val amountText: String = "",
    val schedule: GoalSchedule = GoalSchedule.DayOfMonth,
    val dayText: String = "1",
    val lastDay: Boolean = false,
    /** The picked payer (paycheck schedule). */
    val paycheck: PaycheckSchedule? = null,
    /** "Every [N] paychecks". */
    val everyText: String = "1",
    val increaseOn: Boolean = false,
    val increaseKind: IncreaseKind = IncreaseKind.Percent,
    /** "5" (%) or "25" ($). */
    val increaseText: String = "",
    val increaseMonthsText: String = DEFAULT_INCREASE_MONTHS,
    val nameError: UiText? = null,
    val goalError: UiText? = null,
    val accountError: UiText? = null,
    val amountError: UiText? = null,
    val dayError: UiText? = null,
    val paycheckError: UiText? = null,
    val everyError: UiText? = null,
    val increaseError: UiText? = null,
    val increaseMonthsError: UiText? = null,
    val saving: Boolean = false,
) {
    /** Unticking "Last day" with no day typed falls back to the 28th (the last day every month has). */
    fun withLastDay(on: Boolean) = copy(lastDay = on, dayText = if (!on && dayText.isBlank()) "28" else dayText, dayError = null)

    /** Another account: a payer picked for the old one doesn't carry over. */
    fun withAccount(id: String) = copy(accountId = id, accountError = null, paycheck = paycheck.takeIf { id == accountId })

    companion object {
        /** A raise a year, by default. */
        const val DEFAULT_INCREASE_MONTHS = GoalFormInput.DEFAULT_INCREASE_MONTHS

        fun from(g: SavingsGoal): GoalForm = GoalFormInput.from(g).let { f ->
            GoalForm(
                f.name, f.goalText, f.accountId, f.autoSave, f.amountText, f.schedule, f.dayText, f.lastDay, f.paycheck, f.everyText,
                f.increaseOn, f.increaseKind, f.increaseText, f.increaseMonthsText,
            )
        }
    }
}

internal fun moneyError(text: String, empty: Int): UiText? = when (GoalInput.amountProblem(text)) {
    GoalAmountProblem.Missing -> UiText.res(empty)
    GoalAmountProblem.TooLarge -> UiText.res(R.string.goal_error_too_large)
    null -> null
}

/** What the shared check reads (the typed form, without its error texts). */
fun GoalForm.input() = GoalFormInput(
    name, goalText, accountId, autoSave, amountText, schedule, dayText, lastDay, paycheck, everyText,
    increaseOn, increaseKind, increaseText, increaseMonthsText,
)

private fun GoalFormProblem.text(): UiText = when (this) {
    GoalFormProblem.NameBlank -> UiText.res(R.string.goal_error_name)
    GoalFormProblem.NameTooLong -> UiText.res(R.string.goal_error_name_long, GoalMath.NAME_MAX)
    GoalFormProblem.GoalMissing -> UiText.res(R.string.goal_error_amount)
    GoalFormProblem.GoalTooLarge, GoalFormProblem.AmountTooLarge -> UiText.res(R.string.goal_error_too_large)
    GoalFormProblem.AccountMissing -> UiText.res(R.string.goal_error_account)
    GoalFormProblem.AmountMissing -> UiText.res(R.string.goal_error_contribution)
    GoalFormProblem.DayInvalid -> UiText.res(R.string.goal_error_day)
    GoalFormProblem.PaycheckMissing -> UiText.res(R.string.goal_error_paycheck)
    GoalFormProblem.EveryInvalid -> UiText.res(R.string.goal_error_every, GoalMath.PAYCHECK_EVERY_MAX)
    GoalFormProblem.IncreasePercentInvalid -> UiText.res(R.string.goal_error_increase_percent)
    GoalFormProblem.IncreaseAmountInvalid -> UiText.res(R.string.goal_error_increase_amount)
    GoalFormProblem.IncreaseMonthsInvalid -> UiText.res(R.string.goal_error_increase_months, GoalMath.INCREASE_MONTHS_MAX)
}

/**
 * Checks the form (shared [check]); returns the form with its field errors set, and the draft when it's valid.
 * [accountRequired] is false only when editing a goal that already had no account (its bank was removed): it can
 * still be renamed.
 */
fun GoalForm.validate(accountRequired: Boolean = true): Pair<GoalForm, GoalDraft?> {
    val c = input().check(accountRequired)
    fun err(f: GoalFormField) = c.problems[f]?.text()
    val checked = copy(
        nameError = err(GoalFormField.Name),
        goalError = err(GoalFormField.Goal),
        accountError = err(GoalFormField.Account),
        amountError = err(GoalFormField.Amount),
        dayError = err(GoalFormField.Day),
        paycheckError = err(GoalFormField.Paycheck),
        everyError = err(GoalFormField.Every),
        increaseError = err(GoalFormField.Increase),
        increaseMonthsError = err(GoalFormField.IncreaseMonths),
    )
    return checked to c.draft
}

/** The form after a failed save: a duplicate name goes under Name, anything else is a snackbar. */
fun GoalForm.afterSaveError(error: AppError): Pair<GoalForm, UiMessage?> =
    if (error is AppError.DuplicateName) copy(saving = false, nameError = UiText.Plain(error.message)) to null
    else copy(saving = false) to UiMessage.writeFailed(error)
