package com.qualityspend.app.feature.transactions

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import com.qualityspend.shared.display.DateFilter
import androidx.lifecycle.SavedStateHandle
import com.qualityspend.app.feature.common.parseMonthArg
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView

/**
 * Transactions (m-transactions + m-transactions-review): search, filter chips, date-grouped paged
 * list, swipe to mark reviewed. One shared [TransactionPager] per filter; rows come from the shared
 * cache, so a categorize anywhere updates this list at once.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class TransactionsViewModel(
    savedStateHandle: SavedStateHandle,
    private val transactions: TransactionsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    private val connections: ConnectionsRepository,
    private val clock: AppClock,
) : ViewModel() {

    private val initialView = if (savedStateHandle.get<Boolean>("needsReview") == true) TxnView.NeedsReview else TxnView.All
    // A Budgets row opens one category's month.
    private val local = MutableStateFlow(
        TransactionsUiState(
            filters = TxnFilters(
                view = initialView,
                categoryId = savedStateHandle.get<String>("categoryId"),
                dates = parseMonthArg(savedStateHandle.get<String>("month"))?.let(DateFilter::InMonth),
            ),
        ),
    )
    private var searchJob: Job? = null

    private val pager: StateFlow<TransactionPager> = local.map { it.filters.toFilter() }
        .distinctUntilChanged()
        .map { f -> transactions.pager(f).also { p -> viewModelScope.launch { p.refresh() } } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, transactions.pager(local.value.filters.toFilter()))

    val state: StateFlow<TransactionsUiState> = combine(
        pager.flatMapLatest { it.state },
        combine(categories.categories, labels.labels, connections.connections) { c, l, conn -> Triple(c.value.orEmpty(), l.value.orEmpty(), conn.value.orEmpty().flatMap { it.accounts }) },
        transactions.reviewQueue,
        local,
    ) { paged, (cats, labs, accounts), queue, l ->
        transactionsUiState(paged, cats, labs, accounts, queue.count, clock.today(), l)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsUiState(loading = true, filters = local.value.filters))

    init {
        // Date filter set: total every match on the server (the list only has the loaded pages). Re-asks when
        // the filters change or the rows do (an edit can move a transaction in or out of the filter).
        viewModelScope.launch {
            combine(local.map { it.filters }.distinctUntilChanged(), pager.flatMapLatest { it.state }.map { it.items }.distinctUntilChanged()) { f, _ -> f }
                .debounce(TOTAL_DEBOUNCE_MS)
                .collectLatest { f ->
                    if (f.dates == null) {
                        local.update { it.copy(total = null) }
                        return@collectLatest
                    }
                    local.update { it.copy(total = (it.total ?: FilterTotal()).copy(loading = true, failed = false)) }
                    val r = transactions.summary(f.toFilter())
                    local.update {
                        it.copy(
                            total = when (r) {
                                is ApiResult.Ok -> FilterTotal(r.value.total.format(), count = r.value.count - r.value.excludedCount)
                                is ApiResult.Err -> FilterTotal(failed = true)
                            },
                        )
                    }
                }
        }
        viewModelScope.launch { transactions.refreshReviewQueue() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
    }

    fun onAction(action: TransactionsAction) {
        when (action) {
            is TransactionsAction.Search -> search(action.text)
            is TransactionsAction.SetView -> setFilters { it.copy(view = action.view) }
            TransactionsAction.TogglePending -> setFilters { it.copy(pending = !it.pending) }
            is TransactionsAction.OpenSheet -> local.update { it.copy(sheet = action.sheet) }
            TransactionsAction.CloseSheet -> local.update { it.copy(sheet = null) }
            is TransactionsAction.PickCategory -> {
                local.update { it.copy(sheet = null) }
                setFilters { it.copy(categoryId = action.categoryId) }
            }
            is TransactionsAction.PickDates -> {
                local.update { it.copy(sheet = null) }
                setFilters { it.copy(dates = action.dates) }
            }
            is TransactionsAction.PickAccount -> {
                local.update { it.copy(sheet = null) }
                setFilters { it.copy(accountId = action.accountId) }
            }
            TransactionsAction.ClearFilters -> {
                searchJob?.cancel()
                local.update { it.copy(searchText = "", filters = TxnFilters(view = it.filters.view)) }
            }
            is TransactionsAction.MarkReviewed -> markReviewed(action.id, true)
            TransactionsAction.LoadMore -> viewModelScope.launch { pager.value.loadMore() }
            TransactionsAction.Sync -> sync()
            TransactionsAction.Retry -> viewModelScope.launch { pager.value.refresh() }
            TransactionsAction.MessageShown -> local.update { it.copy(message = null) }
            is TransactionsAction.Undo -> (action.token as? UndoMarkReviewed)?.let { markReviewed(it.id, false) }
        }
    }

    private fun setFilters(f: (TxnFilters) -> TxnFilters) = local.update { it.copy(filters = f(it.filters)) }

    private fun search(text: String) {
        local.update { it.copy(searchText = text) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (text.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
            setFilters { it.copy(search = text) }
        }
    }

    private fun markReviewed(id: String, reviewed: Boolean) {
        val merchant = pager.value.state.value.items.firstOrNull { it.id == id }?.merchant
            ?: transactions.reviewQueue.value.items.firstOrNull { it.id == id }?.merchant.orEmpty()
        viewModelScope.launch {
            val r = transactions.markReviewed(id, reviewed)
            val msg = when {
                r is ApiResult.Err -> UiMessage.writeFailed(r.error)
                reviewed -> UiMessage(UiText.res(R.string.txns_marked_reviewed, merchant), undo = UndoMarkReviewed(id))
                else -> null
            }
            local.update { it.copy(message = msg) }
        }
    }

    private fun sync() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            pager.value.refresh()
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
        const val TOTAL_DEBOUNCE_MS = 150L
    }
}
