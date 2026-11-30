package com.qualityspend.app.feature.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.categories.messageUnlessName
import com.qualityspend.app.feature.categories.afterSaveError
import com.qualityspend.app.feature.categories.validate
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
import kotlinx.datetime.YearMonth

/**
 * Transaction detail / categorize (m-txn-detail). The review flow:
 * - tapping a category files it (and marks it reviewed) in one tap, then **auto-advances** to the
 *   next needs-review item in place (no navigation), so back still returns to where you came from;
 * - "Mark reviewed" keeps the current (suggested) category, then advances the same way;
 * - "Always categorize X as Y" rides along with either action (creates a merchant rule);
 * - every step is optimistic and offers Undo, which reopens that transaction.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TransactionDetailViewModel(
    savedStateHandle: SavedStateHandle,
    private val transactions: TransactionsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    private val rules: RulesRepository,
    private val budgets: BudgetsRepository,
    private val connections: ConnectionsRepository,
) : ViewModel() {

    private val currentId = MutableStateFlow(requireNotNull(savedStateHandle.get<String>("id")) { "TransactionDetailRoute.id" })
    private val local = MutableStateFlow(DetailLocal())
    private var noteJob: Job? = null

    private val txn = currentId.flatMapLatest { transactions.observe(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val budgetMonth = txn.map { it?.let { t -> YearMonth(t.date.year, t.date.month) } }
        .distinctUntilChanged()
        .flatMapLatest { m -> if (m == null) flowOf(Loadable<BudgetMonth>()) else budgets.month(m) }

    /** Recent transactions, to rank the inline categories by how often they're used. */
    private val recent = transactions.pager(TransactionFilter(pageSize = 100)).also { p -> viewModelScope.launch { p.refresh() } }
    private val usage = recent.state.map { categoryUsage(it.items) }.distinctUntilChanged()

    val state: StateFlow<TransactionDetailUiState> = combine(
        combine(txn, categories.categories, labels.labels, transactions.reviewQueue) { t, c, l, q -> Quad(t, c.value.orEmpty(), l.value.orEmpty(), q.count) },
        connections.connections,
        budgetMonth,
        local,
        usage,
    ) { q, conns, budget, l, u ->
        transactionDetailUiState(q.t, q.categories, q.labels, q.queueCount, conns.value.orEmpty().flatMap { it.accounts }, budget.value, l, u)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionDetailUiState(loading = true))

    private data class Quad(val t: Transaction?, val categories: List<com.qualityspend.shared.model.Category>, val labels: List<com.qualityspend.shared.model.Label>, val queueCount: Int)

    init {
        load()
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
    }

    private fun load() {
        local.update { it.copy(loadError = null) }
        viewModelScope.launch {
            val r = transactions.get(currentId.value)
            if (r is ApiResult.Err && txn.value == null) local.update { it.copy(loadError = r.error.readMessage) }
        }
    }

    fun onAction(action: TransactionDetailAction) {
        when (action) {
            is TransactionDetailAction.PickCategory -> {
                local.update { it.copy(categoryPickerOpen = false, newCategory = null) }
                pick(action.categoryId)
            }
            TransactionDetailAction.OpenCategoryPicker -> local.update { it.copy(categoryPickerOpen = true) }
            TransactionDetailAction.DismissCategoryPicker -> local.update { it.copy(categoryPickerOpen = false) }
            TransactionDetailAction.MarkReviewed -> markReviewed()
            is TransactionDetailAction.ToggleLabel -> toggleLabel(action.id)
            TransactionDetailAction.OpenNewLabel -> local.update { it.copy(newLabel = "") }
            is TransactionDetailAction.NewLabelText -> local.update { it.copy(newLabel = action.text) }
            TransactionDetailAction.SaveNewLabel -> saveNewLabel()
            TransactionDetailAction.DismissNewLabel -> local.update { it.copy(newLabel = null) }
            is TransactionDetailAction.NoteChanged -> noteChanged(action.text)
            TransactionDetailAction.SaveNote -> saveNote()
            is TransactionDetailAction.SetAlwaysRule -> local.update { it.copy(alwaysRule = action.on) }
            // Track-only by default here: name + one tap files it; a budget is one more tap (radio) away.
            TransactionDetailAction.OpenNewCategory -> local.update { it.copy(categoryPickerOpen = false, newCategory = CategoryForm(noBudget = true)) }
            is TransactionDetailAction.EditNewCategory -> local.update { it.copy(newCategory = action.form) }
            TransactionDetailAction.SaveNewCategory -> saveNewCategory()
            TransactionDetailAction.DismissNewCategory -> local.update { it.copy(newCategory = null) }
            TransactionDetailAction.Retry -> load()
            TransactionDetailAction.MessageShown -> local.update { it.copy(message = null) }
            is TransactionDetailAction.Undo -> (action.token as? UndoReview)?.let(::undo)
        }
    }

    // ---- Categorize / review ----

    private fun pick(categoryId: String?) {
        val t = txn.value ?: return
        saveNote()
        val rule = local.value.alwaysRule && categoryId != null
        val undo = UndoReview(t)
        if (!t.needsReview) {
            if (categoryId == t.categoryId) return
            viewModelScope.launch {
                val r = transactions.categorize(t.id, categoryId, markReviewed = false)
                val ruleOk = if (rule && r is ApiResult.Ok) rules.alwaysCategorize(t.merchant, categoryId!!) is ApiResult.Ok else false
                local.update { it.copy(alwaysRule = false, message = r.resultMessage(t, categoryId, ruleOk, undo)) }
            }
            return
        }
        val next = transactions.nextToReview(t.id)
        if (next != null) advanceTo(next)
        viewModelScope.launch {
            val r = transactions.categorize(t.id, categoryId, markReviewed = true)
            if (r is ApiResult.Err) reopen(t.id)
            val ruleOk = if (rule && r is ApiResult.Ok) rules.alwaysCategorize(t.merchant, categoryId!!) is ApiResult.Ok else false
            finishWith(r.resultMessage(t, categoryId, ruleOk, undo), lastOne = next == null && r is ApiResult.Ok)
        }
    }

    private fun markReviewed() {
        val t = txn.value ?: return
        if (!t.needsReview) return
        saveNote()
        val rule = local.value.alwaysRule && t.categoryId != null
        val next = transactions.nextToReview(t.id)
        if (next != null) advanceTo(next)
        viewModelScope.launch {
            val r = transactions.markReviewed(t.id)
            if (r is ApiResult.Err) reopen(t.id)
            val ruleOk = if (rule && r is ApiResult.Ok) rules.alwaysCategorize(t.merchant, t.categoryId!!) is ApiResult.Ok else false
            val msg = when (r) {
                is ApiResult.Err -> UiMessage.writeFailed(r.error)
                is ApiResult.Ok -> UiMessage(
                    UiText.res(if (ruleOk) R.string.detail_reviewed_rule else R.string.detail_reviewed, t.merchant),
                    undo = UndoReview(t),
                )
            }
            finishWith(msg, lastOne = next == null && r is ApiResult.Ok)
        }
    }

    /**
     * Posts the result. For the last item in the queue the screen closes with it ([DetailLocal.finished]);
     * Undo is dropped then, because this screen (and its ViewModel) is gone by the time it could be tapped.
     */
    private fun finishWith(message: UiMessage, lastOne: Boolean) {
        if (lastOne) {
            noteJob?.cancel()
            local.update { it.copy(message = message.copy(undo = null), finished = true) }
        } else {
            local.update { it.copy(message = message) }
        }
    }

    private fun ApiResult<Transaction>.resultMessage(t: Transaction, categoryId: String?, ruleOk: Boolean, undo: UndoReview): UiMessage = when (this) {
        is ApiResult.Err -> UiMessage.writeFailed(error)
        is ApiResult.Ok -> UiMessage(
            UiText.res(if (ruleOk) R.string.detail_filed_rule else R.string.detail_filed, t.merchant, categories.nameOf(categoryId)),
            undo = undo,
        )
    }

    /** Shows [next] in place (auto-advance). Resets per-item state. */
    private fun advanceTo(next: Transaction) {
        noteJob?.cancel()
        local.update { it.copy(noteDraft = null, alwaysRule = false, newCategory = null, newLabel = null, categoryPickerOpen = false) }
        currentId.value = next.id
    }

    private fun reopen(id: String) {
        local.update { it.copy(finished = false, noteDraft = null, alwaysRule = false) }
        currentId.value = id
    }

    private fun undo(u: UndoReview) {
        viewModelScope.launch {
            // Puts it back exactly (category, source/suggestion, review flag), so the suggestion and Confirm return.
            val r = transactions.restore(u.previous)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
            reopen(u.previous.id)
        }
    }

    // ---- Labels ----

    private fun toggleLabel(labelId: String) {
        val t = txn.value ?: return
        val ids = if (labelId in t.labelIds) t.labelIds - labelId else t.labelIds + labelId
        viewModelScope.launch {
            val r = transactions.setLabels(t.id, ids)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
        }
    }

    private fun saveNewLabel() {
        val name = local.value.newLabel?.trim().orEmpty()
        if (name.isEmpty()) return
        val t = txn.value ?: return
        local.update { it.copy(newLabel = null) }
        viewModelScope.launch {
            when (val r = labels.create(name)) {
                is ApiResult.Err -> local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
                is ApiResult.Ok -> {
                    val s = transactions.setLabels(t.id, (t.labelIds + r.value.id).distinct())
                    if (s is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(s.error)) }
                }
            }
        }
    }

    // ---- Note (saved 800 ms after typing stops, on Done, and before moving on) ----

    private fun noteChanged(text: String) {
        local.update { it.copy(noteDraft = text) }
        noteJob?.cancel()
        noteJob = viewModelScope.launch {
            delay(800)
            saveNote()
        }
    }

    private fun saveNote() {
        val t = txn.value ?: return
        val draft = local.value.noteDraft ?: return
        noteJob?.cancel()
        if (draft.trim() == t.note.orEmpty()) return
        viewModelScope.launch {
            val r = transactions.setNote(t.id, draft)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
        }
    }

    // ---- New category while categorizing (sheet; no navigation) ----

    private fun saveNewCategory() {
        val form = local.value.newCategory ?: return
        if (form.saving) return
        val (checked, input) = form.validate()
        local.update { it.copy(newCategory = checked) }
        input ?: return
        local.update { it.copy(newCategory = checked.copy(saving = true)) }
        viewModelScope.launch {
            when (val r = categories.create(input.name, input.monthlyBudget, input.rollover)) {
                is ApiResult.Err -> local.update {
                    it.copy(newCategory = it.newCategory?.afterSaveError(r.error, categories.allCategories.value.value.orEmpty()), message = r.error.messageUnlessName())
                }
                is ApiResult.Ok -> {
                    local.update { it.copy(newCategory = null) }
                    pick(r.value.id)
                }
            }
        }
    }
}
