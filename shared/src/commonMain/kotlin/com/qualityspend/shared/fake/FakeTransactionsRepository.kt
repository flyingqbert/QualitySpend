package com.qualityspend.shared.fake

import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.repo.BulkOutcome
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.BulkUndo
import com.qualityspend.shared.repo.BulkUndone
import com.qualityspend.shared.repo.TransactionSummary
import com.qualityspend.shared.repo.applyTo
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.ReviewQueue
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionsRepository
import com.qualityspend.shared.repo.matches
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** [pageSize] null: every row is on one page. */
internal class FakePager(private val b: FakeBackend, override val filter: TransactionFilter, private val pageSize: Int? = null) : TransactionPager {
    private var depth = pageSize ?: Int.MAX_VALUE
    private val flow = MutableStateFlow(compute())
    override val state: StateFlow<PagedState> = flow.asStateFlow()
    private fun compute(): PagedState {
        val all = b.txnsFor(filter).filter { t -> filter.matches(t) { id -> b.labels.value.firstOrNull { it.id == id }?.name } }
        return PagedState(items = all.take(depth), endReached = all.size <= depth, loaded = true)
    }
    fun publish() { flow.value = compute() }
    fun reload() {
        if (!keepDepth && pageSize != null) depth = pageSize
        publish()
    }
    override suspend fun refresh() = reload()
    override suspend fun loadMore() {
        if (pageSize == null || flow.value.endReached) return
        depth += pageSize
        publish()
    }
    override var keepDepth: Boolean = false
}

internal class FakeTransactionsRepository(private val b: FakeBackend) : TransactionsRepository {
    private val pagers = mutableListOf<FakePager>()
    private val queue = FakePager(b, TransactionFilter(needsReview = true))
    private val queueFlow = MutableStateFlow(ReviewQueue(queue.state.value.items))
    override val reviewQueue: StateFlow<ReviewQueue> = queueFlow.asStateFlow()
    private var order: List<String> = queue.state.value.items.map { it.id }

    init {
        b.onTxnsChanged { publish() }
        b.onListsReload { pagers.forEach { it.reload() } }
    }

    private fun publish() {
        pagers.forEach { it.publish() }
        queue.publish()
        queueFlow.value = ReviewQueue(queue.state.value.items)
    }

    override suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary> {
        b.arrive(FakeCall.Summary)
        b.takeFailure()?.let { return ApiResult.Err(it) }
        // Like the server: every match (no paging); excluded rows counted, not added.
        val rows = matching(filter)
        return ok(TransactionSummary(rows.size, Money(rows.filterNot { it.excluded }.sumOf { it.amount.cents }), rows.count { it.excluded }))
    }
    private fun matching(filter: TransactionFilter): List<Transaction> =
        b.txnsFor(filter).filter { t -> filter.matches(t) { id -> b.labels.value.firstOrNull { it.id == id }?.name } }

    override fun pager(filter: TransactionFilter): TransactionPager = FakePager(b, filter, b.txnPageSize).also { pagers += it }
    override fun observe(id: String): Flow<Transaction?> = b.txns.map { l -> l.firstOrNull { it.id == id } }.distinctUntilChanged()
    override suspend fun get(id: String): ApiResult<Transaction> =
        b.txns.value.firstOrNull { it.id == id }?.let { ok(it) } ?: ApiResult.Err(AppError.NotFound())

    override suspend fun refreshReviewQueue() = publish()
    override fun nextToReview(afterId: String, skip: (Transaction) -> Boolean): Transaction? {
        val visible = queueFlow.value.items.filter { it.id != afterId && !skip(it) }
        if (visible.isEmpty()) return null
        val pos = order.indexOf(afterId)
        return visible.firstOrNull { order.indexOf(it.id) > pos } ?: visible.first()
    }

    private fun edit(id: String, f: (Transaction) -> Transaction): ApiResult<Transaction> {
        b.bulk.edited(listOf(id))
        return b.updateTxn(id, f)
    }

