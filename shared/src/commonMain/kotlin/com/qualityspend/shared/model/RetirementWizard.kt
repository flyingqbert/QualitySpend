package com.qualityspend.shared.model

import kotlinx.datetime.YearMonth

/*
 * Retirement's Add person wizard (5 steps + review), platform-neutral: the answers as typed, what each action does to
 * them, which steps are complete and where Next goes. The apps map [RetirementWizardAnswers] to their UI and call
 * [RetirementRepository.addPerson] with [RetirementWizard.readyToSave].
 */

enum class RetirementWizardStep {
    Who, Pay, Balance, Dates, Years, Review;

    /** 1-based; the review is 6. */
    val number: Int get() = ordinal + 1

    companion object {
        /** Steps before the review ("Step 2 of 5", the progress bar's segments). */
        const val COUNT = 5
    }
}

/** Every answer as typed or picked so far, where the wizard is, and each step's error sentence once Next checked it. */
data class RetirementWizardAnswers(
    val step: RetirementWizardStep = RetirementWizardStep.Who,
    /** Opened from a review row: Next goes back to the review (or to the first step that needs an answer). */
    val fromReview: Boolean = false,
    val name: String = "",
    val nameError: String? = null,
    val birth: YearMonth? = null,
    val birthError: String? = null,
    val pay: RetirementPayForm = DEFAULT_PAY,
    val balanceText: String = "",
    val balanceError: String? = null,
    /** A tapped stop month. Null: it follows the birth month and withdrawal age ([RetirementInput.defaultStopMonth]). */
    val stop: YearMonth? = null,
    val withdrawalAge: Int = RetirementMath.DEFAULT_WITHDRAWAL_AGE,
    /** The withdrawal age was stepped or fixed by hand (a new birth month then keeps it, within range). */
    val withdrawalAgeSet: Boolean = false,
    val years: Int = RetirementMath.DEFAULT_RETIREMENT_YEARS,
    /**
     * Accounts ticked to sync on the balance step (design/retirement-balances §3.3): while any are, the balance is their
     * clamped sum, worked out from the plan's accounts whenever it's needed (never stored, so a sync mid-wizard can't
     * stale it), and the typed text is ignored. Save creates the person, then links each.
     */
    val accountIds: List<String> = emptyList(),
) {
    companion object {
        /** Salary blank; contribution, match, its cap and pension 0%. */
        val DEFAULT_PAY = RetirementPayForm(contributionText = "0", matchText = "0", matchUpToText = "0", pensionText = "0")
    }
}

sealed interface RetirementWizardAction {
    data class NameText(val text: String) : RetirementWizardAction
    data class PickBirth(val month: YearMonth) : RetirementWizardAction
    data class PayChange(val form: RetirementPayForm) : RetirementWizardAction
    data class BalanceText(val text: String) : RetirementWizardAction
    /** Ticks or unticks [accountId] on the balance step. */
    data class ToggleAccount(val accountId: String) : RetirementWizardAction
    data class PickStop(val month: YearMonth) : RetirementWizardAction
    data class StepWithdrawalAge(val delta: Int) : RetirementWizardAction
    /** "Start at 62": the youngest withdrawal age that isn't before the stop month. */
    data object FixWithdrawalAge : RetirementWizardAction
    data class SetYears(val years: Int) : RetirementWizardAction
    /** Next: checks this step's answers (setting its errors), then moves on. On the review it only re-checks every step. */
    data object Next : RetirementWizardAction
    /** A step back (on the first step the app closes the wizard). */
    data object Back : RetirementWizardAction
    /** A review row: back to that step. */
    data class GoTo(val step: RetirementWizardStep) : RetirementWizardAction
}

object RetirementWizard {

    /** The stop month the dates step shows: the tapped one, or when withdrawals start (this month at least). */
    fun stopMonth(a: RetirementWizardAnswers, today: YearMonth): YearMonth? =
        a.stop ?: a.birth?.let { RetirementInput.defaultStopMonth(it, a.withdrawalAge, today) }

    /** Everything answered so far as a draft; amounts not typed (or not valid) yet count as $0. Null before a birth month. */
    fun draft(a: RetirementWizardAnswers, today: YearMonth): RetirementPersonDraft? = draft(a, today, emptyList())

    /** The ticked accounts' sum, never below $0 (what the server will compute once they're linked). */
    fun tickedTotal(a: RetirementWizardAnswers, accounts: List<RetirementAccount>): Money =
        Money(accounts.filter { it.accountId in a.accountIds }.sumOf { it.balance?.cents ?: 0L }.coerceIn(0L, RetirementMath.MAX_CENTS))

    /** [draft] with the ticked accounts summed from [accounts] (the plan's `eligibleAccounts`, as they are now). */
    fun draft(a: RetirementWizardAnswers, today: YearMonth, accounts: List<RetirementAccount>): RetirementPersonDraft? {
        val birth = a.birth ?: return null
        val pay = a.pay.values()
        return RetirementPersonDraft(
            name = a.name.trim(),
            birthMonth = birth,
            salary = pay?.salary ?: Money.ZERO,
            contributionBp = pay?.contributionBp ?: 0,
            contributionKind = a.pay.contributionKind,
            contributionMonthly = pay?.contributionMonthly ?: Money.ZERO,
            matchKind = a.pay.matchKind,
            matchMonthly = pay?.matchMonthly ?: Money.ZERO,
            matchBp = pay?.matchBp ?: 0,
            matchUpToBp = pay?.matchUpToBp ?: 0,
            pensionBp = pay?.pensionBp ?: 0,
            balance = if (a.accountIds.isNotEmpty()) tickedTotal(a, accounts) else RetirementInput.parseAmount(a.balanceText) ?: Money.ZERO,
            stopWorkMonth = stopMonth(a, today)!!,
            withdrawalAge = a.withdrawalAge,
            retirementYears = a.years,
            accountIds = a.accountIds,
        )
    }

