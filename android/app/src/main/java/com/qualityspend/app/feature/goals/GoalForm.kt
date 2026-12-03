package com.qualityspend.app.feature.goals

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.GoalAmountProblem
import com.qualityspend.shared.display.GoalInput
import com.qualityspend.shared.display.GoalNameProblem
import com.qualityspend.shared.display.plainShort
import com.qualityspend.shared.display.valueText
import com.qualityspend.shared.display.increaseText
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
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
        const val DEFAULT_INCREASE_MONTHS = "12"

        fun from(g: SavingsGoal) = GoalForm(
            name = g.name,
            goalText = g.goal.plainShort(),
            accountId = g.accountId,
            autoSave = g.autoSave,
            amountText = if (g.contribution.cents > 0) g.contribution.plainShort() else "",
            schedule = g.schedule,
            dayText = if (g.scheduleDay == GoalMath.LAST_DAY) "28" else g.scheduleDay.toString(),
            lastDay = g.scheduleDay == GoalMath.LAST_DAY,
            paycheck = g.paycheck,
            everyText = (g.paycheck?.every ?: 1).toString(),
            increaseOn = g.increase != null,
            increaseKind = g.increase?.plan?.kind ?: IncreaseKind.Percent,
            increaseText = g.increase?.plan?.valueText().orEmpty(),
            increaseMonthsText = g.increase?.plan?.everyMonths?.toString() ?: DEFAULT_INCREASE_MONTHS,
        )
    }
}

internal fun moneyError(text: String, empty: Int): UiText? = when (GoalInput.amountProblem(text)) {
    GoalAmountProblem.Missing -> UiText.res(empty)
    GoalAmountProblem.TooLarge -> UiText.res(R.string.goal_error_too_large)
    null -> null
}

/**
 * Checks the form; returns the form with its field errors set, and the draft when it's valid. [accountRequired]
 * is false only when editing a goal that already had no account (its bank was removed): it can still be renamed.
 */
fun GoalForm.validate(accountRequired: Boolean = true): Pair<GoalForm, GoalDraft?> {
    // Auto save off hides the amount, schedule and increase: none of them is checked or sent.
    val onPaychecks = autoSave && schedule == GoalSchedule.Paycheck
    val increaseOn = autoSave && increaseOn
    val typedDay = GoalInput.day(dayText, lastDay)
    // On paychecks (or with Auto save off) the day isn't used (it's kept for switching back), so a cleared day field doesn't block saving.
    val day = if (onPaychecks || !autoSave) typedDay ?: 1 else typedDay
    val every = GoalInput.paycheckEvery(everyText)
    val increaseValue = GoalInput.increaseValue(increaseText, increaseKind)
    val months = GoalInput.increaseMonths(increaseMonthsText)
    val checked = copy(
        nameError = when (GoalInput.nameProblem(name)) {
            GoalNameProblem.Blank -> UiText.res(R.string.goal_error_name)
            GoalNameProblem.TooLong -> UiText.res(R.string.goal_error_name_long, GoalMath.NAME_MAX)
            null -> null
        },
        goalError = moneyError(goalText, R.string.goal_error_amount),
        accountError = if (accountId == null && accountRequired) UiText.res(R.string.goal_error_account) else null,
        amountError = if (autoSave) moneyError(amountText, R.string.goal_error_contribution) else null,
        dayError = if (day == null) UiText.res(R.string.goal_error_day) else null,
        paycheckError = if (onPaychecks && paycheck == null) UiText.res(R.string.goal_error_paycheck) else null,
        everyError = if (onPaychecks && every == null) UiText.res(R.string.goal_error_every, GoalMath.PAYCHECK_EVERY_MAX) else null,
        increaseError = when {
            !increaseOn || increaseValue != null -> null
            increaseKind == IncreaseKind.Percent -> UiText.res(R.string.goal_error_increase_percent)
            else -> UiText.res(R.string.goal_error_increase_amount)
        },
        increaseMonthsError = if (increaseOn && months == null) UiText.res(R.string.goal_error_increase_months, GoalMath.INCREASE_MONTHS_MAX) else null,
    )
    val errors = with(checked) { listOf(nameError, goalError, accountError, amountError, dayError, paycheckError, everyError, increaseError, increaseMonthsError) }
    if (errors.any { it != null } || day == null) return checked to null
    return checked to GoalDraft(
        name.trim(), Money.parse(goalText)!!, accountId, if (autoSave) Money.parse(amountText)!! else Money.ZERO, day,
        paycheck = if (onPaychecks) paycheck!!.copy(every = every!!) else null,
        increase = if (increaseOn) IncreasePlan(increaseKind, increaseValue!!, months!!) else null,
        autoSave = autoSave,
    )
}

/** The form after a failed save: a duplicate name goes under Name, anything else is a snackbar. */
fun GoalForm.afterSaveError(error: AppError): Pair<GoalForm, UiMessage?> =
    if (error is AppError.DuplicateName) copy(saving = false, nameError = UiText.Plain(error.message)) to null
    else copy(saving = false) to UiMessage.writeFailed(error)