    override suspend fun categorize(id: String, categoryId: String?, markReviewed: Boolean) = edit(id) {
        it.copy(categoryId = categoryId, categorySource = CategorySource.Manual, splits = emptyList(), needsReview = if (markReviewed) false else it.needsReview)
    }
    override suspend fun markReviewed(id: String, reviewed: Boolean) = edit(id) { it.copy(needsReview = !reviewed) }
    override suspend fun setLabels(id: String, labelIds: List<String>) = edit(id) { it.copy(labelIds = labelIds) }
    override suspend fun setNote(id: String, note: String) = edit(id) { it.copy(note = note.trim().ifEmpty { null }) }
    override suspend fun setExcluded(id: String, excluded: Boolean) = edit(id) { it.copy(excluded = excluded) }
    override suspend fun setSplits(id: String, splits: List<Split>): ApiResult<Transaction> {
        val t = b.txns.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        val bal = splitBalance(t.amount, splits.map { it.amount })
        if (splits.isNotEmpty() && !bal.fullyAllocated) {
            return ApiResult.Err(AppError.SplitMismatch("Split lines add up to ${bal.allocated.format()} but the transaction is ${t.amount.format()}"))
        }
        return edit(id) { it.copy(splits = splits) }
    }
    override suspend fun restore(previous: Transaction) = edit(previous.id) { previous }
    override val openBulkUndo: StateFlow<BulkUndo?> = b.bulk.open

    override suspend fun bulkUpdate(target: BulkTarget, change: BulkChange): ApiResult<BulkOutcome> {
        val save = b.bulk.begin((target as? BulkTarget.Rows)?.ids)
        fun refused(e: AppError): ApiResult<BulkOutcome> {
            b.bulk.finish(save)
            return ApiResult.Err(e)
        }
        b.arrive(FakeCall.BulkSave)
        b.takeFailure()?.let { return refused(it) }
        val rows = when (target) {
            is BulkTarget.Rows -> {
                val ids = target.ids.toSet()
                b.txns.value.filter { it.id in ids }.also { if (it.size < ids.size) return refused(AppError.NotFound(BulkDisplay.ROWS_GONE)) }
            }
            is BulkTarget.Matching -> matching(target.filter).also {
                if (it.size != target.expectedCount) {
                    val now = if (it.size == 1) "1 transaction matches" else "${it.size} transactions match"
                    return refused(AppError.CountChanged("The list changed: $now now, not ${target.expectedCount}. Check it and try again."))
                }
            }
        }
        val category = change is BulkChange.SetCategory
        val changed = if (category) rows.filterNot { it.isSplit } else rows
        val previous = changed.map {
            TransactionSnapshotDto(it.id, it.categoryId, it.categorySource.wire, null, it.excluded, it.needsReview, it.labelIds)
        }
        put(changed.associate { it.id to change.applyTo(it) })
        val undo = b.bulk.finish(save, if (previous.isEmpty()) null else BulkUndo(previous, reload = target is BulkTarget.Matching))
        return ok(BulkOutcome(changed.size, if (category) changed.count { it.needsReview } else 0, rows.size - changed.size, undo))
    }

    override suspend fun undoBulk(undo: BulkUndo): ApiResult<BulkUndone> {
        if (!b.bulk.take(undo)) return ApiResult.Err(AppError.NotFound(BulkDisplay.UNDO_CLOSED))
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val snapshots = undo.previous.associateBy { it.id }
        val back = b.txns.value.filter { it.id in snapshots }.associate { it.id to snapshots.getValue(it.id).applyTo(it) }
        put(back)
        return ok(BulkUndone(back.size, snapshots.size - back.size))
    }

    private fun put(rows: Map<String, Transaction>) {
        b.txns.update { l -> l.map { rows[it.id] ?: it } }
        b.txnsChanged()
    }
}
