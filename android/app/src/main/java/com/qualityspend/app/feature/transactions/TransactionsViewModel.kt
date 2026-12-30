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
import com.qualityspend.app.feature.categories.afterSaveError
import com.qualityspend.app.feature.categories.messageUnlessName
import com.qualityspend.app.feature.categories.validate
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.MatchingCount
import com.qualityspend.shared.display.SelectionView
import com.qualityspend.shared.display.TransactionSelection
import com.qualityspend.shared.display.view
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.repo.BulkUndo
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
 *
 * Selecting several (design/multi-select/plan.md): the rules are shared [TransactionSelection]; this holds the state, the
 * pager the ticks were made in, and runs the bulk change.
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

    /** The list on screen: a pager and the filters it was made for. */
    private data class Listing(val filters: TxnFilters, val pager: TransactionPager)

    private data class ListState(val filters: TxnFilters, val paged: PagedState)

    private val listing = MutableStateFlow(local.value.filters.let { Listing(it, transactions.pager(it.toFilter())) })
    private val pager: TransactionPager get() = listing.value.pager
    private val list: Flow<ListState> = listing.flatMapLatest { l -> l.pager.state.map { ListState(l.filters, it) } }

    /** The list the ticks were made in. Kept while another filter shows, so going back finds it as deep as it was. */
    private var held: Listing? = null
    /** Bulk changes being saved: a refused one's reload must go as deep as the list was. */
    private var bulkSaves = 0
    /** The create running for the open New category / New label sheet; one whose sheet was closed isn't it any more. */
    private var creating: Any? = null
    /** Bumped to ask for the count and total again though neither filters nor rows changed. */
    private val recount = MutableStateFlow(0)

    val state: StateFlow<TransactionsUiState> = combine(
        list,
        combine(categories.categories, labels.labels, connections.connections) { c, l, conn -> Triple(c.value.orEmpty(), l.value.orEmpty(), conn.value.orEmpty().flatMap { it.accounts }) },
        transactions.reviewQueue,
        local,
    ) { shown, (cats, labs, accounts), queue, l ->
        transactionsUiState(shown.paged, cats, labs, accounts, queue.count, clock.today(), l, shown.filters)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsUiState(loading = true, filters = local.value.filters))

    init {
        viewModelScope.launch { pager.refresh() }
        // Re-asks when the filters change or the rows do (an edit can move a transaction in or out of the filter).
        viewModelScope.launch {
            combine(list, local.map { it.selection }.distinctUntilChanged(), recount) { l, selection, n ->
                Ask(l.filters, l.paged.items, n, count = selection?.needsCount(l.filters, l.paged) == true)
            }.distinctUntilChanged().debounce(TOTAL_DEBOUNCE_MS).collectLatest(::askTotals)
        }
        viewModelScope.launch { list.collect(::settle) }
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
                local.update { it.copy(searchText = "") }
                setFilters { TxnFilters(view = it.view) }
            }
            is TransactionsAction.MarkReviewed -> markReviewed(action.id, true)
            TransactionsAction.LoadMore -> viewModelScope.launch { pager.loadMore() }
            TransactionsAction.Sync -> sync()
            TransactionsAction.Retry -> viewModelScope.launch { pager.refresh() }
            TransactionsAction.MessageShown -> local.update { it.copy(message = null) }
            is TransactionsAction.Undo -> when (val token = action.token) {
                is UndoMarkReviewed -> markReviewed(token.id, false)
                is BulkUndo -> undoBulk(token)
            }
            is TransactionsAction.StartSelecting -> startSelecting(action.id)
            is TransactionsAction.ToggleRow -> toggle(action.id)
            TransactionsAction.SelectAll -> selectAll()
            TransactionsAction.CancelSelecting -> endSelecting()
            is TransactionsAction.OpenBulkSheet -> openBulkSheet(action.sheet)
            TransactionsAction.CloseBulkSheet -> local.update { it.copy(bulkSheet = null) }
            is TransactionsAction.ApplyBulk -> applyBulk(action.change)
            is TransactionsAction.EditNewCategory -> local.update { s ->
                val sheet = s.bulkSheet as? BulkSheet.NewCategory
                if (sheet == null || sheet.form.saving) s else s.copy(bulkSheet = BulkSheet.NewCategory(action.form))
            }
            TransactionsAction.SaveNewCategory -> saveNewCategory()
            is TransactionsAction.NewLabelText -> local.update { s ->
                // Not while it's being created: that would allow a second one.
                val sheet = s.bulkSheet as? BulkSheet.NewLabel
                if (sheet == null || sheet.saving) s else s.copy(bulkSheet = sheet.copy(text = action.text))
            }
            TransactionsAction.SaveNewLabel -> saveNewLabel()
        }
    }

    private fun setFilters(f: (TxnFilters) -> TxnFilters) {
        val filters = f(local.value.filters)
        local.update { it.copy(filters = filters) }
        val filter = filters.toFilter()
        // Only a space typed after a search, say: the same list.
        if (filter == pager.filter) return
        val back = held?.takeIf { it.pager.filter == filter }
        listing.value = back ?: Listing(filters, transactions.pager(filter))
        syncDepth()
        viewModelScope.launch { pager.refresh() }
    }

    // ---- What the server counts: the total bar (Date filter) and "Select all 214 matching" ----

    /** [count]: selecting needs the number of matches. */
    private data class Ask(val filters: TxnFilters, val items: List<Transaction>, val again: Int, val count: Boolean)

    private var answered: Ask? = null

    /** One answer feeds both: the total bar leaves out what isn't an expense, the bulk change counts every match. */
    private suspend fun askTotals(ask: Ask) {
        val dated = ask.filters.dates != null
        if (!dated) {
            local.update { it.copy(total = null) }
            answered = null // no bar, so its answer goes too: the same dates picked again must ask again
        }
        // Selecting ended: the total still stands.
        if (!ask.count && (!dated || answered?.copy(count = false) == ask)) return
        if (dated) local.update { it.copy(total = (it.total ?: FilterTotal()).copy(loading = true, failed = false)) }
        // Until this one is back nothing is: if it's cancelled, the next ask must not take the bar's old answer for its own.
        answered = null
        val r = transactions.summary(ask.filters.toFilter())
        answered = if (r is ApiResult.Ok) ask else null
        local.update {
            it.copy(
                total = when {
                    !dated -> null
                    r is ApiResult.Ok -> FilterTotal(r.value.total.format(), count = r.value.count - r.value.excludedCount)
                    else -> FilterTotal(failed = true)
                },
                // A failed ask keeps the last count; without one the button offers the loaded rows.
                matching = if (ask.count && r is ApiResult.Ok) MatchingCount(ask.filters, r.value.count) else it.matching,
            )
        }
    }

    // ---- Selecting several ----

    private fun startSelecting(id: String?) {
        if (local.value.selection != null) return
        val filters = listing.value.filters
        val fresh = TransactionSelection(filters)
        // With the list as it is now: it had rows, so selecting ends when it empties.
        val start = fresh.settled(filters, pager.state.value)?.selection ?: return
        select(if (id == null) start else start.toggle(id, filters, loadedIds()).selection)
    }

    private fun toggle(id: String) {
        val selection = local.value.selection ?: return
        val r = selection.toggle(id, listing.value.filters, loadedIds())
        select(r.selection, r.message)
    }

    private fun selectAll() {
        val selection = local.value.selection ?: return
        val offer = view()?.offer ?: return
        select(selection.apply(offer, listing.value.filters, loadedIds()))
    }

    private fun loadedIds(): List<String> = pager.state.value.items.map { it.id }

    private fun view(): SelectionView? = local.value.let { l ->
        l.selection?.view(listing.value.filters, pager.state.value, l.matching, labels.labels.value.value.orEmpty())
    }

    private fun select(selection: TransactionSelection, message: String? = null) {
        local.update { it.copy(selection = selection, message = message?.let(UiMessage::error) ?: it.message) }
        // Ticking under another filter moves the selection, and the held list, there.
        if (selection.filters == listing.value.filters && held !== listing.value) {
            held?.pager?.keepDepth = false
            held = listing.value
        }
        syncDepth()
    }

    private fun endSelecting() {
        local.update { it.copy(selection = null, bulkSheet = null) }
        held?.takeIf { it.pager !== pager }?.pager?.keepDepth = false
        held = null
        syncDepth()
    }

    /** While selecting, and until a bulk save is over, reloads go as deep as the list was. */
    private fun syncDepth() {
        val deep = local.value.selection != null || bulkSaves > 0
        pager.keepDepth = deep
        held?.pager?.keepDepth = deep
    }

    /** Every list change: drops ticks whose rows are gone, and ends selecting when its list has emptied. */
    private fun settle(shown: ListState) {
        val selection = local.value.selection ?: return
        val r = selection.settled(shown.filters, shown.paged) ?: return endSelecting()
        if (r.selection != selection) select(r.selection, r.message)
    }

    private fun openBulkSheet(sheet: BulkSheet) {
        val view = view()?.takeIf { it.canAct } ?: return
        val refusal = view.categoryRefusal.takeIf { sheet == BulkSheet.Category }
        local.update { if (refusal != null) it.copy(message = UiMessage.error(refusal)) else it.copy(bulkSheet = sheet) }
    }

    /** [name]: the category's or label's, when it was only just created. */
    private fun applyBulk(change: BulkChange, name: String = nameOf(change)) {
        val selection = local.value.selection ?: return
        val target = view()?.target
        if (target == null) {
            // The list started reloading, or changed, under the open sheet.
            local.update { it.copy(bulkSheet = null, message = UiMessage.error(BulkDisplay.NOTHING_CHANGED)) }
            return
        }
        val from = listing.value
        bulkSaves++
        endSelecting()
        viewModelScope.launch {
            try {
                when (val r = transactions.bulkUpdate(target, change)) {
                    is ApiResult.Ok -> {
                        val o = r.value
                        val text = BulkDisplay.resultMessage(change, name, o.updated, o.reviewed, o.splitsKept)
                        val undo = o.undo.takeIf { text.canUndo }
                        local.update { it.copy(message = UiMessage(UiText.Plain(text.text), undo, undo?.let(::untilClosed))) }
                    }
                    is ApiResult.Err -> {
                        local.update {
                            it.copy(message = UiMessage.writeFailed(r.error), matching = if (r.error is AppError.CountChanged) null else it.matching)
                        }
                        bringBack(selection, from, gone = r.error is AppError.NotFound)
                    }
                }
            } finally {
                bulkSaves--
                syncDepth()
                recount.update { it + 1 }
            }
        }
    }

    /** After a refused save: the ticks as they were, unless he has moved on (another selection, another list). */
    private suspend fun bringBack(selection: TransactionSelection, from: Listing, gone: Boolean) {
        // The rows went back in the cache; wait until this list shows them (never, for ones that are really gone).
        withTimeoutOrNull(ROLLBACK_MS) {
            from.pager.state.first { p -> p.loading || p.items.mapTo(HashSet()) { it.id }.containsAll(selection.ids) }
        }
        if (local.value.selection != null || listing.value.pager !== from.pager) return
        select(selection.restored(from.filters, from.pager.state.value, rowsGone = gone) ?: return)
    }

    /** Returns once [undo] would wipe something newer (another bulk change may have opened its own meanwhile). */
    private fun untilClosed(undo: BulkUndo): suspend () -> Unit = { transactions.openBulkUndo.first { it !== undo } }

    private fun undoBulk(undo: BulkUndo) {
        viewModelScope.launch {
            val message = when (val r = transactions.undoBulk(undo)) {
                is ApiResult.Ok -> UiMessage(UiText.Plain(BulkDisplay.undone(r.value.restored, r.value.skipped)))
                is ApiResult.Err -> UiMessage.writeFailed(r.error)
            }
            local.update { it.copy(message = message) }
            recount.update { it + 1 }
        }
    }

    private fun nameOf(change: BulkChange): String {
        fun label(id: String) = labels.labels.value.value.orEmpty().firstOrNull { it.id == id }?.name.orEmpty()
        return when (change) {
            is BulkChange.SetCategory -> categories.nameOf(change.categoryId)
            is BulkChange.AddLabel -> label(change.labelId)
            is BulkChange.RemoveLabel -> label(change.labelId)
        }
    }

    private fun saveNewCategory() {
        val form = (local.value.bulkSheet as? BulkSheet.NewCategory)?.form ?: return
        if (form.saving) return
        val (checked, input) = form.validate()
        local.update { it.copy(bulkSheet = BulkSheet.NewCategory(if (input == null) checked else checked.copy(saving = true))) }
        input ?: return
        val mine = Any().also { creating = it }
        viewModelScope.launch {
            val r = categories.create(input.name, input.monthlyBudget, input.rollover)
            // Closed meanwhile (and maybe opened again): he backed out of filing them.
            val open = (local.value.bulkSheet as? BulkSheet.NewCategory)?.takeIf { it.form.saving && creating === mine }
            when (r) {
                is ApiResult.Err -> {
                    val message = r.error.messageUnlessName()
                    local.update {
                        it.copy(
                            bulkSheet = when {
                                open == null -> it.bulkSheet
                                // Under the name; any other error is a snackbar, which this sheet's window would cover.
                                message == null -> BulkSheet.NewCategory(open.form.afterSaveError(r.error, categories.allCategories.value.value.orEmpty()))
                                else -> null
                            },
                            message = message ?: it.message,
                        )
                    }
                }
                is ApiResult.Ok -> if (open != null) applyBulk(BulkChange.SetCategory(r.value.id), r.value.name)
            }
        }
    }

    private fun saveNewLabel() {
        val sheet = local.value.bulkSheet as? BulkSheet.NewLabel ?: return
        val name = sheet.text.trim()
        if (sheet.saving || name.isEmpty()) return
        local.update { it.copy(bulkSheet = sheet.copy(saving = true)) }
        val mine = Any().also { creating = it }
        viewModelScope.launch {
            val r = labels.create(name)
            val open = (local.value.bulkSheet as? BulkSheet.NewLabel)?.saving == true && creating === mine
            when (r) {
                // The snackbar is under a sheet's window, so the sheet closes; the ticks stay.
                is ApiResult.Err -> local.update { it.copy(bulkSheet = if (open) null else it.bulkSheet, message = UiMessage.writeFailed(r.error)) }
                is ApiResult.Ok -> if (open) applyBulk(BulkChange.AddLabel(r.value.id), r.value.name)
            }
        }
    }

    private fun search(text: String) {
        local.update { it.copy(searchText = text) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (text.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
            setFilters { it.copy(search = text) }
        }
    }

    private fun markReviewed(id: String, reviewed: Boolean) {
        val merchant = pager.state.value.items.firstOrNull { it.id == id }?.merchant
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
        // No pull while ticking: an overshot scroll shouldn't start a bank sync.
        if (local.value.syncing || local.value.selection != null) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            pager.refresh()
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
        const val TOTAL_DEBOUNCE_MS = 150L
        /** Longest wait for a refused bulk change's rows to be back in the list. */
        const val ROLLBACK_MS = 500L
    }
}
