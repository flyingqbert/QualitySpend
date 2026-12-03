package com.qualityspend.app.feature.bills

import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.display.plainShort
import com.qualityspend.shared.display.formatSigned
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.accessibilityText
import com.qualityspend.shared.display.amountText
import com.qualityspend.shared.display.caption
import com.qualityspend.shared.display.payeeChanges
import com.qualityspend.shared.display.stats
import com.qualityspend.shared.display.BillHistoryStats
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.repo.LabelsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** One bill card, ready to draw. [amount] "$169.02", "$0.00" or "—"; [quiet]: $0 or nothing (muted). */
@Immutable
data class BillCardModel(
    val typeId: String,
    val name: String,
    val amount: String,
    val quiet: Boolean,
    /** "AT&T" (null when it's just the card's own name). */
    val payee: String?,
    val paid: Boolean,
    val accessibilityText: String,
)

/** The bar chart sheet for one card. */
@Immutable
data class BillSheetState(
    val typeId: String,
    val name: String,
    /** "Now: AT&T" */
    val payee: String?,
    val labelName: String?,
    val points: List<BillPoint> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** The bar tapped (index into [points]); the last month at first. */
    val selected: Int = 11,
    val stats: BillHistoryStats = BillHistoryStats("—", "—", "—"),
    /** Index of the month the payee changed in to "Verizon → AT&T". */
    val changes: Map<Int, String> = emptyMap(),
    /** Withholding: set by hand here ("Amount for November 2026"), and it carries to the next month; no label. */
    val withholding: Boolean = false,
    /** "November 2026" */
    val monthTitle: String = "",
    /** What's typed in the amount field ("835.19"). */
    val amountText: String = "",
    val amountError: Boolean = false,
    val saving: Boolean = false,
    /** A locked past month: the amount can't be changed here (the chart still shows). */
    val locked: Boolean = false,
    /** A bill whose labeled transaction has posted: the card shows its amount, which can't be typed over. */
    val posted: Boolean = false,
    /** A bill amount typed in this month: it can be removed (the card shows "—" again). */
    val typed: Boolean = false,
    val removing: Boolean = false,
) {
    /** The amount field: withholding, or a bill being paid until its transaction posts (never in a locked month). */
    val editable: Boolean get() = !locked && !posted
    val caption: String? get() = points.getOrNull(selected)?.caption()
}

/** Picking the label tied to a card. */
@Immutable
data class LabelPickerState(val typeId: String, val cardName: String, val currentId: String?, val labels: List<Label>)

@Immutable
data class BillsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val bills: List<BillCardModel> = emptyList(),
    val withholding: List<BillCardModel> = emptyList(),
    /** "$3,584.79" */
    val billsTotal: String = "",
    val withholdingTotal: String = "",
    /** The month's math (only with a balance from the sheet). */
    val balanceBefore: String? = null,
    val left: String? = null,
    val leftNegative: Boolean = false,
    val sheet: BillSheetState? = null,
    val labelPicker: LabelPickerState? = null,
    val message: UiMessage? = null,
    /** The "Balance before" field ("5005.75"; empty when the month has none). */
    val balanceText: String = "",
    val balanceError: Boolean = false,
    /** A past month: it has a lock, locked until tapped open. */
    val lockable: Boolean = false,
    /** Locked: no "Balance before" field and no withholding amount field. */
    val locked: Boolean = false,
    /** "November 2026" (the lock's TalkBack label). */
    val monthTitle: String = "",
) {
    val empty: Boolean get() = !loading && error == null && bills.isEmpty() && withholding.isEmpty()
}

sealed interface BillsAction {
    data class Open(val typeId: String) : BillsAction
    data object DismissSheet : BillsAction
    data class SelectBar(val index: Int) : BillsAction
    data object OpenLabelPicker : BillsAction
    data object DismissLabelPicker : BillsAction
    /** Null: no label. */
    data class PickLabel(val labelId: String?) : BillsAction
    data object Retry : BillsAction
    data object MessageShown : BillsAction
    /** The withholding amount field in the sheet. */
    data class EditAmount(val text: String) : BillsAction
    data object SaveAmount : BillsAction
    /** Removes the bill amount typed in for this month. */
    data object RemoveAmount : BillsAction
    /** The "Balance before" field (saved on Done or when it loses focus). */
    data class EditBalance(val text: String) : BillsAction
    data object SaveBalance : BillsAction
    /** A past month's lock: unlock it for changes, or lock it again. */
    data object ToggleLock : BillsAction
}

private data class BillsLocal(
    val sheet: BillSheetState? = null,
    val picker: Boolean = false,
    val message: UiMessage? = null,
    /** Typed but not saved; null shows the month's saved balance. */
    val balanceDraft: String? = null,
    val balanceError: Boolean = false,
    /** Past months unlocked by hand (they lock again next time Bills opens). */
    val unlocked: Set<YearMonth> = emptySet(),
)

