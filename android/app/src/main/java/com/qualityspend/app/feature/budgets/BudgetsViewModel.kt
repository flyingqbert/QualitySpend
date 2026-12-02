package com.qualityspend.app.feature.budgets

import com.qualityspend.shared.display.categoriesSpentText
import com.qualityspend.shared.display.spendingSegments
import com.qualityspend.shared.display.linesBySpent
import com.qualityspend.shared.display.SpendSegment
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.uncategorizedCaption
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.OverviewRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minusMonth
import kotlinx.datetime.plusMonth

@Immutable
data class TrackOnlyRow(val categoryId: String, val name: String, val spent: String, val swatchSlot: Int? = null)

/** One row under the spending bar, in bar order (most spent first): a budgeted row or a no-budget one. */
@Immutable
data class BudgetsLine(
    val categoryId: String,
    /** Its piece of the bar: the category id, or [SpendSegment.OTHER] for the gray piece. */
    val segmentKey: String,
    val budget: BudgetRowModel? = null,
    val trackOnly: TrackOnlyRow? = null,
)

/** One piece of the spending bar. [weight] is its share (0..1). */
@Immutable
data class SpendSegmentModel(val key: String, val colorSlot: Int?, val weight: Float, val text: String)

@Immutable
data class BudgetsUiState(
    val month: YearMonth? = null,
    /** "November 2026" */
    val monthTitle: String = "",
    val prevTitle: String = "",
    val nextTitle: String = "",
    val canGoNext: Boolean = false,
    /** "$2,184.37 of $2,800 · 78% · 2 days left" */
    val summaryLine: String = "",
    /** "$34.99", null when nothing is uncategorized. */
    val uncategorizedAmount: String? = null,
    /** "Not in any budget · 1 transaction" */
    val uncategorizedCaption: String = "",
    val rows: List<BudgetRowModel> = emptyList(),
    val trackOnly: List<TrackOnlyRow> = emptyList(),
    /** [rows] and [trackOnly] together, most spent first: what the screen lists, in the spending bar's order. */
    val lines: List<BudgetsLine> = emptyList(),
    /** The spending bar, most spent first; empty when nothing was spent. */
    val segments: List<SpendSegmentModel> = emptyList(),
    /** "$2,184" spent in categories this month. */
    val spentText: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val message: UiMessage? = null,
    /** Which side of Budgets: Spending (the month's categories), Saving (goals) or Bills (the bill sheet). */
    val view: BudgetsView = BudgetsView.Spending,
)

sealed interface BudgetsAction {
    data object PrevMonth : BudgetsAction
    data object NextMonth : BudgetsAction
    data object Sync : BudgetsAction
    data object Retry : BudgetsAction
    data object MessageShown : BudgetsAction
    /** The Spending / Saving / Bills switch. */
    data class ShowView(val view: BudgetsView) : BudgetsAction
}

/** Pure mapper (m-budgets). */
fun budgetsUiState(
    source: Loadable<BudgetMonth>,
    month: YearMonth,
    today: LocalDate,
    uncategorizedCount: Int?,
    local: BudgetsUiState = BudgetsUiState(),
): BudgetsUiState {
    val current = YearMonth(today.year, today.month)
    val b = source.value
    val base = local.copy(
        month = month,
        monthTitle = Formatters.monthTitle(month),
        prevTitle = Formatters.monthTitle(month.minusMonth()),
        nextTitle = Formatters.monthTitle(month.plusMonth()),
        canGoNext = month < current.plusMonth(),
        loading = b == null && source.error == null,
        error = if (b == null) source.error?.readMessage else null,
        staleError = if (b != null) source.error?.readMessage else null,
    )
    b ?: return base
    val s = b.summary(today)
    val rows = b.budgetedLines.map { line ->
        val d = line.display()
        BudgetRowModel(
            d.name, d.spentText, d.ofText.orEmpty(), d.statusText, d.status == BudgetStatus.Over, d.progress, d.percent ?: 0, d.rollover,
            categoryId = line.categoryId, swatch = true, swatchSlot = line.colorSlot,
        )
    }
    val trackOnly = b.lines.filter { it.budget == null }.map { TrackOnlyRow(it.categoryId, it.categoryName, it.spent.format(), it.colorSlot) }
    return base.copy(
        summaryLine = s.line,
        uncategorizedAmount = b.uncategorized.takeIf { !it.isZero }?.format(),
        uncategorizedCaption = uncategorizedCaption(uncategorizedCount ?: 0),
        rows = rows,
        trackOnly = trackOnly,
        lines = b.linesBySpent().map { line ->
            val key = if (line.colorSlot != null) line.categoryId else SpendSegment.OTHER
            BudgetsLine(line.categoryId, key, budget = rows.firstOrNull { it.categoryId == line.categoryId }, trackOnly = trackOnly.firstOrNull { it.categoryId == line.categoryId })
        },
        segments = b.spendingSegments().map { SpendSegmentModel(it.key, it.colorSlot, it.share, it.text) },
        spentText = b.categoriesSpentText(),
    )
}

