package com.qualityspend.app.feature.goals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.display.GoalMoneyProblem
import com.qualityspend.shared.display.goalMoneyProblem
import com.qualityspend.shared.display.goalAccountOptions
import com.qualityspend.shared.display.plainShort
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.EntriesPaging
import com.qualityspend.shared.repo.GoalsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Savings goals on Budgets › Saving: the rows, the goal sheet (add / take out / mark complete / remove an
 * entry), the New / Edit goal sheet and Completed goals. Money is set aside on paper; monthly amounts
 * come from the server.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GoalsViewModel(
    private val goals: GoalsRepository,
    private val connections: ConnectionsRepository,
    private val clock: AppClock,
    /** "Link an account" when there's nowhere to save yet: the same flow as Overview and Accounts. */
    private val plaid: PlaidLinkController,
    /**
     * Budgets › Saving loads goals (and accounts) at once. Overview passes false: its Saving card comes with
     * `/v1/overview`, so goals and accounts load only when a goal's sheet opens.
     */
    private val loadOnStart: Boolean = true,
) : ViewModel() {
    private val local = MutableStateFlow(GoalsLocal())

    private val openGoal = local.map { it.detailGoalId }.distinctUntilChanged()
    private val entries = openGoal.flatMapLatest { id -> if (id == null) flowOf(Loadable()) else goals.entries(id) }
    private val paging = openGoal.flatMapLatest { id -> if (id == null) flowOf(EntriesPaging()) else goals.entriesPaging(id) }

    val state: StateFlow<GoalsUiState> = combine(
        combine(goals.goals, connections.connections, ::Pair),
        entries,
        local,
        plaid.state,
        paging,
    ) { (g, c), e, l, p, pg ->
        goalsUiState(g, c.value, e, clock.today(), l, p, pg)
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000),
        goalsUiState(goals.goals.value, connections.connections.value.value, Loadable(), clock.today()),
    )

    init {
        if (loadOnStart) loadGoalsAndAccounts()
        // A new goal with no account picked (there was none: "Link an account", or one shown again) picks
        // the account as soon as it's the only one, saving a tap.
        viewModelScope.launch {
            connections.connections.collect { c ->
                val only = goalAccountOptions(c.value.orEmpty()).singleOrNull()?.id ?: return@collect
                local.update { l ->
                    val e = l.editor
                    if (e != null && e.goalId == null && e.form.accountId == null) l.copy(editor = e.copy(form = e.form.copy(accountId = only, accountError = null))) else l
                }
            }
        }
    }

    /** Goals, and the accounts (for "paused", the account name) unless they're already loaded. */
    private fun loadGoalsAndAccounts() {
        viewModelScope.launch { goals.refresh() }
        if (connections.connections.value.value == null) viewModelScope.launch { connections.refresh() }
    }

    fun onAction(action: GoalsAction) {
        when (action) {
            GoalsAction.Retry -> viewModelScope.launch { goals.refresh() }
            GoalsAction.NewGoal -> {
                val only = goalAccountOptions(connections.connections.value.value.orEmpty()).singleOrNull()?.id
                local.update { it.copy(detailGoalId = null, editor = GoalEditorState(null, null, GoalForm(accountId = only))) }
            }
            is GoalsAction.Open -> {
                local.update { it.copy(detailGoalId = action.goalId, showAllHistory = false, showCompleted = false, fromCompleted = it.showCompleted) }
                // Opened from Overview's Saving card: the sheet needs the full goal list (and accounts) first.
                if (!loadOnStart && goals.goals.value.value == null) loadGoalsAndAccounts()
                viewModelScope.launch { goals.refreshEntries(action.goalId) }
            }
            GoalsAction.DismissDetail -> local.update { it.copy(detailGoalId = null, showCompleted = it.fromCompleted, fromCompleted = false) }
            GoalsAction.ShowAllHistory -> local.update { it.copy(showAllHistory = true) }
            GoalsAction.LoadMoreHistory -> local.value.detailGoalId?.let { id -> viewModelScope.launch { goals.loadMoreEntries(id) } }
            GoalsAction.Edit -> {
                val g = local.value.detailGoalId?.let(goals::goal) ?: return
                local.update { it.copy(editor = GoalEditorState(g.id, g.name, GoalForm.from(g), accountRequired = g.accountId != null)) }
            }
            is GoalsAction.EditForm -> local.update { l -> l.copy(editor = l.editor?.copy(form = action.form)) }
            GoalsAction.SaveGoal -> saveGoal()
            GoalsAction.DismissEditor -> local.update { it.copy(editor = null, paycheckPicker = null) }
            is GoalsAction.SetSchedule -> {
                val form = local.value.editor?.form ?: return
                local.update { l -> l.copy(editor = l.editor?.copy(form = form.copy(schedule = action.schedule, paycheckError = null, dayError = null))) }
                // Fewest taps: switching to paychecks with none picked goes straight to the list.
                if (action.schedule == GoalSchedule.Paycheck && form.paycheck == null) openPaycheckPicker()
            }
            GoalsAction.OpenPaycheckPicker, GoalsAction.RetryPaychecks -> openPaycheckPicker()
            is GoalsAction.PickPaycheck -> {
                val candidate = local.value.paycheckPicker?.candidates?.firstOrNull { it.payer == action.payer } ?: return
                local.update { l ->
                    val e = l.editor ?: return@update l.copy(paycheckPicker = null)
                    val every = e.form.everyText.trim().toIntOrNull()?.takeIf(GoalMath::isValidPaycheckEvery) ?: 1
                    l.copy(
                        editor = e.copy(form = e.form.copy(schedule = GoalSchedule.Paycheck, paycheck = candidate.schedule(every), paycheckError = null)),
                        paycheckPicker = null,
                    )
                }
            }
            // Closed without a payer: back to a day of the month, so the form isn't left on a schedule it can't save.
            GoalsAction.DismissPaycheckPicker -> local.update { l ->
                val e = l.editor
                val form = e?.form?.takeIf { it.schedule == GoalSchedule.Paycheck && it.paycheck == null }
                    ?.copy(schedule = GoalSchedule.DayOfMonth, paycheckError = null)
                l.copy(paycheckPicker = null, editor = if (form != null) e.copy(form = form) else e)
            }
            GoalsAction.AskDelete -> {
                val e = local.value.editor ?: return
                val id = e.goalId ?: return
                // From the goal's history (loaded when its sheet opened): purchases that count in budgets again.
                val paid = goals.entries(id).value.value.orEmpty().count { it.kind == EntryKind.Paid }
                local.update { it.copy(confirmDelete = ConfirmDeleteGoal(id, e.originalName.orEmpty(), paid)) }
            }
            GoalsAction.ConfirmDelete -> delete()
            GoalsAction.DismissDelete -> local.update { it.copy(confirmDelete = null) }
            GoalsAction.AddMoney, GoalsAction.TakeOut -> {
                val g = local.value.detailGoalId?.let(goals::goal) ?: return
                local.update {
                    it.copy(money = GoalMoneyState(g.id, g.name, action == GoalsAction.TakeOut, g.saved.formatShort(), g.saved.plainShort(), g.saved.formatShort()))
                }
            }
            is GoalsAction.MoneyAmount -> local.update { l -> l.copy(money = l.money?.copy(amountText = action.text, error = null)) }
            GoalsAction.TakeOutAll -> local.update { l -> l.copy(money = l.money?.let { it.copy(amountText = it.savedPlain, error = null) }) }
            is GoalsAction.MoneyNote -> local.update { l -> l.copy(money = l.money?.copy(note = action.text)) }
            GoalsAction.SaveMoney -> saveMoney()
            GoalsAction.DismissMoney -> local.update { it.copy(money = null) }
            GoalsAction.MarkComplete -> setStatus(GoalStatus.Completed)
            GoalsAction.TogglePause -> togglePause()
            GoalsAction.Reopen -> setStatus(GoalStatus.Active)
            is GoalsAction.OpenEntry -> local.update { it.copy(entryId = action.entryId) }
            GoalsAction.RemoveEntry -> removeEntry()
            GoalsAction.DismissEntry -> local.update { it.copy(entryId = null) }
            GoalsAction.ShowCompleted -> local.update { it.copy(showCompleted = true, detailGoalId = null) }
            GoalsAction.LinkAccount -> plaid.link()
            GoalsAction.PlaidLaunched -> plaid.launched()
            is GoalsAction.PlaidFinished -> plaid.finished(action.outcome)
            GoalsAction.DismissCompleted -> local.update { it.copy(showCompleted = false) }
            is GoalsAction.Undo -> undo(action.token)
            GoalsAction.MessageShown -> local.update { it.copy(message = null) }
            GoalsAction.PlaidMessageShown -> plaid.messageShown()
        }
    }

    private fun say(message: UiMessage) = local.update { it.copy(message = message) }

    /** Loads the account's repeating deposits into the picker (an account has to be picked first). */
    private fun openPaycheckPicker() {
        val form = local.value.editor?.form ?: return
        val accountId = form.accountId
        if (accountId == null) {
            local.update { l -> l.copy(editor = l.editor?.copy(form = form.copy(accountError = UiText.res(R.string.goal_error_account_first)))) }
            return
        }
        local.update { it.copy(paycheckPicker = PaycheckPickerState(loading = true)) }
        viewModelScope.launch {
            val r = goals.paycheckCandidates(accountId)
            local.update { l ->
                // Closed, or the account changed while loading: drop the answer.
                if (l.paycheckPicker == null || l.editor?.form?.accountId != accountId) return@update l
                l.copy(
                    paycheckPicker = when (r) {
                        is ApiResult.Ok -> PaycheckPickerState(loading = false, candidates = r.value)
                        is ApiResult.Err -> PaycheckPickerState(loading = false, error = r.error.readMessage)
                    },
                )
            }
        }
    }

    private fun saveGoal() {
        val editor = local.value.editor ?: return
        if (editor.form.saving) return
        val (checked, draft) = editor.form.validate(editor.accountRequired)
        if (draft == null) {
            local.update { it.copy(editor = editor.copy(form = checked)) }
            return
        }
        local.update { it.copy(editor = editor.copy(form = checked.copy(saving = true))) }
        viewModelScope.launch {
            val r = if (editor.goalId == null) goals.create(draft) else goals.update(editor.goalId, draft)
            when (r) {
                is ApiResult.Ok -> local.update {
                    it.copy(
                        editor = null,
                        message = UiMessage(UiText.res(if (editor.goalId == null) R.string.goal_created else R.string.goal_saved, r.value.name)),
                    )
                }
                is ApiResult.Err -> {
                    val (form, message) = checked.afterSaveError(r.error)
                    local.update { l -> l.copy(editor = l.editor?.copy(form = form), message = message ?: l.message) }
                }
            }
        }
    }

    private fun delete() {
        val c = local.value.confirmDelete ?: return
        local.update { it.copy(confirmDelete = null, editor = null, detailGoalId = null) }
        viewModelScope.launch {
            when (val r = goals.delete(c.goalId)) {
                is ApiResult.Ok -> say(UiMessage(UiText.res(R.string.goal_deleted_msg, c.name)))
                is ApiResult.Err -> say(UiMessage.writeFailed(r.error))
            }
        }
    }

    private fun saveMoney() {
        val m = local.value.money ?: return
        if (m.saving) return
        val amount = Money.parse(m.amountText)?.takeIf { it.cents > 0 }
        val g = goals.goal(m.goalId)
        val error = when (goalMoneyProblem(m.amountText, m.takeOut, g)) {
            GoalMoneyProblem.Missing -> UiText.res(R.string.goal_money_error)
            GoalMoneyProblem.TooLarge -> UiText.res(R.string.goal_error_too_large)
            GoalMoneyProblem.MoreThanSaved -> UiText.res(R.string.goal_money_too_much, g?.saved?.formatShort() ?: m.savedText)
            null -> null
        }
        if (error != null || amount == null) {
            local.update { it.copy(money = m.copy(error = error)) }
            return
        }
        // The goal updates at once (optimistic); the sheet stays until the server answers, so a failure keeps what was typed.
        local.update { it.copy(money = m.copy(saving = true)) }
        viewModelScope.launch {
            val r = if (m.takeOut) goals.takeOut(m.goalId, amount, m.note) else goals.addMoney(m.goalId, amount, m.note)
            when (r) {
                is ApiResult.Ok -> local.update {
                    it.copy(
                        money = null,
                        message = UiMessage(
                            UiText.res(if (m.takeOut) R.string.goal_taken_msg else R.string.goal_added_msg, amount.formatShort(), m.goalName),
                            undo = UndoAddEntry(m.goalId, r.value.id),
                        ),
                    )
                }
                is ApiResult.Err -> local.update { l -> l.copy(money = l.money?.copy(saving = false), message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    private fun setStatus(status: GoalStatus) {
        val id = local.value.detailGoalId ?: return
        val name = goals.goal(id)?.name ?: return
        if (status == GoalStatus.Completed) local.update { it.copy(detailGoalId = null) }
        viewModelScope.launch {
            when (val r = goals.setStatus(id, status)) {
                is ApiResult.Err -> say(UiMessage.writeFailed(r.error))
                is ApiResult.Ok -> say(
                    if (status == GoalStatus.Completed) UiMessage(UiText.res(R.string.goal_completed_msg, name), undo = UndoComplete(id))
                    else UiMessage(UiText.res(R.string.goal_reopened_msg, name)),
                )
            }
        }
    }

    /** "Pause saving" / "Resume saving" (resuming saves again from today); the snackbar offers Undo. */
    private fun togglePause() {
        val id = local.value.detailGoalId ?: return
        val g = goals.goal(id) ?: return
        val pause = !g.savingPaused
        viewModelScope.launch {
            when (val r = goals.setSavingPaused(id, pause)) {
                is ApiResult.Err -> say(UiMessage.writeFailed(r.error))
                is ApiResult.Ok -> say(
                    UiMessage(UiText.res(if (pause) R.string.goal_paused_msg else R.string.goal_resumed_msg, g.name), undo = UndoPause(id, !pause)),
                )
            }
        }
    }

    private fun removeEntry() {
        val goalId = local.value.detailGoalId ?: return
        val entryId = local.value.entryId ?: return
        val entry = goals.entries(goalId).value.value?.firstOrNull { it.id == entryId } ?: return
        val name = goals.goal(goalId)?.name ?: return
        local.update { it.copy(entryId = null) }
        viewModelScope.launch {
            when (val r = goals.removeEntry(goalId, entryId)) {
                is ApiResult.Ok -> say(UiMessage(UiText.res(R.string.goal_entry_removed, name), undo = UndoRemoveEntry(goalId, entry)))
                is ApiResult.Err -> say(UiMessage.writeFailed(r.error))
            }
        }
    }

    private fun undo(token: Any) {
        viewModelScope.launch {
            val r = when (token) {
                is UndoAddEntry -> goals.removeEntry(token.goalId, token.entryId)
                is UndoRemoveEntry -> goals.restoreEntry(token.goalId, token.entry)
                is UndoComplete -> goals.setStatus(token.goalId, GoalStatus.Active)
                is UndoPause -> goals.setSavingPaused(token.goalId, token.paused)
                else -> return@launch
            }
            if (r is ApiResult.Err) say(UiMessage.writeFailed(r.error))
        }
    }
}
