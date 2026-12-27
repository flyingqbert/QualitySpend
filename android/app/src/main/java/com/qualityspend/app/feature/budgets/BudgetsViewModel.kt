package com.qualityspend.app.feature.budgets

import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.parseMonthArg
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.budgetsContent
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

typealias TotalBudgetModel = com.qualityspend.shared.display.TotalBudgetModel
typealias TrackOnlyRow = com.qualityspend.shared.display.TrackOnlyRow
typealias BudgetsLine = com.qualityspend.shared.display.BudgetsLine
typealias SpendSegmentModel = com.qualityspend.shared.display.SpendSegmentModel

@Immutable
data class BudgetsUiState(
    val month: YearMonth? = null,
    /** "November 2026" */
    val monthTitle: String = "",
    val prevTitle: String = "",
    val nextTitle: String = "",
    val canGoNext: Boolean = false,
    /** "2 days left" / "Last day"; null for past months (the month switcher's subtitle). */
    val daysLeftText: String? = null,
    /** The Total budget card; null when no category has a budget above $0 (card hidden). */
    val totalBudget: TotalBudgetModel? = null,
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
    /** [segments] with only categories with a budget above $0; empty when none of them spent. */
    val budgetedSegments: List<SpendSegmentModel> = emptyList(),
    /** [spentText] for [budgetedSegments]. */
    val budgetedSpentText: String = "",
    /** The spending bar's "Only categories with budgets" switch (per device; off = every category). */
    val budgetedOnly: Boolean = false,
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
    /** The spending bar's "Only categories with budgets" switch. */
    data class SetBudgetedOnly(val on: Boolean) : BudgetsAction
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
    val c = b.budgetsContent(today, uncategorizedCount)
    return base.copy(
        daysLeftText = c.daysLeftText,
        totalBudget = c.totalBudget,
        uncategorizedAmount = c.uncategorizedAmount,
        uncategorizedCaption = c.uncategorizedCaption,
        rows = c.rows,
        trackOnly = c.trackOnly,
        lines = c.lines,
        segments = c.segments,
        spentText = c.spentText,
        budgetedSegments = c.budgetedSegments,
        budgetedSpentText = c.budgetedSpentText,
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
    /** `view` and `month` from Overview's "See all budgets" and "All goals" ([com.qualityspend.app.navigation.BudgetsRoute]). */
    savedStateHandle: SavedStateHandle = SavedStateHandle(),
    /** Which side was shown last (opens there next time). */
    private val viewMemory: BudgetsViewMemory = BudgetsViewMemory.None,
) : ViewModel() {
    private val month = MutableStateFlow(parseMonthArg(savedStateHandle["month"]) ?: clock.currentMonth())
    private val linkedView = savedStateHandle.get<String>("view")?.let { v -> BudgetsView.entries.firstOrNull { it.name == v } }
    private val local = MutableStateFlow(BudgetsUiState(view = linkedView ?: BudgetsView.Spending))

    val state: StateFlow<BudgetsUiState> = combine(
        month.flatMapLatest { budgets.month(it) },
        month.flatMapLatest { overview.overview(it) },
        month,
        local,
    ) { b, o: Loadable<Overview>, m, l -> budgetsUiState(b, m, clock.today(), o.value?.uncategorizedCount, l) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), budgetsUiState(budgets.month(month.value).value, month.value, clock.today(), null))

    init {
        refresh()
        // A link to one side wins; otherwise open on the side shown last.
        if (linkedView != null) viewModelScope.launch { viewMemory.setView(linkedView) }
        else viewModelScope.launch { val v = viewMemory.view(); local.update { it.copy(view = v) } }
        viewModelScope.launch { val on = viewMemory.budgetedOnly(); local.update { it.copy(budgetedOnly = on) } }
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
            is BudgetsAction.SetBudgetedOnly -> {
                local.update { it.copy(budgetedOnly = action.on) }
                viewModelScope.launch { viewMemory.setBudgetedOnly(action.on) }
            }
        }
    }

    /** The month on screen, for "Edit budgets". */
    fun currentMonth(): YearMonth = month.value
}

/** The sides of Budgets, in switch order. */
enum class BudgetsView { Spending, Saving, Bills }

/** Remembers the Budgets side and the spending bar's "Only categories with budgets" switch between launches; [AppPreferences] in the app. */
interface BudgetsViewMemory {
    suspend fun view(): BudgetsView
    suspend fun setView(view: BudgetsView)
    /** Default off (every category in the bar). */
    suspend fun budgetedOnly(): Boolean
    suspend fun setBudgetedOnly(on: Boolean)

    /** Nothing remembered (previews, tests). */
    object None : BudgetsViewMemory {
        override suspend fun view() = BudgetsView.Spending
        override suspend fun setView(view: BudgetsView) {}
        override suspend fun budgetedOnly() = false
        override suspend fun setBudgetedOnly(on: Boolean) {}
    }
}
