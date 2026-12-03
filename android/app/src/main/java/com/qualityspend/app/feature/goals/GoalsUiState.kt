package com.qualityspend.app.feature.goals

import com.qualityspend.shared.repo.EntriesPaging
import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.core.plaid.PlaidLinkState
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.increaseText
import com.qualityspend.shared.display.nextContribution
import com.qualityspend.shared.display.projectionText
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.datetime.LocalDate

/** History lines shown before "Show all (N)". */
const val HISTORY_PREVIEW = 5

/** One goal on Budgets › Saving: a progress row that opens the goal sheet. */
@Immutable
data class GoalRow(val id: String, val model: BudgetRowModel)

/**
 * An account the goal's money can sit in. [unavailable]: the goal's current account, no longer shown in
 * QualitySpend: listed (selected) so the person sees why saving paused, but not offered to other goals.
 */
@Immutable
data class GoalAccountOption(val id: String, val title: String, val subtitle: String?, val unavailable: Boolean = false)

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
            // Percent in basis points reads like money: 250 → "2.5"; an amount keeps its cents ("25.50").
            increaseText = g.increase?.plan?.let { p ->
                Money(p.value).plainShort().let { if (p.kind == IncreaseKind.Percent && '.' in it) it.trimEnd('0') else it }
            }.orEmpty(),
            increaseMonthsText = g.increase?.plan?.everyMonths?.toString() ?: DEFAULT_INCREASE_MONTHS,
        )
    }
}

/** "1700" / "1700.50": what a money field holds for editing. */
fun Money.plainShort(): String = toPlainString().removeSuffix(".00")

private fun moneyError(text: String, empty: Int): UiText? {
    val m = Money.parse(text)
    return when {
        m == null || m.cents <= 0 -> UiText.res(empty)
        !GoalMath.isValidAmount(m) -> UiText.res(R.string.goal_error_too_large)
        else -> null
    }
}

/**
 * Checks the form; returns the form with its field errors set, and the draft when it's valid. [accountRequired]
 * is false only when editing a goal that already had no account (its bank was removed): it can still be renamed.
 */
