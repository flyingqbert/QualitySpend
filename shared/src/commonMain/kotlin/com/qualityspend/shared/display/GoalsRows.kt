package com.qualityspend.shared.display

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.repo.EntriesPaging
import kotlinx.datetime.LocalDate

// Budgets › Saving and the goal sheet as Android and iOS draw them, built from a goal and its ledger.

/** One goal on Budgets › Saving: a progress row that opens the goal sheet. */
data class GoalRow(val id: String, val model: BudgetRowModel)

data class HistoryRow(
    val id: String,
    val title: String,
    val amount: String,
    val date: String,
    val note: String?,
    val added: Boolean,
    val accessibilityText: String,
    /** Still being saved: can't be opened yet. */
    val pending: Boolean,
) {
    /** "Dec 1 · new tires" */
    val caption: String get() = listOfNotNull(date, note).joinToString(" · ")
}

/** The goal sheet: progress, what's next, actions and history. Built from the repository, so it stays live. */
data class GoalDetailState(
    val goalId: String,
    val name: String,
    /** "$1,700" / "of $5,000" */
    val savedText: String,
    val ofText: String,
    val progress: Float,
    /** "$3,300 to go · next $200 on Dec 1", "Goal reached", "Completed". */
    val progressLine: String,
    val reached: Boolean,
    /** Completed (not paid): offers Reopen. */
    val completed: Boolean,
    /** Saving is paused until an account is picked. */
    val paused: Boolean,
    /** "In Checking ••0000", or null with no account. */
    val accountText: String?,
    val canTakeOut: Boolean,
    /** "$1,700": what Mark complete frees, or null when nothing is saved. */
    val freesText: String?,
    val accessibilityText: String,
    val barLabel: String,
    val barState: String,
    /** What's saved ([savedText]), for the count-up when the sheet opens and when money goes in or out. */
    val saved: Money = Money.ZERO,
    /** "Increases 5% every 3 months · next on Mar 1" while saving with an auto increase. */
    val increaseText: String? = null,
    /** Shows "Pause saving" / "Resume saving" (saving on its own, or paused by the person). */
    val canPause: Boolean = false,
    /** Paused by the person: the note replaces what's next, the bar is muted, the button says Resume. */
    val savingPaused: Boolean = false,
    /** The lines shown: the newest [GoalHistoryWindow.PREVIEW], or all after "Show all". */
    val history: List<HistoryRow> = emptyList(),
    /** How many lines there are in all (for "Show all (N)"); 0 when everything is shown or more are on the server. */
    val historyMore: Int = 0,
    /** "Show all" without a count: older lines are still on the server (the ledger loads a page at a time). */
    val historyShowAll: Boolean = false,
    val historyLoading: Boolean = false,
    val historyError: String? = null,
    /** Everything shown and older pages left: scrolling to the end loads the next. */
    val historyHasMore: Boolean = false,
    val historyLoadingMore: Boolean = false,
    /** The next page failed to load (read message); retry loads it again. */
    val historyMoreError: String? = null,
)

/** One goal as a progress row. [accounts] decide whether saving is paused (`isPaused`); null = not loaded. */
fun SavingsGoal.goalRow(today: LocalDate, accounts: List<Account>?): GoalRow {
    val d = display(today, accounts)
    return GoalRow(
        id,
        BudgetRowModel(
            categoryName = d.name,
            spent = d.savedText,
            ofBudget = d.ofText,
            status = d.statusText,
            over = false,
            progress = d.progress,
            percent = d.percent,
            done = d.reached,
            paused = d.savingPaused,
            accessibilityText = d.accessibilityText,
            barLabel = d.barLabel,
            barState = d.barState,
        ),
    )
}

/** Budgets › Saving's list: active and reached goals. */
fun activeGoalRows(goals: List<SavingsGoal>, today: LocalDate, accounts: List<Account>?): List<GoalRow> =
    goals.filter { it.status.holdsMoney }.map { it.goalRow(today, accounts) }

