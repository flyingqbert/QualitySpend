package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsGoal

// The goal editor and goal sheet: what the form fields hold, how typed text parses, and the sheet's derived values.
// Error wording stays on each platform (string resources); these return what's wrong, not the words.

/** "1700" / "1700.50": what a money field holds for editing. */
fun Money.plainShort(): String = toPlainString().removeSuffix(".00")

/** "$50" once [text] is a positive amount (the button's "Add $50"), else null. */
fun positiveAmountText(text: String): String? = Money.parse(text)?.takeIf { it.cents > 0 }?.formatShort()

/** An increase as the form holds it: percent basis points read like money (250 → "2.5"); an amount keeps its cents ("25.50"). */
fun IncreasePlan.valueText(): String =
    Money(value).plainShort().let { if (kind == IncreaseKind.Percent && '.' in it) it.trimEnd('0') else it }

/** What's wrong with a typed goal or contribution amount. */
enum class GoalAmountProblem { Missing, TooLarge }

/** What's wrong with a typed goal name ([GoalMath.NAME_MAX] at most). */
enum class GoalNameProblem { Blank, TooLong }

object GoalInput {
    /** Day of the month: 1–28, or [GoalMath.LAST_DAY] when "Last day" is on; null when what's typed isn't a day. */
    fun day(text: String, lastDay: Boolean): Int? =
        if (lastDay) GoalMath.LAST_DAY else text.trim().toIntOrNull()?.takeIf { it in 1..28 }

    /** "Every [N] paychecks". */
    fun paycheckEvery(text: String): Int? = text.trim().toIntOrNull()?.takeIf(GoalMath::isValidPaycheckEvery)

    /** The increase: a percent reads like money ("5" → 500 basis points, "2.5" → 250); an amount is cents. */
    fun increaseValue(text: String, kind: IncreaseKind): Long? = Money.parse(text)?.cents?.takeIf { v ->
        v > 0 && if (kind == IncreaseKind.Percent) v <= GoalMath.PERCENT_MAX_BP else v <= GoalMath.MAX_CENTS
    }

    /** "every [N] months", 1–[GoalMath.INCREASE_MONTHS_MAX]. */
    fun increaseMonths(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..GoalMath.INCREASE_MONTHS_MAX }

    fun amountProblem(text: String): GoalAmountProblem? {
        val m = Money.parse(text)
        return when {
            m == null || m.cents <= 0 -> GoalAmountProblem.Missing
            !GoalMath.isValidAmount(m) -> GoalAmountProblem.TooLarge
            else -> null
        }
    }

    fun nameProblem(name: String): GoalNameProblem? = when {
        name.isBlank() -> GoalNameProblem.Blank
        name.trim().length > GoalMath.NAME_MAX -> GoalNameProblem.TooLong
        else -> null
    }
}

/**
 * An account the goal's money can sit in. [unavailable]: the goal's current account, no longer shown in
 * QualitySpend: listed (selected) so the person sees why saving paused, but not offered to other goals.
 */
data class GoalAccountOption(val id: String, val title: String, val subtitle: String?, val unavailable: Boolean = false)

/** Shown checking and savings accounts, by bank. */
fun goalAccountOptions(connections: List<Connection>): List<GoalAccountOption> =
    connections.flatMap { c -> c.accounts.filter { it.canHoldGoal }.map { GoalAccountOption(it.id, it.displayName, c.institutionName) } }

/** The editor's account list: eligible accounts, plus [currentId] (marked unavailable) when it's no longer shown. */
fun editorAccountOptions(connections: List<Connection>, currentId: String?): List<GoalAccountOption> {
    val eligible = goalAccountOptions(connections)
    if (currentId == null || eligible.any { it.id == currentId }) return eligible
    val current = connections.firstNotNullOfOrNull { c -> c.accounts.firstOrNull { it.id == currentId }?.let { it to c } } ?: return eligible
    return listOf(GoalAccountOption(current.first.id, current.first.displayName, current.second.institutionName, unavailable = true)) + eligible
}

/** "In Checking ••0000": the goal's account name, or null with no account (or accounts not loaded). */
fun SavingsGoal.accountName(accounts: List<Account>?): String? =
    accountId?.let { a -> accounts?.firstOrNull { it.id == a }?.displayName }

/** "Take money out" is offered: the goal holds money. */
val SavingsGoal.canTakeOut: Boolean get() = status.holdsMoney && saved.cents > 0

/** "$1,700": what Mark complete frees, or null when nothing is saved. */
val SavingsGoal.freesText: String? get() = saved.takeIf { it.cents > 0 }?.formatShort()

/**
 * The goal sheet's history: the newest [PREVIEW] lines until "Show all", then everything loaded, with older
 * pages fetched as the list scrolls to the end.
 */
data class GoalHistoryWindow(
    /** Lines to show. */
    val shown: Int,
    /** "Show all (N)": the count, or 0 when everything is shown or more are on the server. */
    val more: Int,
    /** "Show all" without a count: older lines are still on the server. */
    val showAll: Boolean,
    /** Everything loaded is shown and older pages are left: scrolling to the end loads the next. */
    val hasMore: Boolean,
) {
    companion object {
        /** History lines shown before "Show all (N)". */
        const val PREVIEW = 5

        fun of(loaded: Int, showingAll: Boolean, serverHasMore: Boolean): GoalHistoryWindow {
            val shown = if (showingAll) loaded else minOf(loaded, PREVIEW)
            return GoalHistoryWindow(
                shown = shown,
                more = if (shown < loaded && !serverHasMore) loaded else 0,
                showAll = !showingAll && serverHasMore,
                hasMore = showingAll && serverHasMore,
            )
        }
    }
}

