package com.qualityspend.app.feature.split

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryOption
import com.qualityspend.app.feature.categories.categoryOptions
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.detail.LabelToggle
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.splitAutoAmount
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One editable split line. [key] is stable across edits (list keys, focus). */
@Immutable
data class SplitLine(val key: Int, val categoryId: String?, val amountText: String, val categoryError: Boolean = false, val amountError: Boolean = false)

enum class BalanceKind { Allocated, Remaining, Over }

@Immutable
data class SplitLineModel(
    val key: Int,
    val number: Int,
    val categoryName: String?,
    val amountText: String,
    val categoryError: Boolean,
    val amountError: Boolean,
    val removable: Boolean,
)

@Immutable
data class SplitUiState(
    val merchant: String = "",
    val amount: String = "",
    val meta: String = "",
    val lines: List<SplitLineModel> = emptyList(),
    /** "Fully allocated", "$0.99 left to assign", "$1.00 over" (shared `splitBalance`). */
    val balanceText: String = "",
    val balance: BalanceKind = BalanceKind.Allocated,
    /** "$64.19" assigned so far (shown as "$64.19 of $64.19"). */
    val allocated: String = "",
    val labels: List<LabelToggle> = emptyList(),
    val wasSplit: Boolean = false,
    /** Index of the line whose category picker is open. */
    val pickerFor: Int? = null,
    val pickerOptions: List<CategoryOption> = emptyList(),
    /** Validation / SplitMismatch text shown with the balance. */
    val error: UiText? = null,
    val loading: Boolean = false,
    val loadError: String? = null,
    val saving: Boolean = false,
    val done: Boolean = false,
    val message: UiMessage? = null,
) {
    /** Save would go through: every line has a category and an amount, and they add up. The keyboard's Done uses it. */
    val canSave: Boolean
        get() = lines.isNotEmpty() && balance == BalanceKind.Allocated &&
            lines.all { it.categoryName != null && Money.parse(it.amountText)?.isNegative == false }
}

sealed interface SplitAction {
    data class PickFor(val index: Int) : SplitAction
    data class Pick(val categoryId: String) : SplitAction
    data object ClosePicker : SplitAction
    data class Amount(val index: Int, val text: String) : SplitAction
    data class RemoveLine(val index: Int) : SplitAction
    data object AddLine : SplitAction
    data class ToggleLabel(val id: String) : SplitAction
    data object Save : SplitAction
    data object RemoveSplit : SplitAction
    data object Retry : SplitAction
    data object MessageShown : SplitAction
}

/** Editor state kept by the VM (and built directly in previews). */
data class SplitDraft(
    val lines: List<SplitLine> = emptyList(),
    /** The line that absorbs the remainder until the person types in it (last line by default). */
    val autoKey: Int? = null,
    val pickerFor: Int? = null,
    val error: UiText? = null,
    val saving: Boolean = false,
    val done: Boolean = false,
    val loadError: String? = null,
    val message: UiMessage? = null,
    val nextKey: Int = 0,
) {
    companion object {
        /** Existing split → its lines; otherwise current category with the full amount + an empty line that fills in the rest. */
        fun from(t: Transaction): SplitDraft = if (t.isSplit) {
            SplitDraft(t.splits.mapIndexed { i, s -> SplitLine(i, s.categoryId, s.amount.toPlainString()) }, autoKey = null, nextKey = t.splits.size)
        } else {
            SplitDraft(
                listOf(SplitLine(0, t.categoryId, t.amount.toPlainString()), SplitLine(1, null, "0.00")),
                autoKey = 1,
                nextKey = 2,
            )
        }
    }
}

