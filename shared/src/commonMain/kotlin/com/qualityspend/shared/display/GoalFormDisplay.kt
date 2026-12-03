package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.GoalMath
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