fun BillCard.model() = BillCardModel(
    typeId, name, amountText, quiet = amount == null || amount!!.cents == 0L,
    payee = subtitle, paid = paid && amount != null && kind == com.qualityspend.shared.model.BillKind.Bill, accessibilityText = accessibilityText,
)

/** Pure mapper: one month of Bills, the open sheet, the label picker. */
fun billsUiState(
    source: Loadable<BillMonth>,
    labels: List<Label>,
    sheet: BillSheetState?,
    picker: Boolean,
    message: UiMessage? = null,
    balanceDraft: String? = null,
    balanceError: Boolean = false,
    lockable: Boolean = false,
    locked: Boolean = false,
): BillsUiState {
    val m = source.value
    val openCard = sheet?.let { s -> m?.cards?.firstOrNull { it.typeId == s.typeId } }
    return BillsUiState(
        loading = m == null && source.error == null,
        error = if (m == null) source.error?.readMessage else null,
        bills = m?.bills.orEmpty().map { it.model() },
        withholding = m?.withholding.orEmpty().map { it.model() },
        billsTotal = m?.billsTotal?.format().orEmpty(),
        withholdingTotal = m?.withholdingTotal?.format().orEmpty(),
        balanceBefore = m?.balanceBefore?.format(),
        left = m?.left?.formatSigned(),
        leftNegative = (m?.left?.cents ?: 0) < 0,
        // The sheet follows the card (a new label shows at once).
        sheet = sheet?.copy(
            labelName = if (openCard != null) openCard.labelName else sheet.labelName,
            posted = openCard?.fromLabel ?: sheet.posted,
            typed = openCard?.manual ?: sheet.typed,
            locked = locked,
        ),
        labelPicker = if (picker && openCard != null) LabelPickerState(openCard.typeId, openCard.name, openCard.labelId, labels) else null,
        message = message,
        balanceText = balanceDraft ?: m?.balanceBefore?.plainShort().orEmpty(),
        balanceError = balanceError,
        lockable = lockable,
        locked = locked,
        monthTitle = m?.month?.let { com.qualityspend.shared.display.Formatters.monthTitle(it) }.orEmpty(),
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class BillsViewModel(
    private val bills: BillsRepository,
    private val labels: LabelsRepository,
    private val clock: AppClock,
) : ViewModel() {
    private val month = MutableStateFlow<YearMonth?>(null)
    private val local = MutableStateFlow(BillsLocal())

    val state: StateFlow<BillsUiState> = combine(
        month.filterNotNull().flatMapLatest { bills.month(it) },
        labels.labels,
        local,
        month,
    ) { b, l, loc, m ->
        // Months before this one are locked until tapped open.
        val past = m != null && m < clock.currentMonth()
        billsUiState(b, l.value.orEmpty(), loc.sheet, loc.picker, loc.message, loc.balanceDraft, loc.balanceError, lockable = past, locked = past && m !in loc.unlocked)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsUiState())

    /** The month Budgets shows (its month switcher drives Bills too). */
    fun setMonth(m: YearMonth) {
        if (month.value == m) return
        month.value = m
        local.update { it.copy(sheet = null, picker = false, balanceDraft = null, balanceError = false) }
        viewModelScope.launch { bills.refresh(m) }
    }

    fun onAction(action: BillsAction) {
        when (action) {
            is BillsAction.Open -> open(action.typeId)
            BillsAction.DismissSheet -> local.update { it.copy(sheet = null, picker = false) }
            is BillsAction.SelectBar -> local.update { l -> l.copy(sheet = l.sheet?.copy(selected = action.index)) }
            BillsAction.OpenLabelPicker -> {
                local.update { it.copy(picker = true) }
                viewModelScope.launch { labels.refresh() }
            }
            BillsAction.DismissLabelPicker -> local.update { it.copy(picker = false) }
            is BillsAction.PickLabel -> pickLabel(action.labelId)
            BillsAction.Retry -> month.value?.let { m -> viewModelScope.launch { bills.refresh(m) } }
            BillsAction.MessageShown -> local.update { it.copy(message = null) }
            is BillsAction.EditAmount -> local.update { l -> l.copy(sheet = l.sheet?.copy(amountText = action.text, amountError = false)) }
            BillsAction.SaveAmount -> saveAmount()
            BillsAction.RemoveAmount -> removeAmount()
            is BillsAction.EditBalance -> local.update { it.copy(balanceDraft = action.text, balanceError = false) }
            BillsAction.SaveBalance -> saveBalance()
            BillsAction.ToggleLock -> month.value?.let { m ->
                local.update { l -> l.copy(unlocked = if (m in l.unlocked) l.unlocked - m else l.unlocked + m, balanceDraft = null, balanceError = false) }
            }
        }
    }

    /** Saves the open card's amount for this month (withholding carries to the next month; a bill holds until it posts). */
    private fun saveAmount() {
        val m = month.value ?: return
        val s = state.value.sheet?.takeIf { it.editable } ?: return
        // $0 is allowed (nothing held back this month); negative or too large isn't.
        val amount = Money.parse(s.amountText)?.takeIf { it.cents == 0L || GoalMath.isValidAmount(it) }
        if (amount == null) {
            local.update { l -> l.copy(sheet = l.sheet?.copy(amountError = true)) }
            return
        }
        local.update { l -> l.copy(sheet = l.sheet?.copy(saving = true)) }
        viewModelScope.launch {
            when (val r = bills.setAmount(s.typeId, m, amount)) {
                is ApiResult.Ok -> local.update { it.copy(sheet = null) }
                is ApiResult.Err -> local.update { l -> l.copy(sheet = l.sheet?.copy(saving = false), message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    /** Removes this month's typed bill amount and closes the sheet; the card shows "—" again. */
    private fun removeAmount() {
        val m = month.value ?: return
        val s = state.value.sheet?.takeIf { it.editable && it.typed } ?: return
        local.update { l -> l.copy(sheet = l.sheet?.copy(removing = true)) }
        viewModelScope.launch {
            when (val r = bills.removeAmount(s.typeId, m)) {
                is ApiResult.Ok -> local.update { it.copy(sheet = null) }
                is ApiResult.Err -> local.update { l -> l.copy(sheet = l.sheet?.copy(removing = false), message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    /** Saves "Balance before" (blank clears it). Unchanged text saves nothing. */
    private fun saveBalance() {
        val m = month.value ?: return
        val draft = local.value.balanceDraft ?: return
        val saved = bills.month(m).value.value?.balanceBefore
        val amount = if (draft.isBlank()) null else Money.parse(draft)
        if (draft.isNotBlank() && (amount == null || !GoalMath.isValidAmount(amount.abs))) {
            local.update { it.copy(balanceError = true) }
            return
        }
        if (amount == saved) {
            local.update { it.copy(balanceDraft = null) }
            return
        }
        viewModelScope.launch {
            when (val r = bills.setBalanceBefore(m, amount)) {
                is ApiResult.Ok -> local.update { it.copy(balanceDraft = null) }
                is ApiResult.Err -> local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    private fun open(typeId: String) {
        val m = month.value ?: return
        val card = bills.month(m).value.value?.cards?.firstOrNull { it.typeId == typeId } ?: return
        val withholding = card.kind == com.qualityspend.shared.model.BillKind.Withholding
        local.update {
            it.copy(
                sheet = BillSheetState(
                    typeId, card.name, card.payee, card.labelName,
                    withholding = withholding,
                    monthTitle = com.qualityspend.shared.display.Formatters.monthTitle(m),
                    amountText = card.amount?.takeIf { !card.fromLabel }?.plainShort().orEmpty(),
                    posted = card.fromLabel,
                    typed = card.manual,
                ),
            )
        }
        viewModelScope.launch {
            val r = bills.history(typeId, m)
            local.update { l ->
                val s = l.sheet?.takeIf { it.typeId == typeId } ?: return@update l
                l.copy(
                    sheet = when (r) {
                        is ApiResult.Ok -> r.value.points.let { p -> s.copy(points = p, loading = false, stats = r.value.stats(), changes = p.payeeChanges(), selected = p.lastIndex) }
                        is ApiResult.Err -> s.copy(loading = false, error = r.error.readMessage)
                    },
                )
            }
        }
    }

    private fun pickLabel(labelId: String?) {
        val typeId = local.value.sheet?.typeId ?: return
        local.update { it.copy(picker = false) }
        viewModelScope.launch {
            val r = bills.setLabel(typeId, labelId)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
            month.value?.let { bills.refresh(it) }
        }
    }
}

/** Previews and snapshots: the sample November ([com.qualityspend.shared.fake.FakeBills]). */
fun previewBillsState(sheetFor: String? = null, picker: Boolean = false, locked: Boolean? = null): BillsUiState {
    val fake = com.qualityspend.shared.fake.FakeBills
    val sheet = sheetFor?.let { id ->
        val card = fake.november.cards.first { it.typeId == id }
        val points = fake.history(id, fake.month)
        BillSheetState(
            id, card.name, card.payee, card.labelName, points, loading = false, selected = points.lastIndex, stats = points.stats(), changes = points.payeeChanges(),
            withholding = card.kind == com.qualityspend.shared.model.BillKind.Withholding,
            monthTitle = com.qualityspend.shared.display.Formatters.monthTitle(fake.month),
            amountText = card.amount?.takeIf { !card.fromLabel }?.plainShort().orEmpty(),
            posted = card.fromLabel,
        )
    }
    val labels = listOf(Label("label-bill-electric", "Bill: Electric"), Label("label-bill-phone", "Bill: Phone"), Label("label-kids", "Kids"))
    return billsUiState(Loadable(fake.november), labels, sheet, picker, lockable = locked != null, locked = locked == true)
}

