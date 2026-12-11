package com.qualityspend.shared.repo

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionQuery
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.map
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.ReviewQueue
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class TransactionsRepositoryImpl(
    private val api: QualitySpendApi,
    private val store: TransactionStore,
    private val coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
) : TransactionsRepository {

    init {
        coordinator.onClear { store.clear() }
    }

    override fun pager(filter: TransactionFilter): TransactionPager = pager(filter, SharingStarted.WhileSubscribed(5_000))

    /** [started]: tests pass `WhileSubscribed()` to stop watching at once. */
    internal fun pager(filter: TransactionFilter, started: SharingStarted): TransactionPager = Pager(filter, started)

    override fun observe(id: String): Flow<Transaction?> = store.cache.map { it[id] }.distinctUntilChanged()

    override suspend fun get(id: String): ApiResult<Transaction> =
        api.transaction(id).map { dto -> dto.toDomain().also { store.replace(store[id], it) } }

    // ---------- review queue ----------

    private val reviewPager = Pager(TransactionFilter(needsReview = true, pageSize = 200), SharingStarted.Eagerly)

    override val reviewQueue: StateFlow<ReviewQueue> = reviewPager.state
        .map { ReviewQueue(it.items, it.loading, it.error) }
        .stateIn(scope, SharingStarted.Eagerly, ReviewQueue())

    override suspend fun refreshReviewQueue() = reviewPager.refresh()

    override fun nextToReview(afterId: String, skip: (Transaction) -> Boolean): Transaction? = reviewPager.nextAfter(afterId, skip)

    // ---------- edits (optimistic) ----------

    override suspend fun categorize(id: String, categoryId: String?, markReviewed: Boolean) = mutate(
        id,
        optimistic = { t ->
            t.copy(
                categoryId = categoryId,
                categorySource = CategorySource.Manual,
                needsReview = if (markReviewed) false else t.needsReview,
                splits = emptyList(),
            )
        },
        call = {
            api.updateTransaction(
                id,
                TransactionUpdate(
                    categoryId = categoryId,
                    clearCategory = categoryId == null,
                    reviewed = if (markReviewed) true else null,
                ),
            )
        },
    )

    override suspend fun markReviewed(id: String, reviewed: Boolean) =
        mutate(id, { it.copy(needsReview = !reviewed) }) { api.updateTransaction(id, TransactionUpdate(reviewed = reviewed)) }

    override suspend fun setLabels(id: String, labelIds: List<String>) =
        mutate(id, { it.copy(labelIds = labelIds) }) { api.updateTransaction(id, TransactionUpdate(labelIds = labelIds)) }

    override suspend fun setNote(id: String, note: String) =
        mutate(id, { it.copy(note = note.trim().ifEmpty { null }) }) { api.updateTransaction(id, TransactionUpdate(note = note)) }

    override suspend fun setExcluded(id: String, excluded: Boolean) =
        mutate(id, { it.copy(excluded = excluded) }) { api.updateTransaction(id, TransactionUpdate(excluded = excluded)) }

    override suspend fun setSplits(id: String, splits: List<Split>): ApiResult<Transaction> {
        val current = store[id]
        if (current != null && splits.isNotEmpty()) {
            val balance = splitBalance(current.amount, splits.map { it.amount })
            if (!balance.fullyAllocated) {
                return ApiResult.Err(
                    AppError.SplitMismatch("Split lines add up to ${balance.allocated.format()} but the transaction is ${current.amount.format()}"),
                )
            }
        }
        return mutate(id, { it.copy(splits = splits) }) { api.setSplits(id, splits.map { it.toDto() }) }
    }

    override suspend fun restore(previous: Transaction): ApiResult<Transaction> {
        val id = previous.id
        val current = store[id]
        val manual = previous.categorySource == CategorySource.Manual
        val update = TransactionUpdate(
            categoryId = if (manual) previous.categoryId else null,
            clearCategory = manual && previous.categoryId == null,
            // Not hand-picked before: let rules and the bank's category decide again, so the suggestion returns.
            autoCategory = !manual,
            note = previous.note.orEmpty(),
            labelIds = previous.labelIds,
            reviewed = !previous.needsReview,
            excluded = previous.excluded,
        )
        val result = mutate(id, { previous }) { api.updateTransaction(id, update) }
        if (result !is ApiResult.Ok || current == null || current.splits == previous.splits) return result
        // Splits are a separate call; put the old lines back (or un-split).
        return mutate(id, { it.copy(splits = previous.splits) }) { api.setSplits(id, previous.splits.map { s -> s.toDto() }) }
    }

    override suspend fun bulkUpdate(
        ids: List<String>,
        categoryId: String?,
        addLabelIds: List<String>,
        markReviewed: Boolean,
    ): ApiResult<Int> {
        val before = ids.mapNotNull { store[it] }
        val after = before.map { t ->
            t.copy(
                categoryId = categoryId ?: t.categoryId,
                categorySource = if (categoryId != null) CategorySource.Manual else t.categorySource,
                splits = if (categoryId != null) emptyList() else t.splits,
                labelIds = (t.labelIds + addLabelIds).distinct(),
                needsReview = if (markReviewed) false else t.needsReview,
            )
        }
        before.zip(after).forEach { (b, a) -> store.replace(b, a) }
        val result = api.bulkUpdate(BulkTransactionUpdate(ids = ids, categoryId = categoryId, addLabelIds = addLabelIds, markReviewed = markReviewed))
        return when (result) {
            is ApiResult.Ok -> {
                coordinator.dataChanged()
                ApiResult.Ok(result.value.updated)
            }
            is ApiResult.Err -> {
                before.zip(after).forEach { (b, a) -> if (store[a.id] == a) store.replace(a, b) }
                result
            }
        }
    }

    /**
     * Applies [optimistic] to the cached row at once (every list, the review queue and the overview
     * update), then calls the server. On success the server's row wins; on error the old row comes
     * back — unless something newer replaced the optimistic row meanwhile.
     */
    private suspend fun mutate(
        id: String,
        optimistic: (Transaction) -> Transaction,
        call: suspend () -> ApiResult<TransactionDto>,
    ): ApiResult<Transaction> {
        val before = store[id]
        val guess = before?.let(optimistic)
        if (guess != null) store.replace(before, guess)
        return when (val r = call()) {
            is ApiResult.Ok -> {
                val fresh = r.value.toDomain()
                store.replace(store[id] ?: before, fresh)
                coordinator.dataChanged()
                ApiResult.Ok(fresh)
            }
            is ApiResult.Err -> {
                if (guess != null && store[id] == guess) store.replace(guess, before)
                r
            }
        }
    }

    // ---------- paging ----------

    private data class PagerMeta(
        val ids: List<String> = emptyList(),
        val cursor: String? = null,
        val loading: Boolean = false,
        val loadingMore: Boolean = false,
        val endReached: Boolean = false,
        val loaded: Boolean = false,
        val error: AppError? = null,
    )

    private inner class Pager(override val filter: TransactionFilter, started: SharingStarted) : TransactionPager {
        private val meta = MutableStateFlow(PagerMeta())
        private val mutex = Mutex()

        /** The [TransactionStore.staleTicks] this list last loaded at: a bump it missed while unwatched still reloads it. */
        private var seenStale = store.staleTicks.value

        /**
         * The row after [id] in list order (even if [id] itself was just filtered out), wrapping to the
         * top; never [id] itself. Keeps the review flow moving down the list.
         */
        fun nextAfter(id: String, skip: (Transaction) -> Boolean = { false }): Transaction? {
            val ids = meta.value.ids
            val visible = build(meta.value, store.cache.value).items.filter { it.id != id && !skip(it) }
            if (visible.isEmpty()) return null
            val pos = ids.indexOf(id)
            if (pos < 0) return visible.first()
            return visible.firstOrNull { ids.indexOf(it.id) > pos } ?: visible.first()
        }

        private fun build(m: PagerMeta, cache: Map<String, Transaction>) = PagedState(
            // Rows stay in the id list; ones that no longer match (reviewed, recategorized) are hidden,
            // and come straight back if the edit rolls back.
            items = m.ids.mapNotNull { cache[it] }.filter { filter.matches(it) },
            loading = m.loading,
            loadingMore = m.loadingMore,
            endReached = m.endReached,
            error = m.error,
            loaded = m.loaded,
        )

        override val state: StateFlow<PagedState> = channelFlow {
            // Reload after server-side changes to many rows (rules, sync, merge), including ones made while
            // nobody watched (e.g. a rule saved from the detail screen): compared with the tick it last loaded at.
            launch { store.staleTicks.collect { t -> if (meta.value.loaded && t != seenStale) refresh() } }
            // Read both sources fresh: either flow may emit before the other has been seen.
            combine(meta, store.cache) { _, _ -> build(meta.value, store.cache.value) }.collect { send(it) }
        }.stateIn(scope, started, build(meta.value, store.cache.value))

        override suspend fun refresh() = mutex.withLock {
            meta.update { it.copy(loading = true, error = null) }
            var tick: Int
            var r: ApiResult<TransactionPage>
            do {
                tick = store.staleTicks.value
                val generation = coordinator.generation
                r = api.transactions(query(null))
                // Cleared meanwhile (join, leave, sign-out): these rows are the old data owner's, so load again.
            } while (coordinator.generation != generation)
            when (r) {
                is ApiResult.Ok -> {
                    seenStale = tick
                    val rows = r.value.items.map { it.toDomain() }
                    store.putAll(rows)
                    meta.value = PagerMeta(
                        ids = rows.map { it.id },
                        cursor = r.value.nextCursor,
                        endReached = r.value.nextCursor == null,
                        loaded = true,
                    )
                }
                is ApiResult.Err -> meta.update { it.copy(loading = false, error = r.error) }
            }
        }

        override suspend fun loadMore() {
            val m = meta.value
            if (!m.loaded || m.endReached || m.loading || m.loadingMore) return
            mutex.withLock {
                val cur = meta.value
                if (cur.endReached || cur.cursor == null) return
                val generation = coordinator.generation
                meta.update { it.copy(loadingMore = true, error = null) }
                val r = api.transactions(query(cur.cursor))
                if (coordinator.generation != generation) {
                    // Cleared meanwhile: the old data owner's rows; the clear's stale tick reloads the first page.
                    meta.update { it.copy(loadingMore = false) }
                    return@withLock
                }
                when (r) {
                    is ApiResult.Ok -> {
                        val rows = r.value.items.map { it.toDomain() }
                        store.putAll(rows)
                        meta.update {
                            it.copy(
                                ids = (it.ids + rows.map { t -> t.id }).distinct(),
                                cursor = r.value.nextCursor,
                                endReached = r.value.nextCursor == null,
                                loadingMore = false,
                            )
                        }
                    }
                    is ApiResult.Err -> meta.update { it.copy(loadingMore = false, error = r.error) }
                }
            }
        }

        private fun query(cursor: String?) = filter.toQuery(cursor)
    }

    override suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary> =
        api.transactionSummary(filter.toQuery(cursor = null)).map { TransactionSummary(it.count, Money(it.totalCents), it.excludedCount) }
}

internal fun TransactionFilter.toQuery(cursor: String?) = TransactionQuery(
    month = month?.toString(),
    from = from?.toString(),
    to = to?.toString(),
    category = categoryId,
    accountId = accountId,
    labelId = labelId,
    needsReview = needsReview,
    pending = pending,
    search = search,
    overview = if (overviewOnly) true else null,
    spending = if (spendingOnly) true else null,
    limit = pageSize,
    cursor = cursor,
)
