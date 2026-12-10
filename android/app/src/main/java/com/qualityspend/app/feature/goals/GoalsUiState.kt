package com.qualityspend.app.feature.goals

import com.qualityspend.shared.repo.EntriesPaging
import androidx.compose.runtime.Immutable
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.core.plaid.PlaidLinkState
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.shared.display.GoalAccountOption
import com.qualityspend.shared.display.GoalDetailState
import com.qualityspend.shared.display.GoalRow
import com.qualityspend.shared.display.HistoryRow
import com.qualityspend.shared.display.activeGoalRows
import com.qualityspend.shared.display.completedGoalRows
import com.qualityspend.shared.display.detailState
import com.qualityspend.shared.display.historyRow
import com.qualityspend.shared.display.preview
import com.qualityspend.shared.display.editorAccountOptions
import com.qualityspend.shared.display.positiveAmountText
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.datetime.LocalDate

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
) {
    /** The keyboard's Done on the last field saves like the button only when this is true; otherwise it just hides the keyboard. */
    val canSave: Boolean get() = form.validate(accountRequired).second != null
}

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
    val amountLabel: String? get() = if (error != null) null else positiveAmountText(amountText)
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
    val detailGoal = local.detailGoalId?.let { id -> list?.firstOrNull { it.id == id } }
    val detail = detailGoal?.detailState(today, accounts, entries, local.showAllHistory, paging)
    val entry = detailGoal?.let { g ->
        local.entryId?.let { id -> entries.value?.firstOrNull { it.id == id } }?.historyRow(today)?.let { r -> EntrySheetState(g.id, g.name, r.id, r) }
    }
    val editor = local.editor?.let { e ->
        val existing = e.goalId?.let { id -> list?.firstOrNull { it.id == id } }
        val preview = e.form.input().preview(today, existing, e.accountRequired)
        e.copy(
            accounts = editorAccountOptions(connections.orEmpty(), existing?.accountId),
            nextText = preview?.nextText,
            projectionText = preview?.projectionText,
            increasePreview = preview?.increaseText,
        )
    }
    // One sheet at a time: a sheet opened from the goal sheet replaces it until it closes.
    val overlay = editor != null || local.money != null || entry != null
    return GoalsUiState(
        rows = activeGoalRows(list.orEmpty(), today, accounts),
        completed = completedGoalRows(list.orEmpty(), today, accounts),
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

/** Previews and snapshots: the sample goals (Couch saving, Summer trip reached). */
fun previewGoalsState(data: FakeQualitySpendData = FakeQualitySpendData(), local: GoalsLocal = GoalsLocal(), goals: List<SavingsGoal> = data.goals): GoalsUiState =
    goalsUiState(
        Loadable(goals),
        data.connections,
        local.detailGoalId?.let { Loadable(data.goalEntries[it].orEmpty()) } ?: Loadable(),
        data.today,
        local,
    )