    /** The one-tap fix's age when withdrawals would start before a future stop month; null when nothing needs fixing. */
    fun withdrawalFixAge(a: RetirementWizardAnswers, today: YearMonth): Int? =
        draft(a, today)?.let { RetirementInput.withdrawalFixAge(it.asPerson(), today) }

    /** Whether [step]'s answers are complete and valid. */
    fun isValid(a: RetirementWizardAnswers, step: RetirementWizardStep, today: YearMonth): Boolean = when (step) {
        RetirementWizardStep.Who -> RetirementInput.nameProblem(a.name) == null && a.birth != null
        RetirementWizardStep.Pay -> a.pay.values() != null
        RetirementWizardStep.Balance -> a.accountIds.isNotEmpty() || RetirementInput.parseAmount(a.balanceText) != null
        RetirementWizardStep.Dates -> a.birth != null && withdrawalFixAge(a, today) == null
        RetirementWizardStep.Years, RetirementWizardStep.Review -> true
    }

    fun firstInvalid(a: RetirementWizardAnswers, today: YearMonth): RetirementWizardStep? =
        RetirementWizardStep.entries.firstOrNull { !isValid(a, it, today) }

    /** Where Next goes from a valid [step]: the following step, or (opened from the review) back to it unless a step needs an answer. */
    fun next(a: RetirementWizardAnswers, step: RetirementWizardStep, today: YearMonth): RetirementWizardStep = when {
        step == RetirementWizardStep.Review -> firstInvalid(a, today) ?: RetirementWizardStep.Review
        a.fromReview -> firstInvalid(a, today) ?: RetirementWizardStep.Review
        else -> RetirementWizardStep.entries[step.ordinal + 1]
    }

    /** The draft to create once every step is valid (Save on the review); null otherwise. */
    fun readyToSave(a: RetirementWizardAnswers, today: YearMonth): RetirementPersonDraft? = readyToSave(a, today, emptyList())

    /** [readyToSave] with the ticked accounts summed from [accounts] (the plan's `eligibleAccounts`). */
    fun readyToSave(a: RetirementWizardAnswers, today: YearMonth, accounts: List<RetirementAccount>): RetirementPersonDraft? {
        if (firstInvalid(a, today) != null) return null
        return draft(a, today, accounts)?.takeIf { RetirementMath.problem(it, today) == null }
    }

    /** Step 1 with nothing answered (Swift can't call a constructor with defaults). */
    fun start() = RetirementWizardAnswers()

    fun reduce(a: RetirementWizardAnswers, action: RetirementWizardAction, today: YearMonth): RetirementWizardAnswers = when (action) {
        is RetirementWizardAction.NameText -> a.copy(name = action.text, nameError = null)
        is RetirementWizardAction.PickBirth -> {
            // Someone already past the default age starts withdrawals at today's age (the stepper's lowest).
            val range = RetirementInput.wizardAgeRange(action.month, today)
            val age = (if (a.withdrawalAgeSet) a.withdrawalAge else RetirementMath.DEFAULT_WITHDRAWAL_AGE).coerceIn(range)
            a.copy(birth = action.month, birthError = null, withdrawalAge = age)
        }
        is RetirementWizardAction.PayChange -> a.copy(pay = action.form)
        is RetirementWizardAction.BalanceText -> a.copy(balanceText = action.text, balanceError = null)
        is RetirementWizardAction.ToggleAccount -> a.copy(
            accountIds = if (action.accountId in a.accountIds) a.accountIds - action.accountId else a.accountIds + action.accountId,
            balanceError = null,
        )
        is RetirementWizardAction.PickStop -> a.copy(stop = action.month)
        is RetirementWizardAction.StepWithdrawalAge -> a.birth?.let { birth ->
            a.copy(withdrawalAge = (a.withdrawalAge + action.delta).coerceIn(RetirementInput.wizardAgeRange(birth, today)), withdrawalAgeSet = true)
        } ?: a
        RetirementWizardAction.FixWithdrawalAge -> withdrawalFixAge(a, today)?.let { a.copy(withdrawalAge = it, withdrawalAgeSet = true) } ?: a
        is RetirementWizardAction.SetYears -> a.copy(years = action.years.coerceIn(1, RetirementMath.RETIREMENT_YEARS_MAX))
        RetirementWizardAction.Next -> {
            val checked = when (a.step) {
                RetirementWizardStep.Who -> a.copy(
                    nameError = RetirementInput.nameProblem(a.name),
                    birthError = if (a.birth == null) RetirementInput.BIRTH_PROBLEM else null,
                )
                RetirementWizardStep.Pay -> a.copy(pay = a.pay.validate().first)
                RetirementWizardStep.Balance -> a.copy(
                    balanceError = if (a.accountIds.isEmpty() && RetirementInput.parseAmount(a.balanceText) == null) RetirementInput.AMOUNT_PROBLEM else null,
                )
                else -> a
            }
            if (isValid(checked, a.step, today)) checked.copy(step = next(checked, a.step, today)) else checked
        }
        RetirementWizardAction.Back ->
            if (a.step == RetirementWizardStep.Who) a else a.copy(step = RetirementWizardStep.entries[a.step.ordinal - 1])
        is RetirementWizardAction.GoTo -> a.copy(step = action.step, fromReview = true)
    }
}