/** Pure mapper. */
fun splitUiState(t: Transaction?, categories: List<Category>, labels: List<Label>, accounts: List<Account>, draft: SplitDraft): SplitUiState {
    if (t == null) return SplitUiState(loading = draft.loadError == null, loadError = draft.loadError)
    val names = categories.associate { it.id to it.name }
    val amounts = draft.lines.map { Money.parse(it.amountText) ?: Money.ZERO }
    val bal = splitBalance(t.amount, amounts)
    return SplitUiState(
        merchant = t.merchant,
        amount = t.amount.format(),
        meta = listOfNotNull(Formatters.weekdayDate(t.date), accounts.firstOrNull { it.id == t.accountId }?.displayName).joinToString(" · "),
        lines = draft.lines.mapIndexed { i, l ->
            SplitLineModel(l.key, i + 1, l.categoryId?.let { names[it] }, l.amountText, l.categoryError, l.amountError, removable = true)
        },
        balanceText = bal.text,
        balance = when {
            bal.fullyAllocated -> BalanceKind.Allocated
            bal.remaining.isNegative -> BalanceKind.Over
            else -> BalanceKind.Remaining
        },
        allocated = bal.allocated.format(),
        labels = labels.map { LabelToggle(it.id, it.name, it.id in t.labelIds) },
        wasSplit = t.isSplit,
        pickerFor = draft.pickerFor,
        pickerOptions = draft.pickerFor?.let { idx -> categoryOptions(categories, selectedId = draft.lines.getOrNull(idx)?.categoryId) }.orEmpty(),
        error = draft.error,
        saving = draft.saving,
        done = draft.done,
        message = draft.message,
    )
}

/** Undo for removing a split; runs on its own because the screen (and this ViewModel) is gone by then. */
class UndoSplitRemoval(val restore: () -> Unit)

private val UndoScope = kotlinx.coroutines.MainScope()