/** Budgets tab (m-budgets): month switcher, 7 category bars, rollover summary, Uncategorized → review. */
@OptIn(ExperimentalCoroutinesApi::class)
class BudgetsViewModel(
    private val budgets: BudgetsRepository,
    private val overview: OverviewRepository,
    private val connections: ConnectionsRepository,
    private val clock: AppClock,
    /** Sync now also sets aside savings contributions on the server: refresh goals after it. */
    private val goals: GoalsRepository,
    /** `saving = true` from the Overview Saving card's "All goals". */
    savedStateHandle: SavedStateHandle = SavedStateHandle(),
    /** Which side was shown last (opens there next time). */
    private val viewMemory: BudgetsViewMemory = BudgetsViewMemory.None,
) : ViewModel() {
    private val month = MutableStateFlow(clock.currentMonth())
    private val openSaving = savedStateHandle.get<Boolean>("saving") == true
    private val local = MutableStateFlow(BudgetsUiState(view = if (openSaving) BudgetsView.Saving else BudgetsView.Spending))

    val state: StateFlow<BudgetsUiState> = combine(
        month.flatMapLatest { budgets.month(it) },
        month.flatMapLatest { overview.overview(it) },
        month,
        local,
    ) { b, o: Loadable<Overview>, m, l -> budgetsUiState(b, m, clock.today(), o.value?.uncategorizedCount, l) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), budgetsUiState(budgets.month(month.value).value, month.value, clock.today(), null))

    init {
        refresh()
        // A link to Saving wins; otherwise open on the side shown last.
        if (openSaving) viewModelScope.launch { viewMemory.setView(BudgetsView.Saving) }
        else viewModelScope.launch { val v = viewMemory.view(); local.update { it.copy(view = v) } }
    }

    private fun refresh() {
        val m = month.value
        viewModelScope.launch { budgets.refresh(m) }
        viewModelScope.launch { overview.refresh(m) }
    }

    fun onAction(action: BudgetsAction) {
        when (action) {
            BudgetsAction.PrevMonth -> { month.update { it.minusMonth() }; refresh() }
            BudgetsAction.NextMonth -> if (state.value.canGoNext) { month.update { it.plusMonth() }; refresh() }
            BudgetsAction.Sync -> {
                if (local.value.syncing) return
                local.update { it.copy(syncing = true) }
                viewModelScope.launch {
                    val r = connections.syncAll()
                    budgets.refresh(month.value)
                    goals.refresh()
                    local.update { it.copy(syncing = false, message = r.syncMessage()) }
                }
            }
            BudgetsAction.Retry -> refresh()
            BudgetsAction.MessageShown -> local.update { it.copy(message = null) }
            is BudgetsAction.ShowView -> {
                local.update { it.copy(view = action.view) }
                viewModelScope.launch { viewMemory.setView(action.view) }
            }
        }
    }

    /** The month on screen, for "Edit budgets". */
    fun currentMonth(): YearMonth = month.value
}

/** The sides of Budgets, in switch order. */
enum class BudgetsView { Spending, Saving, Bills }

/** Remembers the Budgets side between launches; [AppPreferences] in the app. */
interface BudgetsViewMemory {
    suspend fun view(): BudgetsView
    suspend fun setView(view: BudgetsView)

    /** Nothing remembered (previews, tests). */
    object None : BudgetsViewMemory {
        override suspend fun view() = BudgetsView.Spending
        override suspend fun setView(view: BudgetsView) {}
    }
}
