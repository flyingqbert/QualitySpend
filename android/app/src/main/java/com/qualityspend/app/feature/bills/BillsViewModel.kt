package com.qualityspend.app.feature.bills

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
) {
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
}

private data class BillsLocal(
    val sheet: BillSheetState? = null,
    val picker: Boolean = false,
    val message: UiMessage? = null,
)

fun BillCard.model() = BillCardModel(
    typeId, name, amountText, quiet = amount == null || amount!!.cents == 0L,
    payee = payee?.takeIf { !it.equals(name, ignoreCase = true) }, paid = paid && amount != null, accessibilityText = accessibilityText,
)

/** Pure mapper: one month of Bills, the open sheet, the label picker. */
fun billsUiState(source: Loadable<BillMonth>, labels: List<Label>, sheet: BillSheetState?, picker: Boolean, message: UiMessage? = null): BillsUiState {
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
        sheet = sheet?.copy(labelName = if (openCard != null) openCard.labelName else sheet.labelName),
        labelPicker = if (picker && openCard != null) LabelPickerState(openCard.typeId, openCard.name, openCard.labelId, labels) else null,
        message = message,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class BillsViewModel(
    private val bills: BillsRepository,
    private val labels: LabelsRepository,
) : ViewModel() {
    private val month = MutableStateFlow<YearMonth?>(null)
    private val local = MutableStateFlow(BillsLocal())

    val state: StateFlow<BillsUiState> = combine(
        month.filterNotNull().flatMapLatest { bills.month(it) },
        labels.labels,
        local,
    ) { b, l, loc -> billsUiState(b, l.value.orEmpty(), loc.sheet, loc.picker, loc.message) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsUiState())

    /** The month Budgets shows (its month switcher drives Bills too). */
    fun setMonth(m: YearMonth) {
        if (month.value == m) return
        month.value = m
        local.update { it.copy(sheet = null, picker = false) }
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
        }
    }

    private fun open(typeId: String) {
        val m = month.value ?: return
        val card = bills.month(m).value.value?.cards?.firstOrNull { it.typeId == typeId } ?: return
        local.update { it.copy(sheet = BillSheetState(typeId, card.name, card.payee, card.labelName)) }
        viewModelScope.launch {
            val r = bills.history(typeId, m)
            local.update { l ->
                val s = l.sheet?.takeIf { it.typeId == typeId } ?: return@update l
                l.copy(
                    sheet = when (r) {
                        is ApiResult.Ok -> s.copy(points = r.value, loading = false, stats = r.value.stats(), changes = r.value.payeeChanges(), selected = r.value.lastIndex)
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
fun previewBillsState(sheetFor: String? = null, picker: Boolean = false): BillsUiState {
    val fake = com.qualityspend.shared.fake.FakeBills
    val sheet = sheetFor?.let { id ->
        val card = fake.november.cards.first { it.typeId == id }
        val points = fake.history(id, fake.month)
        BillSheetState(id, card.name, card.payee, card.labelName, points, loading = false, selected = points.lastIndex, stats = points.stats(), changes = points.payeeChanges())
    }
    val labels = listOf(Label("label-bill-electric", "Bill: Electric"), Label("label-bill-phone", "Bill: Phone"), Label("label-kids", "Kids"))
    return billsUiState(Loadable(fake.november), labels, sheet, picker)
}