/** Split (m-split): Target $64.19 → Household $38.20 / Kids & school $25.99, live balance, SplitMismatch. */
class SplitViewModel(
    savedStateHandle: SavedStateHandle,
    private val transactions: TransactionsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    connections: ConnectionsRepository,
) : ViewModel() {
    private val id: String = requireNotNull(savedStateHandle.get<String>("transactionId")) { "SplitRoute.transactionId" }
    private val draft = MutableStateFlow(SplitDraft())
    private val txn = transactions.observe(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<SplitUiState> = combine(txn, categories.categories, labels.labels, connections.connections, draft) { t, c, l, conn, d ->
        splitUiState(t, c.value.orEmpty(), l.value.orEmpty(), conn.value.orEmpty().flatMap { it.accounts }, d)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SplitUiState(loading = true))

    init {
        load()
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
    }

    private fun load() {
        draft.update { it.copy(loadError = null) }
        viewModelScope.launch {
            val r = transactions.get(id)
            if (r is ApiResult.Err && txn.value == null) draft.update { it.copy(loadError = r.error.readMessage) }
        }
        viewModelScope.launch {
            val t = txn.filterNotNull().first()
            if (draft.value.lines.isEmpty()) draft.update { SplitDraft.from(t).copy(message = it.message) }
        }
    }

    fun onAction(action: SplitAction) {
        when (action) {
            is SplitAction.PickFor -> draft.update { it.copy(pickerFor = action.index) }
            is SplitAction.Pick -> draft.update { d ->
                val idx = d.pickerFor ?: return@update d
                d.copy(pickerFor = null, error = null, lines = d.lines.mapIndexed { i, l -> if (i == idx) l.copy(categoryId = action.categoryId, categoryError = false) else l })
            }
            SplitAction.ClosePicker -> draft.update { it.copy(pickerFor = null) }
            is SplitAction.Amount -> editAmount(action.index, action.text)
            is SplitAction.RemoveLine -> removeLine(action.index)
            SplitAction.AddLine -> addLine()
            is SplitAction.ToggleLabel -> toggleLabel(action.id)
            SplitAction.Save -> save()
            SplitAction.RemoveSplit -> removeSplit()
            SplitAction.Retry -> load()
            SplitAction.MessageShown -> draft.update { it.copy(message = null) }
        }
    }

    private fun total(): Money = txn.value?.amount ?: Money.ZERO

    private fun editAmount(index: Int, text: String) = draft.update { d ->
        val key = d.lines.getOrNull(index)?.key ?: return@update d
        val lines = d.lines.mapIndexed { i, l -> if (i == index) l.copy(amountText = text, amountError = false) else l }
        // Typing in the auto line makes it manual.
        rebalance(d.copy(lines = lines, autoKey = d.autoKey.takeIf { it != key }, error = null))
    }

    /** The auto line takes whatever the other lines leave (never negative). */
    private fun rebalance(d: SplitDraft): SplitDraft {
        val autoKey = d.autoKey ?: return d
        if (d.lines.none { it.key == autoKey }) return d.copy(autoKey = null)
        val text = splitAutoAmount(total(), d.lines.filter { it.key != autoKey }.map { it.amount() }).toPlainString()
        return d.copy(lines = d.lines.map { if (it.key == autoKey) it.copy(amountText = text) else it })
    }

    private fun SplitLine.amount(): Money = Money.parse(amountText) ?: Money.ZERO

    private fun addLine() = draft.update { d ->
        val line = SplitLine(d.nextKey, null, splitAutoAmount(total(), d.lines.map { it.amount() }).toPlainString())
        d.copy(lines = d.lines + line, autoKey = line.key, nextKey = d.nextKey + 1, error = null)
    }

    private fun toggleLabel(labelId: String) {
        val t = txn.value ?: return
        val ids = if (labelId in t.labelIds) t.labelIds - labelId else t.labelIds + labelId
        viewModelScope.launch {
            val r = transactions.setLabels(t.id, ids)
            if (r is ApiResult.Err) draft.update { it.copy(message = UiMessage.writeFailed(r.error)) }
        }
    }

    private fun save() {
        val d = draft.value
        if (d.saving) return
        val checked = d.lines.map { l ->
            l.copy(categoryError = l.categoryId == null, amountError = Money.parse(l.amountText)?.takeIf { !it.isNegative } == null)
        }
        val error = when {
            checked.any { it.categoryError } -> UiText.res(R.string.split_error_category)
            checked.any { it.amountError } -> UiText.res(R.string.split_error_amount)
            else -> null
        }
        if (error != null) {
            draft.update { it.copy(lines = checked, error = error) }
            return
        }
        val splits = checked.map { Split(it.categoryId!!, Money.parse(it.amountText)!!) }
        draft.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            when (val r = transactions.setSplits(id, splits)) {
                is ApiResult.Ok -> {
                    val summary = splits.joinToString(" / ") { "${categories.nameOf(it.categoryId)} ${it.amount.format()}" }
                    draft.update { it.copy(saving = false, done = true, message = UiMessage(UiText.res(R.string.split_saved, summary))) }
                }
                is ApiResult.Err -> draft.update {
                    // SplitMismatch is a validation problem: show it by the balance, not just in a snackbar.
                    if (r.error is AppError.SplitMismatch) it.copy(saving = false, error = UiText.Plain(r.error.message))
                    else it.copy(saving = false, message = UiMessage.writeFailed(r.error))
                }
            }
        }
    }

    /** Removing one of the last two lines leaves nothing to split: same as "Remove split" (or just closes a new, unsaved split). */
    private fun removeLine(index: Int) {
        val d = draft.value
        if (d.lines.size > 2) {
            draft.update { it.copy(lines = it.lines.filterIndexed { i, _ -> i != index }, error = null).let(::rebalance) }
        } else if (txn.value?.isSplit == true) {
            removeSplit()
        } else {
            draft.update { it.copy(done = true) }
        }
    }

    private fun removeSplit() {
        val previous = txn.value
        draft.update { it.copy(saving = true) }
        viewModelScope.launch {
            when (val r = transactions.setSplits(id, emptyList())) {
                is ApiResult.Ok -> draft.update {
                    // The screen closes with this message, so Undo can't go through this ViewModel: the token restores by itself.
                    val undo = previous?.let { p -> UndoSplitRemoval { UndoScope.launch { transactions.restore(p) } } }
                    it.copy(saving = false, done = true, message = UiMessage(UiText.res(R.string.split_removed), undo = undo))
                }
                is ApiResult.Err -> draft.update { it.copy(saving = false, message = UiMessage.writeFailed(r.error)) }
            }
        }
    }
}