/** A field of the New / Edit goal form, for [GoalFormInput.check]'s problems. */
enum class GoalFormField { Name, Goal, Account, Amount, Day, Paycheck, Every, Increase, IncreaseMonths }

/** What's wrong with one field; each app words it (Android string resources, the web's strings). */
enum class GoalFormProblem {
    NameBlank, NameTooLong, GoalMissing, GoalTooLarge, AccountMissing, AmountMissing, AmountTooLarge, DayInvalid,
    PaycheckMissing, EveryInvalid, IncreasePercentInvalid, IncreaseAmountInvalid, IncreaseMonthsInvalid,
}

/**
 * The goal editor as typed (Android's `GoalForm` without its error texts): Auto save on is an amount, when (day 1–28
 * or the last day, or every N paychecks from a payer) and an optional auto increase; off is none of those.
 */
data class GoalFormInput(
    val name: String = "",
    val goalText: String = "",
    val accountId: String? = null,
    val autoSave: Boolean = true,
    val amountText: String = "",
    val schedule: GoalSchedule = GoalSchedule.DayOfMonth,
    val dayText: String = "1",
    val lastDay: Boolean = false,
    val paycheck: PaycheckSchedule? = null,
    val everyText: String = "1",
    val increaseOn: Boolean = false,
    val increaseKind: IncreaseKind = IncreaseKind.Percent,
    val increaseText: String = "",
    val increaseMonthsText: String = DEFAULT_INCREASE_MONTHS,
) {
    companion object {
        /** A raise a year, by default. */
        const val DEFAULT_INCREASE_MONTHS = "12"

        /** The form for editing [g]. */
        fun from(g: SavingsGoal) = GoalFormInput(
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

/** [GoalFormInput.check]: each field's problem (in form order), and the draft to save when there are none. */
data class GoalFormCheck(val problems: Map<GoalFormField, GoalFormProblem>, val draft: GoalDraft?) {
    fun problem(field: GoalFormField): GoalFormProblem? = problems[field]
}

private fun amountFormProblem(text: String, missing: GoalFormProblem, tooLarge: GoalFormProblem): GoalFormProblem? =
    when (GoalInput.amountProblem(text)) {
        GoalAmountProblem.Missing -> missing
        GoalAmountProblem.TooLarge -> tooLarge
        null -> null
    }

/**
 * Save's check. [accountRequired] is false only when editing a goal that already had no account (its bank was
 * removed): it can still be renamed. Auto save off hides the amount, schedule and increase: none is checked or sent.
 * On paychecks (or with Auto save off) the day isn't used (it's kept for switching back), so a cleared day doesn't block.
 */
fun GoalFormInput.check(accountRequired: Boolean = true): GoalFormCheck {
    val onPaychecks = autoSave && schedule == GoalSchedule.Paycheck
    val increasing = autoSave && increaseOn
    val typedDay = GoalInput.day(dayText, lastDay)
    val day = if (onPaychecks || !autoSave) typedDay ?: 1 else typedDay
    val every = GoalInput.paycheckEvery(everyText)
    val increaseValue = GoalInput.increaseValue(increaseText, increaseKind)
    val months = GoalInput.increaseMonths(increaseMonthsText)
    val problems = linkedMapOf<GoalFormField, GoalFormProblem>()
    when (GoalInput.nameProblem(name)) {
        GoalNameProblem.Blank -> problems[GoalFormField.Name] = GoalFormProblem.NameBlank
        GoalNameProblem.TooLong -> problems[GoalFormField.Name] = GoalFormProblem.NameTooLong
        null -> {}
    }
    amountFormProblem(goalText, GoalFormProblem.GoalMissing, GoalFormProblem.GoalTooLarge)?.let { problems[GoalFormField.Goal] = it }
    if (accountId == null && accountRequired) problems[GoalFormField.Account] = GoalFormProblem.AccountMissing
    if (autoSave) amountFormProblem(amountText, GoalFormProblem.AmountMissing, GoalFormProblem.AmountTooLarge)?.let { problems[GoalFormField.Amount] = it }
    if (day == null) problems[GoalFormField.Day] = GoalFormProblem.DayInvalid
    if (onPaychecks && paycheck == null) problems[GoalFormField.Paycheck] = GoalFormProblem.PaycheckMissing
    if (onPaychecks && every == null) problems[GoalFormField.Every] = GoalFormProblem.EveryInvalid
    if (increasing && increaseValue == null) {
        problems[GoalFormField.Increase] =
            if (increaseKind == IncreaseKind.Percent) GoalFormProblem.IncreasePercentInvalid else GoalFormProblem.IncreaseAmountInvalid
    }
    if (increasing && months == null) problems[GoalFormField.IncreaseMonths] = GoalFormProblem.IncreaseMonthsInvalid
    if (problems.isNotEmpty() || day == null) return GoalFormCheck(problems, null)
    return GoalFormCheck(
        problems,
        GoalDraft(
            name.trim(), Money.parse(goalText)!!, accountId, if (autoSave) Money.parse(amountText)!! else Money.ZERO, day,
            paycheck = if (onPaychecks) paycheck!!.copy(every = every!!) else null,
            increase = if (increasing) IncreasePlan(increaseKind, increaseValue!!, months!!) else null,
            autoSave = autoSave,
        ),
    )
}