/** "Completed goals", listed in their own sheet. */
fun completedGoalRows(goals: List<SavingsGoal>, today: LocalDate, accounts: List<Account>?): List<GoalRow> =
    goals.filter { it.status == GoalStatus.Completed }.map { it.goalRow(today, accounts) }

fun SavingsEntry.historyRow(today: LocalDate): HistoryRow {
    val d = display(today)
    return HistoryRow(id, d.title, d.amountText, d.dateText, d.note, d.added, d.accessibilityText, pending = isPending)
}

/** The goal sheet. [paging]: the open ledger's older pages on the server. */
fun SavingsGoal.detailState(
    today: LocalDate, accounts: List<Account>?, entries: Loadable<List<SavingsEntry>>, showAllHistory: Boolean, paging: EntriesPaging,
): GoalDetailState {
    val d = display(today, accounts)
    val history = entries.value.orEmpty().map { it.historyRow(today) }
    val window = GoalHistoryWindow.of(history.size, showAllHistory, paging.hasMore)
    return GoalDetailState(
        goalId = id,
        name = name,
        savedText = d.savedText,
        saved = saved,
        ofText = d.ofText,
        progress = d.progress,
        progressLine = d.progressLine,
        reached = d.reached,
        completed = status == GoalStatus.Completed,
        paused = d.paused,
        accountText = accountName(accounts),
        canTakeOut = d.canWithdraw,
        freesText = freesText,
        accessibilityText = d.accessibilityText,
        barLabel = d.barLabel,
        barState = d.barState,
        increaseText = d.increaseText,
        canPause = d.canPause,
        savingPaused = d.savingPaused,
        history = history.take(window.shown),
        historyMore = window.more,
        historyShowAll = window.showAll,
        historyLoading = entries.value == null && entries.error == null,
        historyError = if (entries.value == null) entries.error?.readMessage else null,
        historyHasMore = window.hasMore,
        historyLoadingMore = showAllHistory && paging.loadingMore,
        historyMoreError = if (showAllHistory) paging.error?.readMessage else null,
    )
}

/** The live preview under the goal form: what it would do, as typed. */
data class GoalFormPreview(
    /** "Next: $200 on Dec 1" */
    val nextText: String?,
    /** "Reaches $1,200 by Nov 2027" */
    val projectionText: String?,
    /** "Increases 5% every 12 months · next on Nov 28" */
    val increaseText: String?,
)

/**
 * The goal as the form would save it (a new goal starts saving today; an edited one keeps its ledger), as preview
 * texts; null while what's typed isn't valid.
 */
fun GoalFormInput.preview(today: LocalDate, existing: SavingsGoal?, accountRequired: Boolean): GoalFormPreview? {
    val draft = check(accountRequired).draft ?: return null
    val goal = existing?.edited(draft, today) ?: draft.newGoal(today, "preview")
    return GoalFormPreview(goal.nextContribution(today)?.text, goal.projectionText(today), goal.increaseText(today))
}

/** What's wrong with a typed Add money / Take money out amount. */
enum class GoalMoneyProblem { Missing, TooLarge, MoreThanSaved }

/** [goal]: the one the money goes in or out of (null when it isn't loaded: the server checks). */
fun goalMoneyProblem(text: String, takeOut: Boolean, goal: SavingsGoal?): GoalMoneyProblem? {
    val amount = Money.parse(text)?.takeIf { it.cents > 0 } ?: return GoalMoneyProblem.Missing
    return when {
        !GoalMath.isValidAmount(amount) -> GoalMoneyProblem.TooLarge
        takeOut && goal != null && !GoalMath.canWithdraw(amount, goal.saved) -> GoalMoneyProblem.MoreThanSaved
        else -> null
    }
}

/** A typed money field in cents, for Swift (a nullable [Money] reaches it as an untyped object). */
fun moneyInputCents(text: String): Long? = Money.parse(text)?.cents