fun GoalForm.validate(accountRequired: Boolean = true): Pair<GoalForm, GoalDraft?> {
    // Auto save off hides the amount, schedule and increase: none of them is checked or sent.
    val onPaychecks = autoSave && schedule == GoalSchedule.Paycheck
    val increaseOn = autoSave && increaseOn
    val typedDay = if (lastDay) GoalMath.LAST_DAY else dayText.trim().toIntOrNull()?.takeIf { it in 1..28 }
    // On paychecks (or with Auto save off) the day isn't used (it's kept for switching back), so a cleared day field doesn't block saving.
    val day = if (onPaychecks || !autoSave) typedDay ?: 1 else typedDay
    val every = everyText.trim().toIntOrNull()?.takeIf(GoalMath::isValidPaycheckEvery)
    // A percent reads like money: "5" → 500 basis points, "2.5" → 250.
    val increaseValue = Money.parse(increaseText)?.cents?.takeIf { v ->
        v > 0 && if (increaseKind == IncreaseKind.Percent) v <= GoalMath.PERCENT_MAX_BP else v <= GoalMath.MAX_CENTS
    }
    val months = increaseMonthsText.trim().toIntOrNull()?.takeIf { it in 1..GoalMath.INCREASE_MONTHS_MAX }
    val checked = copy(
        nameError = when {
            name.isBlank() -> UiText.res(R.string.goal_error_name)
            name.trim().length > GoalMath.NAME_MAX -> UiText.res(R.string.goal_error_name_long, GoalMath.NAME_MAX)
            else -> null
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

@Immutable
data class GoalEditorState(
    /** Null for a new goal. */
    val goalId: String?,
    /** The goal's saved name (the sheet's subtitle), not what's being typed. */
    val originalName: String?,
    val form: GoalForm,
    /** False when editing a goal whose bank was removed: it can be renamed before an account is picked. */
    val accountRequired: Boolean = true,
    /** Eligible accounts, plus the goal's current one when it's no longer shown. */
    val accounts: List<GoalAccountOption> = emptyList(),
    /** "Next: $200 on Dec 1" for what's typed, or null while it isn't valid. */
    val nextText: String? = null,
    /** "Reaches $1,200 by Nov 2027" */
    val projectionText: String? = null,
    /** "Increases 5% every 12 months · next on Nov 28" while the increase is on and what's typed is valid. */
    val increasePreview: String? = null,
)

/** "Pick a paycheck": repeating deposits into the goal's account. */
@Immutable
data class PaycheckPickerState(
    val loading: Boolean = true,
    val error: String? = null,
    /** Loaded candidates (null while loading or failed). */
    val candidates: List<PaycheckCandidate>? = null,
    /** The payer the form has, shown selected. */
    val selected: String? = null,
) {
    /** "Acme Corp Payroll" / "Every 2 weeks · last $2,150 on Nov 27". */
    val options: List<PickerOption<String>> get() =
        candidates.orEmpty().map { PickerOption(it.payer, it.name, selected = it.payer == selected, subtitle = it.subtitle()) }
    val empty: Boolean get() = candidates?.isEmpty() == true
}

@Immutable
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
)

/** The goal sheet: progress, what's next, actions and history. Built from the repository, so it stays live. */
@Immutable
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
    /** "Increases 5% every 3 months · next on Mar 1" while saving with an auto increase. */
    val increaseText: String? = null,
    /** Shows "Pause saving" / "Resume saving" (saving on its own, or paused by the person). */
    val canPause: Boolean = false,
    /** Paused by the person: the note replaces what's next, the bar is muted, the button says Resume. */
    val savingPaused: Boolean = false,
    /** The lines shown: the newest [HISTORY_PREVIEW], or all after "Show all". */
    val history: List<HistoryRow> = emptyList(),
    /** How many lines there are in all (for "Show all (N)"); 0 when everything is shown or more are on the server. */
    val historyMore: Int = 0,
    /** "Show all" without a count: older lines are still on the server (the ledger loads a page at a time). */
    val historyShowAll: Boolean = false,
    val historyLoading: Boolean = false,
    val historyError: String? = null,
    /** Everything shown and older pages left: scrolling to the end loads the next ([GoalsAction.LoadMoreHistory]). */
    val historyHasMore: Boolean = false,
    val historyLoadingMore: Boolean = false,
    /** The next page failed to load (read message); retry loads it again. */
    val historyMoreError: String? = null,
)

/** One history line opened from the goal sheet: "Remove this entry". */
@Immutable
data class EntrySheetState(val goalId: String, val goalName: String, val entryId: String, val row: HistoryRow)

/** Add money / Take money out. */
@Immutable
data class GoalMoneyState(
    val goalId: String,
    val goalName: String,
    val takeOut: Boolean,
    /** "$1,700": the most that can come out. */
    val savedText: String,
    /** "1700": what "Take out all" fills in. */
    val savedPlain: String = "",
    /** "$1,700" for "Take out all $1,700". */
    val savedShort: String = "",
    val amountText: String = "",
    val note: String = "",
    val error: UiText? = null,
    val saving: Boolean = false,
) {
    /** "$50" once the amount parses and nothing's wrong, for the button ("Add $50"). */
    val amountLabel: String? get() = if (error != null) null else Money.parse(amountText)?.takeIf { it.cents > 0 }?.formatShort()
}

@Immutable
/** [paidPurchases]: purchases paid from this goal, which count in budgets again once it's deleted. */
data class ConfirmDeleteGoal(val goalId: String, val name: String, val paidPurchases: Int = 0)

@Immutable
data class GoalsUiState(
    /** Active and reached goals. */
    val rows: List<GoalRow> = emptyList(),
    /** Completed goals, listed in their own sheet. */
    val completed: List<GoalRow> = emptyList(),
    val loaded: Boolean = false,
    val error: String? = null,
    val editor: GoalEditorState? = null,
    /** Open over the editor (which comes back when it closes). */
    val paycheckPicker: PaycheckPickerState? = null,
    val detail: GoalDetailState? = null,
    val entry: EntrySheetState? = null,
    val money: GoalMoneyState? = null,
    val showCompleted: Boolean = false,
    val confirmDelete: ConfirmDeleteGoal? = null,
    /** "Link an account" (no eligible account yet): creating a link token. */
    val linkPreparing: Boolean = false,
    /** A link token is ready: the Route opens Plaid Link once (only a host that doesn't already run the link flow). */
    val pendingPlaidLink: PendingPlaidLink? = null,
    /** This screen's own snackbar text. */
    val message: UiMessage? = null,
    /**
     * The shared link flow's result text. Shown by a host that doesn't show it already (Budgets); Overview's
     * own state carries the same flow, so it skips this to avoid a second snackbar.
     */
    val plaidMessage: UiMessage? = null,
)

/** Undo tokens handed to the snackbar. */
data class UndoAddEntry(val goalId: String, val entryId: String)
data class UndoRemoveEntry(val goalId: String, val entry: SavingsEntry)
data class UndoComplete(val goalId: String)
/** Undo "Pause saving" / "Resume saving": set it back to [paused]. */
data class UndoPause(val goalId: String, val paused: Boolean)

sealed interface GoalsAction {
    data object Retry : GoalsAction
    data object NewGoal : GoalsAction
    data class Open(val goalId: String) : GoalsAction
    data object DismissDetail : GoalsAction
    data object ShowAllHistory : GoalsAction
    /** Scrolled to the end of a fully shown history with older pages left (or retry after one failed). */
    data object LoadMoreHistory : GoalsAction
    data object Edit : GoalsAction
    data class EditForm(val form: GoalForm) : GoalsAction
    data object SaveGoal : GoalsAction
    data object DismissEditor : GoalsAction
    /** "Day of the month" / "Paycheck"; picking Paycheck with no payer yet opens the picker. */
    data class SetSchedule(val schedule: GoalSchedule) : GoalsAction
    data object OpenPaycheckPicker : GoalsAction
    data class PickPaycheck(val payer: String) : GoalsAction
    data object RetryPaychecks : GoalsAction
    data object DismissPaycheckPicker : GoalsAction
    data object AskDelete : GoalsAction
    data object ConfirmDelete : GoalsAction
    data object DismissDelete : GoalsAction
    data object AddMoney : GoalsAction
    data object TakeOut : GoalsAction
    data class MoneyAmount(val text: String) : GoalsAction
    data object TakeOutAll : GoalsAction
    data class MoneyNote(val text: String) : GoalsAction
    data object SaveMoney : GoalsAction
    data object DismissMoney : GoalsAction
    data object MarkComplete : GoalsAction
    /** "Pause saving" / "Resume saving" on the open goal. */
    data object TogglePause : GoalsAction
    data object Reopen : GoalsAction
    data class OpenEntry(val entryId: String) : GoalsAction
    data object RemoveEntry : GoalsAction
    data object DismissEntry : GoalsAction
    data object ShowCompleted : GoalsAction
    data object DismissCompleted : GoalsAction
    data object LinkAccount : GoalsAction
    data object PlaidLaunched : GoalsAction
    data class PlaidFinished(val outcome: PlaidLinkOutcome) : GoalsAction
    data class Undo(val token: Any) : GoalsAction
    data object MessageShown : GoalsAction
    data object PlaidMessageShown : GoalsAction
}

/** Local, screen-only state the ViewModel keeps; [detailGoalId] picks the goal sheet's goal. */
@Immutable
data class GoalsLocal(
    val detailGoalId: String? = null,
    val showAllHistory: Boolean = false,
    val editor: GoalEditorState? = null,
    val paycheckPicker: PaycheckPickerState? = null,
    val entryId: String? = null,
    val money: GoalMoneyState? = null,
    val showCompleted: Boolean = false,
    /** The goal sheet was opened from Completed goals: closing it goes back there. */
    val fromCompleted: Boolean = false,
    val confirmDelete: ConfirmDeleteGoal? = null,
    val message: UiMessage? = null,
)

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

/** One goal as a progress row. [accounts] decide whether saving is paused (shared `isPaused`). */
fun SavingsGoal.rowModel(today: LocalDate, accounts: List<Account>?): BudgetRowModel {
    val d = display(today, accounts)
    return BudgetRowModel(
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
    )
}

/** Pure mapper: Budgets › Saving rows and the open sheets. */
fun goalsUiState(
    goals: Loadable<List<SavingsGoal>>,
    /** Null while the accounts aren't loaded (or failed): no goal is called paused on a guess. */
    connections: List<Connection>?,
    entries: Loadable<List<SavingsEntry>>,
    today: LocalDate,
    local: GoalsLocal = GoalsLocal(),
    plaid: PlaidLinkState = PlaidLinkState(),
    /** The open ledger's paging (older pages on the server). */
    paging: EntriesPaging = EntriesPaging(),
): GoalsUiState {
    val list = goals.value
    val accounts = connections?.flatMap { it.accounts }
    fun row(g: SavingsGoal) = GoalRow(g.id, g.rowModel(today, accounts))
    val history = entries.value.orEmpty().map { e ->
        val ed = e.display(today)
        HistoryRow(e.id, ed.title, ed.amountText, ed.dateText, ed.note, ed.added, ed.accessibilityText, pending = e.isPending)
    }
    val detailGoal = local.detailGoalId?.let { id -> list?.firstOrNull { it.id == id } }
    val detail = detailGoal?.let { g ->
        val d = g.display(today, accounts)
        val shown = if (local.showAllHistory) history else history.take(HISTORY_PREVIEW)
        GoalDetailState(
            goalId = g.id,
            name = g.name,
            savedText = d.savedText,
            ofText = d.ofText,
            progress = d.progress,
            progressLine = d.progressLine,
            reached = d.reached,
            completed = g.status == GoalStatus.Completed,
            paused = d.paused,
            accountText = g.accountId?.let { a -> accounts?.firstOrNull { it.id == a }?.displayName },
            canTakeOut = g.status.holdsMoney && g.saved.cents > 0,
            freesText = g.saved.takeIf { it.cents > 0 }?.formatShort(),
            accessibilityText = d.accessibilityText,
            barLabel = d.barLabel,
            barState = d.barState,
            increaseText = d.increaseText,
            canPause = g.canPause && !d.paused,
            savingPaused = d.savingPaused,
            history = shown,
            historyMore = if (shown.size < history.size && !paging.hasMore) history.size else 0,
            historyShowAll = !local.showAllHistory && paging.hasMore,
            historyLoading = entries.value == null && entries.error == null,
            historyError = if (entries.value == null) entries.error?.readMessage else null,
            historyHasMore = local.showAllHistory && paging.hasMore,
            historyLoadingMore = local.showAllHistory && paging.loadingMore,
            historyMoreError = if (local.showAllHistory) paging.error?.readMessage else null,
        )
    }
    val entry = detailGoal?.let { g ->
        local.entryId?.let { id -> history.firstOrNull { it.id == id } }?.let { r -> EntrySheetState(g.id, g.name, r.id, r) }
    }
    val editor = local.editor?.let { e ->
        val existing = e.goalId?.let { id -> list?.firstOrNull { it.id == id } }
        val preview = e.form.preview(today, existing, e.accountRequired)
        e.copy(
            accounts = editorAccountOptions(connections.orEmpty(), existing?.accountId),
            nextText = preview?.nextContribution(today)?.text,
            projectionText = preview?.projectionText(today),
            increasePreview = preview?.increaseText(today),
        )
    }
    // One sheet at a time: a sheet opened from the goal sheet replaces it until it closes.
    val overlay = editor != null || local.money != null || entry != null
    return GoalsUiState(
        rows = list.orEmpty().filter { it.status.holdsMoney }.map(::row),
        completed = list.orEmpty().filter { it.status == GoalStatus.Completed }.map(::row),
        loaded = list != null,
        error = if (list == null) goals.error?.readMessage else null,
        editor = editor,
        paycheckPicker = local.paycheckPicker?.takeIf { editor != null }?.copy(selected = editor?.form?.paycheck?.payer),
        detail = detail.takeIf { !overlay },
        entry = entry,
        money = local.money,
        showCompleted = local.showCompleted && detail == null && !overlay,
        confirmDelete = local.confirmDelete,
        linkPreparing = plaid.preparing != null,
        pendingPlaidLink = plaid.pending,
        message = local.message,
        plaidMessage = plaid.message,
    )
}

/** The goal as the form would save it (a new goal starts saving today; an edited one keeps its ledger), or null while invalid. */
private fun GoalForm.preview(today: LocalDate, existing: SavingsGoal?, accountRequired: Boolean): SavingsGoal? {
    val draft = validate(accountRequired).second ?: return null
    return existing?.edited(draft, today) ?: draft.newGoal(today, "preview")
}

/** Previews and snapshots: the sample goals (Couch saving, Summer trip reached). */
fun previewGoalsState(data: FakeQualitySpendData = FakeQualitySpendData(), local: GoalsLocal = GoalsLocal(), goals: List<SavingsGoal> = data.goals): GoalsUiState =
    goalsUiState(
        Loadable(goals),
        data.connections,
        local.detailGoalId?.let { Loadable(data.goalEntries[it].orEmpty()) } ?: Loadable(),
        data.today,
        local,
    )
