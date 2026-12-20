package com.qualityspend.app.feature.bills

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BILL_LABEL_MAX
import com.qualityspend.shared.display.BalanceInput
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.balanceInput
import com.qualityspend.shared.display.billAmountInput
import com.qualityspend.shared.display.billNameInput
import com.qualityspend.shared.display.suggestedLabelName
import com.qualityspend.shared.model.AddedBillCard
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.SessionRepository
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth

@OptIn(ExperimentalCoroutinesApi::class)
class BillsViewModel(
    private val bills: BillsRepository,
    private val labels: LabelsRepository,
    private val session: SessionRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val month = MutableStateFlow<YearMonth?>(null)
    private val local = MutableStateFlow(BillsLocal())

    /** Suggestions added here, by their pending id: the answer, or the one under way. */
    private val adds = mutableMapOf<String, Deferred<ApiResult<AddedBillCard>>>()
    private var chart: Job? = null

    val state: StateFlow<BillsUiState> = combine(
        month.filterNotNull().flatMapLatest { bills.month(it) },
        labels.labels,
        local,
        month,
        session.me,
    ) { b, l, loc, m, me -> billsUiState(b, l.value.orEmpty(), loc, m, clock.currentMonth(), me.value) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsUiState())

    init {
        // The walkthrough waits for it.
        if (session.me.value.value == null) viewModelScope.launch { session.refreshMe() }
    }

    /** The month Budgets shows (its month switcher drives Bills too). */
    fun setMonth(m: YearMonth) {
        if (month.value == m) return
        month.value = m
        local.update { it.copy(sheet = null, over = null, balanceDraft = null, balanceError = false) }
        viewModelScope.launch { bills.refresh(m) }
    }

    fun onAction(action: BillsAction) {
        when (action) {
            is BillsAction.Open -> card(action.typeId)?.let(::open)
            BillsAction.DismissSheet -> local.update { it.copy(sheet = null, over = null) }
            BillsAction.DismissOver -> local.update { l ->
                val toPicker = (l.over as? BillsOver.NewLabel)?.fromPicker == true
                l.copy(over = if (toPicker) BillsOver.LabelPicker else null)
            }
            is BillsAction.SelectBar -> sheet { it.copy(selected = action.index) }
            BillsAction.Retry -> month.value?.let { m -> viewModelScope.launch { bills.refresh(m) } }
            BillsAction.MessageShown -> local.update { it.copy(message = null) }
            is BillsAction.Undo -> undo(action.token)

            is BillsAction.AddSuggestion -> addSuggestion(action.key)
            is BillsAction.HideSuggestion -> hide(action.key)
            BillsAction.HideAllSuggestions -> hide(null)
            BillsAction.ShowSuggestions -> {
                local.update { it.copy(over = null) }
                viewModelScope.launch { bills.restoreSuggestions(null).orSay() }
            }

            is BillsAction.OpenAdd -> month.value?.let { m -> over(BillsOver.Add(action.kind, m)) }
            is BillsAction.EditAddName -> over<BillsOver.Add> { it.copy(name = action.text, nameError = null) }
            is BillsAction.EditAddAmount -> over<BillsOver.Add> { it.copy(amount = action.text, amountError = false) }
            BillsAction.SaveAdd -> saveAdd()

            BillsAction.OpenLabelPicker -> {
                over(BillsOver.LabelPicker)
                viewModelScope.launch { labels.refresh() }
            }
            is BillsAction.PickLabel -> saveLabel(LabelSave.Saving) { id, m -> bills.setLabel(id, action.labelId, m) }
            is BillsAction.CreateLabel -> createLabel(action.name)
            BillsAction.OpenNewLabel -> local.update { l ->
                if (l.sheet == null || l.sheet.labelSave != null) l
                else l.copy(over = BillsOver.NewLabel(suggestedLabelName(state.value.sheet?.name ?: l.sheet.name), fromPicker = l.over == BillsOver.LabelPicker))
            }
            is BillsAction.EditNewLabel -> over<BillsOver.NewLabel> { it.copy(text = action.text.take(BILL_LABEL_MAX)) }
            BillsAction.SaveNewLabel -> (local.value.over as? BillsOver.NewLabel)?.text?.trim()?.takeIf { it.isNotEmpty() }?.let(::createLabel)

            BillsAction.OpenRename -> state.value.sheet?.let { over(BillsOver.Rename(it.typeId, it.name, text = it.name)) }
            is BillsAction.EditRename -> over<BillsOver.Rename> { it.copy(text = action.text, error = null) }
            BillsAction.SaveRename -> saveRename()
            BillsAction.RemoveCard -> removeCard()

            is BillsAction.OpenHint -> over(BillsOver.Hint(action.about))
            BillsAction.OpenGuide -> over(BillsOver.Guide)
            BillsAction.CloseGuide -> closeGuide()

            is BillsAction.EditAmount -> sheet { it.copy(amountText = action.text, amountError = false) }
            BillsAction.SaveAmount -> saveAmount()
            BillsAction.RemoveAmount -> removeAmount()
            is BillsAction.EditBalance -> local.update { it.copy(balanceDraft = action.text, balanceError = false) }
            BillsAction.SaveBalance -> saveBalance()
            BillsAction.ToggleLock -> month.value?.let { m ->
                local.update { l -> l.copy(unlocked = if (m in l.unlocked) l.unlocked - m else l.unlocked + m, balanceDraft = null, balanceError = false) }
            }
        }
    }

    // ---------- Sheets and messages

    private fun card(typeId: String): BillCard? = month.value?.let { m -> bills.month(m).value.value?.cards?.firstOrNull { it.typeId == typeId } }

    /** Changes the open card's sheet; with a [typeId], only while it's that card's. */
    private fun sheet(typeId: String? = null, change: (BillSheetState) -> BillSheetState?) = local.update { l ->
        val s = l.sheet?.takeIf { typeId == null || it.typeId == typeId } ?: return@update l
        l.copy(sheet = change(s))
    }

    private fun over(o: BillsOver) = local.update { it.copy(over = o) }

    private inline fun <reified T : BillsOver> over(crossinline change: (T) -> BillsOver?) =
        local.update { l -> (l.over as? T)?.let { l.copy(over = change(it)) } ?: l }

    private fun say(text: String, undo: Any? = null) = local.update { it.copy(message = UiMessage(UiText.Plain(text), undo)) }
    private fun sayFailed(error: AppError) = local.update { it.copy(message = UiMessage.writeFailed(error)) }

    /** The result's value, or null after saying what went wrong. [typeId]: a card whose failed add says it itself. */
    private suspend fun <T> ApiResult<T>.orSay(typeId: String? = null): T? = when (this) {
        is ApiResult.Ok -> value
        is ApiResult.Err -> null.also { if (adds[typeId]?.await() !is ApiResult.Err) sayFailed(error) }
    }

    /** The saved card's id: a write that waited for its card's add started with the pending one. */
    private suspend fun savedId(typeId: String): String = (adds[typeId]?.await() as? ApiResult.Ok)?.value?.typeId ?: typeId

    // ---------- Adding

    /** The card shows and its sheet opens at once; a label picked before the server answers waits for it. */
    private fun addSuggestion(key: String) {
        val m = month.value ?: return
        // Gone already: a second tap.
        val name = bills.month(m).value.value?.suggestions?.firstOrNull { it.key == key }?.name ?: return
        val new = bills.newCard(m, BillKind.Bill, name, suggestionKey = key)
        val pending = BillCard(new.pendingId, name, BillKind.Bill, amount = null, payee = null, paid = false, fromLabel = false, labelId = null, labelName = null)
        openSetup(pending, m, BillAddResult.New)
        viewModelScope.launch { labels.refresh() }
        val add = viewModelScope.async {
            bills.add(new).also { r ->
                when (r) {
                    is ApiResult.Ok -> added(new.pendingId, r.value)
                    is ApiResult.Err -> {
                        sheet(new.pendingId) { null }
                        if (local.value.sheet == null) local.update { if (it.over.isAboutCard) it.copy(over = null) else it }
                        sayFailed(r.error)
                    }
                }
            }
        }
        adds[new.pendingId] = add
    }

    private val BillsOver?.isLabelSheet get() = this == BillsOver.LabelPicker || this is BillsOver.NewLabel
    private val BillsOver?.isAboutCard get() = isLabelSheet || this is BillsOver.Rename

    /** The open sheet of the [pendingId] card goes on with the saved one. */
    private fun added(pendingId: String, a: AddedBillCard) {
        val saved = a.month.cards.firstOrNull { it.typeId == a.typeId } ?: return
        val s = local.value.sheet?.takeIf { it.typeId == pendingId } ?: return
        local.update { l -> l.copy(over = (l.over as? BillsOver.Rename)?.takeIf { it.typeId == pendingId }?.copy(typeId = a.typeId) ?: l.over) }
        when {
            // An old import that still has its label has nothing to set up.
            s.setup != null && s.labelSave == null && saved.labelId != null -> open(saved)
            else -> {
                sheet(pendingId) { it.copy(card = saved, setup = it.setup?.let { a.result }) }
                if (s.setup == null) loadChart(a.typeId)
            }
        }
    }

    private fun openSetup(card: BillCard, m: YearMonth, result: BillAddResult) =
        local.update { it.copy(sheet = BillSheetState(card, m, setup = result, loading = false), over = null) }

    private fun saveAdd() {
        val form = (local.value.over as? BillsOver.Add)?.takeIf { !it.saving } ?: return
        val withholding = form.kind == BillKind.Withholding
        val name = billNameInput(form.name)
        val amount = if (withholding) billAmountInput(form.amount) else null
        val amountError = withholding && amount == null
        if (name == null || amountError) {
            return over<BillsOver.Add> { it.copy(nameError = if (name == null) FieldProblem.BadName else null, amountError = amountError) }
        }
        over<BillsOver.Add> { it.copy(saving = true) }
        viewModelScope.launch {
            val r = bills.add(bills.newCard(form.month, form.kind, name, amount))
            // Closed, or another month, meanwhile: the card is just there.
            val open = (local.value.over as? BillsOver.Add)?.let { it.saving && it.kind == form.kind && it.month == form.month } == true
            when (r) {
                is ApiResult.Ok -> if (open) {
                    local.update { it.copy(over = null) }
                    val saved = r.value.month.cards.firstOrNull { it.typeId == r.value.typeId }
                    if (!withholding && saved != null) {
                        if (saved.labelId != null) open(saved) else openSetup(saved, form.month, r.value.result)
                        labels.refresh()
                    }
                }
                is ApiResult.Err -> {
                    val problem = r.error.nameProblem().takeIf { open }
                    if (open) over<BillsOver.Add> { it.copy(saving = false, nameError = problem) }
                    if (problem == null) sayFailed(r.error)
                }
            }
        }
    }

    /** The server's words about a typed name, to show under the field; null when the error isn't about it. */
    private fun AppError.nameProblem(): FieldProblem? = when (this) {
        is AppError.DuplicateName -> FieldProblem.Server(message)
        is AppError.Validation -> if (field == "name") FieldProblem.Server(message) else null
        else -> null
    }

    // ---------- Suggestions

    private fun hide(key: String?) {
        val m = month.value ?: return
        val shown = bills.month(m).value.value?.suggestions.orEmpty()
        if (shown.none { key == null || it.key == key }) return
        viewModelScope.launch { bills.hideSuggestions(m, key).orSay()?.let { say(BillsText.suggestionsHidden(it), undo = it) } }
    }

    private fun undo(token: Any) {
        viewModelScope.launch {
            when (token) {
                is HiddenBillSuggestions -> bills.restoreSuggestions(token).orSay()
                is BillRemoval -> bills.undoRemove(token).orSay()
            }
        }
    }

    // ---------- The open card

    private fun open(card: BillCard) {
        val m = month.value ?: return
        local.update { it.copy(sheet = BillSheetState(card, m), over = null) }
        // Just added, no answer yet: its chart loads once it's saved.
        if (!card.pending) loadChart(card.typeId)
    }

    /** The open card's 12 months; again after its name or label changed, as both decide what the chart shows. */
    private fun loadChart(typeId: String) {
        val m = month.value ?: return
        chart?.cancel()
        chart = viewModelScope.launch {
            val r = bills.history(typeId, m)
            sheet(typeId) { s ->
                when (r) {
                    is ApiResult.Ok -> s.withHistory(r.value)
                    is ApiResult.Err -> s.copy(loading = false, error = r.error.readMessage)
                }
            }
        }
    }

    private fun createLabel(name: String) = saveLabel(LabelSave.Creating) { id, m -> bills.createLabel(id, name, m) }

    /**
     * Saves the open card's label. Right after Add that closes its sheet; from the label list it goes back to the card. A
     * failure leaves everything open to try again (the list has refetched, if the label was taken meanwhile).
     */
    private fun saveLabel(how: LabelSave, call: suspend (typeId: String, month: YearMonth) -> ApiResult<BillCard>) {
        val m = month.value ?: return
        val s = local.value.sheet?.takeIf { it.labelSave == null } ?: return
        sheet { it.copy(labelSave = how) }
        viewModelScope.launch {
            val saved = call(s.typeId, m).orSay(s.typeId)
            val id = savedId(s.typeId)
            if (saved == null) return@launch sheet(id) { it.copy(labelSave = null) }
            local.value.sheet?.takeIf { it.typeId == id }?.let { open ->
                // As it's open now: the card may have been opened again meanwhile, maybe in another month.
                val done = open.setup != null
                local.update { l -> l.copy(sheet = if (done) null else l.sheet?.copy(labelSave = null), over = l.over?.takeUnless { it.isLabelSheet }) }
                if (!done) loadChart(id)
            }
            BillsText.labelSaved(saved, justAdded = s.setup != null, created = how == LabelSave.Creating)?.let { say(it) }
        }
    }

    private fun saveRename() {
        val m = month.value ?: return
        val form = (local.value.over as? BillsOver.Rename)?.takeIf { !it.saving } ?: return
        val name = billNameInput(form.text) ?: return over<BillsOver.Rename> { it.copy(error = FieldProblem.BadName) }
        if (name == form.cardName) return local.update { it.copy(over = null) }
        over<BillsOver.Rename> { it.copy(saving = true) }
        viewModelScope.launch {
            val r = bills.rename(form.typeId, name, m)
            val id = savedId(form.typeId)
            val problem = (r as? ApiResult.Err)?.error?.nameProblem()
            if (r is ApiResult.Ok || problem == null) r.orSay(form.typeId)
            over<BillsOver.Rename> { o -> if (o.typeId != id) o else if (r is ApiResult.Ok) null else o.copy(saving = false, error = problem) }
            if (r is ApiResult.Ok && local.value.sheet?.typeId == id) loadChart(id)
        }
    }

    private fun removeCard() {
        val m = month.value ?: return
        val s = state.value.sheet?.takeIf { it.actions.remove } ?: return
        local.update { it.copy(sheet = null, over = null) }
        viewModelScope.launch { bills.remove(s.typeId, m).orSay(s.typeId)?.let { r -> say(BillsText.removed(r), undo = r.takeIf { it.canUndo }) } }
    }

    // ---------- Walkthrough

    /** Opened by itself it's now seen, however it was left. From the hint it was seen before, so there's nothing to save. */
    private fun closeGuide() {
        local.update { it.copy(over = null) }
        if (session.me.value.value?.seenGuides?.contains(Me.GUIDE_BILLS) == false) viewModelScope.launch { bills.markWalkthroughSeen() }
    }

    // ---------- Amounts

    /** Saves the open card's amount for this month (withholding carries to the next month; a bill holds until it posts). */
    private fun saveAmount() {
        val m = month.value ?: return
        val s = state.value.sheet?.takeIf { it.editable && !it.saving } ?: return
        // $0 is allowed (nothing held back this month); negative or too large isn't.
        val amount = billAmountInput(s.amountText) ?: return sheet { it.copy(amountError = true) }
        sheet { it.copy(saving = true) }
        viewModelScope.launch {
            val saved = bills.setAmount(s.typeId, m, amount).orSay()
            sheet(s.typeId) { if (saved != null) null else it.copy(saving = false) }
        }
    }

    /** Removes this month's typed bill amount and closes the sheet; the card shows "—" again. */
    private fun removeAmount() {
        val m = month.value ?: return
        val s = state.value.sheet?.takeIf { it.editable && it.typed } ?: return
        sheet { it.copy(removing = true) }
        viewModelScope.launch {
            val saved = bills.removeAmount(s.typeId, m).orSay()
            sheet(s.typeId) { if (saved != null) null else it.copy(removing = false) }
        }
    }

    /** Saves "Balance before" (blank clears it). Unchanged text saves nothing. */
    private fun saveBalance() {
        val m = month.value ?: return
        val draft = local.value.balanceDraft ?: return
        val amount = when (val input = bills.month(m).value.value.balanceInput(draft)) {
            BalanceInput.Invalid -> return local.update { it.copy(balanceError = true) }
            BalanceInput.Unchanged -> return local.update { it.copy(balanceDraft = null) }
            is BalanceInput.Save -> input.amount
        }
        viewModelScope.launch {
            if (bills.setBalanceBefore(m, amount).orSay() != null) local.update { it.copy(balanceDraft = null) }
        }
    }
}
