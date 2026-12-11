package com.qualityspend.app.feature.budgets

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.parseMonthArg
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.feature.transactions.DayGroupModel
import com.qualityspend.app.feature.transactions.UndoMarkReviewed
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.CategoryMonthDisplay
import com.qualityspend.shared.display.CategoryMonthSummary
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.display.SpendingChartModel
import com.qualityspend.shared.display.nameLookup
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.prefs.MemorySpendingGraphStore
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.shared.prefs.SpendingGraphStore
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

@Immutable
data class CategoryTransactionsUiState(
    /** "Dining out"; blank until something that knows it has loaded. */
    val categoryName: String = "",
    /** Spent, budget and what's left; null when the month's budgets didn't load. */
    val summary: CategoryMonthSummary? = null,
    /** The month's graph; null with nothing to draw (no graph, no gear). */
    val chart: SpendingChartModel? = null,
    /** Which graph this device shows, the same choice as Overview's; null until read. */
    val graph: SpendingGraph? = null,
    val graphPickerOpen: Boolean = false,
    val groups: List<DayGroupModel> = emptyList(),
    /** "No purchases yet" / "Nothing in Dining out for December 2026." */
    val emptyTitle: String = "",
    val emptyBody: String = "",
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = true,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val message: UiMessage? = null,
)

sealed interface CategoryTransactionsAction {
    data object OpenGraphPicker : CategoryTransactionsAction
    data object CloseGraphPicker : CategoryTransactionsAction
    /** Shows [graph] here and on Overview (remembered on this device) and closes the sheet. */
    data class PickGraph(val graph: SpendingGraph) : CategoryTransactionsAction
    data class MarkReviewed(val id: String) : CategoryTransactionsAction
    data class Undo(val token: Any) : CategoryTransactionsAction
    data object LoadMore : CategoryTransactionsAction
    data object Sync : CategoryTransactionsAction
    data object Retry : CategoryTransactionsAction
    data object MessageShown : CategoryTransactionsAction
}

/** Pure mapper: the list, the month's budgets and the graph's days, which load separately, → one screen. */
fun categoryTransactionsUiState(
    paged: PagedState,
    budget: Loadable<BudgetMonth>,
    days: Loadable<SpendingDays>,
    categoryId: String,
    month: YearMonth,
    categories: List<Category>,
    labels: List<Label>,
    today: LocalDate,
    local: CategoryTransactionsUiState = CategoryTransactionsUiState(),
): CategoryTransactionsUiState {
    val name = budget.value?.lines?.firstOrNull { it.categoryId == categoryId }?.categoryName
        ?: categories.firstOrNull { it.id == categoryId }?.name.orEmpty()
    val labelNames = labels.associate { it.id to it.name }
    fun waiting(l: Loadable<*>) = l.value == null && l.error == null
    return local.copy(
        categoryName = name,
        summary = budget.value?.let { CategoryMonthDisplay.summary(it, categoryId, name, today) },
        chart = SpendingChartDisplay.chart(days.value, month, isCurrentMonth = month == today.yearMonth),
        groups = CategoryMonthDisplay.dayRows(paged.items, categoryId, today, categories.nameLookup(), labelNames::get),
        emptyTitle = CategoryMonthDisplay.emptyTitle(month, today),
        emptyBody = CategoryMonthDisplay.emptyBody(name, month),
        // All three before the first draw, so the graph doesn't push the list down.
        loading = (!paged.loaded && paged.error == null) || (paged.error == null && (waiting(budget) || waiting(days))),
        loadingMore = paged.loadingMore,
        endReached = paged.endReached,
        error = if (!paged.loaded) paged.error?.readMessage else null,
        staleError = if (paged.loaded) (paged.error ?: budget.error ?: days.error)?.readMessage else null,
    )
}

/**
 * One category's month, opened from its Budgets row: its budget, the graph and the purchases behind it. All three count
 * the same purchases and follow edits made anywhere (a purchase recategorized or split from here).
 */
class CategoryTransactionsViewModel(
    savedStateHandle: SavedStateHandle,
    private val transactions: TransactionsRepository,
    private val budgets: BudgetsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    private val connections: ConnectionsRepository,
    private val clock: AppClock,
    /** Which graph, on this device: the same setting as Overview's Spent card. */
    private val graphStore: SpendingGraphStore = MemorySpendingGraphStore(),
) : ViewModel() {
    private val categoryId: String = checkNotNull(savedStateHandle["categoryId"])
    private val month: YearMonth = parseMonthArg(savedStateHandle["month"]) ?: clock.currentMonth()

    private val pager = transactions.pager(CategoryMonthDisplay.filter(categoryId, month))
    private val days = budgets.categoryDays(month, categoryId)
    private val local = MutableStateFlow(CategoryTransactionsUiState())

    val state: StateFlow<CategoryTransactionsUiState> = combine(
        pager.state,
        budgets.month(month),
        days,
        combine(categories.allCategories, labels.labels) { c, l -> c.value.orEmpty() to l.value.orEmpty() },
        combine(local, graphStore.spendingGraph) { l, graph -> l.copy(graph = graph) },
    ) { paged, budget, d, (cats, labs), l ->
        categoryTransactionsUiState(paged, budget, d, categoryId, month, cats, labs, clock.today(), l)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        categoryTransactionsUiState(
            pager.state.value, budgets.month(month).value, days.value, categoryId, month,
            categories.allCategories.value.value.orEmpty(), labels.labels.value.value.orEmpty(), clock.today(),
        ),
    )

    init {
        refresh()
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
        // The totals changed (an edit here or anywhere, a sync): the list may have gained a purchase it never loaded.
        // Collecting also keeps the graph watched, so it's current on the way back from a purchase.
        viewModelScope.launch { days.mapNotNull { it.value }.distinctUntilChanged().drop(1).collect { pager.refresh() } }
    }

    private fun refresh() {
        viewModelScope.launch { pager.refresh() }
        viewModelScope.launch { budgets.refresh(month) }
        viewModelScope.launch { budgets.refreshCategoryDays(month, categoryId) }
    }

    fun onAction(action: CategoryTransactionsAction) {
        when (action) {
            CategoryTransactionsAction.OpenGraphPicker -> local.update { it.copy(graphPickerOpen = true) }
            CategoryTransactionsAction.CloseGraphPicker -> local.update { it.copy(graphPickerOpen = false) }
            is CategoryTransactionsAction.PickGraph -> {
                local.update { it.copy(graphPickerOpen = false) }
                viewModelScope.launch { graphStore.setSpendingGraph(action.graph) }
            }
            is CategoryTransactionsAction.MarkReviewed -> markReviewed(action.id, true)
            is CategoryTransactionsAction.Undo -> (action.token as? UndoMarkReviewed)?.let { markReviewed(it.id, false) }
            CategoryTransactionsAction.LoadMore -> viewModelScope.launch { pager.loadMore() }
            CategoryTransactionsAction.Sync -> sync()
            CategoryTransactionsAction.Retry -> refresh()
            CategoryTransactionsAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }

    private fun markReviewed(id: String, reviewed: Boolean) {
        val merchant = pager.state.value.items.firstOrNull { it.id == id }?.merchant.orEmpty()
        viewModelScope.launch {
            val r = transactions.markReviewed(id, reviewed)
            val message = when {
                r is ApiResult.Err -> UiMessage.writeFailed(r.error)
                reviewed -> UiMessage(UiText.res(R.string.txns_marked_reviewed, merchant), undo = UndoMarkReviewed(id))
                else -> null
            }
            local.update { it.copy(message = message) }
        }
    }

    private fun sync() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            refresh()
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }
}
