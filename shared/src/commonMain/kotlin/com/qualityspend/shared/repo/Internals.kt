package com.qualityspend.shared.repo

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Transaction
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.yearMonth

/**
 * Glue between repositories: after a write succeeds anywhere, derived data (budgets, overview) is
 * refreshed in the background; on sign-out every cache is dropped.
 */
internal class CacheCoordinator {
    private val changeListeners = mutableListOf<() -> Unit>()
    private val clearListeners = mutableListOf<() -> Unit>()

    fun onDataChanged(listener: () -> Unit) { changeListeners += listener }
    fun onClear(listener: () -> Unit) { clearListeners += listener }

    /** Something that feeds budgets or the overview changed on the server. */
    fun dataChanged() = changeListeners.toList().forEach { it() }

    /**
     * Bumped by [clearAll] (sign-out, joining or leaving a family). A load that started before a clear belongs to the
     * old data owner, so it must not write its result back: see [loadFrom] and the transaction pagers.
     */
    @Volatile var generation = 0
        private set

    fun clearAll() {
        generation++
        clearListeners.toList().forEach { it() }
    }
}

/**
 * Guides this person closed since `me` loaded: seen here at once, whatever the server's copy says until the save lands
 * (or fails: then the guide stays closed for this session).
 */
internal class SeenGuides(coordinator: CacheCoordinator) {
    private val here = MutableStateFlow<Set<String>>(emptySet())
    private val listeners = mutableListOf<() -> Unit>()

    init { coordinator.onClear { here.value = emptySet() } }

    fun onSeen(listener: () -> Unit) { listeners += listener }

    fun add(guide: String) {
        here.update { it + guide }
        listeners.toList().forEach { it() }
    }

    /** [me] with them. An older server's null stays null. */
    fun applyTo(me: Me): Me = me.seenGuides?.let { seen -> me.copy(seenGuides = (seen + here.value).distinct()) } ?: me
}

internal data class TxnChange(val before: Transaction?, val after: Transaction?) {
    val id: String get() = (after ?: before)!!.id
}

/** The one in-memory copy of every transaction the app has seen. Lists hold ids and read rows from here. */
internal class TransactionStore {
    val cache = MutableStateFlow<Map<String, Transaction>>(emptyMap())
    /** Bumped when server-side changes may have touched many rows (rule applied, sync, merge). */
    val staleTicks = MutableStateFlow(0)
    private val listeners = mutableListOf<(TxnChange) -> Unit>()
    /** The bulk change that can still be undone; every edit that starts is reported to it. */
    val bulk = BulkUndoTracker()
    /** Bumped when a list has reloaded: rows it had before may be gone from it. */
    val reloads = MutableStateFlow(0)

    fun onChange(listener: (TxnChange) -> Unit) { listeners += listener }

    fun putAll(list: List<Transaction>) {
        if (list.isEmpty()) return
        cache.update { m -> m + list.associateBy { it.id } }
    }

    /** Replaces one row and tells listeners (overview counts, review queue) what changed. */
    fun replace(before: Transaction?, after: Transaction?) {
        val id = (after ?: before)?.id ?: return
        cache.update { m -> if (after == null) m - id else m + (id to after) }
        val change = TxnChange(before, after)
        listeners.toList().forEach { it(change) }
    }

    /**
     * Applies [f] to the cached rows among [ids] at once and returns what changed. [notify] false: listeners already
     * heard of this change (it's being put on again over reloaded rows).
     */
    fun edit(ids: Collection<String>, notify: Boolean = true, f: (Transaction) -> Transaction): List<TxnChange> {
        while (true) {
            val rows = cache.value
            val changes = ids.mapNotNull { id ->
                val before = rows[id] ?: return@mapNotNull null
                f(before).takeIf { it != before }?.let { TxnChange(before, it) }
            }
            if (changes.isEmpty()) return changes
            if (!cache.compareAndSet(rows, rows + changes.associate { it.after!!.id to it.after })) continue
            if (notify) changes.forEach { c -> listeners.toList().forEach { it(c) } }
            return changes
        }
    }

    operator fun get(id: String): Transaction? = cache.value[id]

    fun markStale() = staleTicks.update { it + 1 }
    fun clear() { bulk.allEdited(); cache.value = emptyMap(); markStale() }
}

/**
 * Whether [t] still belongs in a list with this filter, so optimistic edits move rows in and out.
 * [labelName] resolves label ids so search matches label names too; null = don't re-check the
 * search here (server-paged lists: the server already searched merchant, note and label names).
 */
internal fun TransactionFilter.matches(t: Transaction, labelName: ((String) -> String?)? = null): Boolean {
    month?.let { if (t.date.yearMonth != it) return false }
    // Accounts aren't checked: the server already left out the ones that don't count, and an edit can't change that.
    if (spendingOnly && (t.excluded || !t.countsInSpending)) return false
    from?.let { if (t.date < it) return false }
    to?.let { if (t.date > it) return false }
    categoryId?.let { c ->
        if (c == Category.UNCATEGORIZED_ID) {
            if (!t.isUncategorized) return false
        } else {
            // What's counted under a split purchase is its lines, not the category it had before.
            val own = t.categoryId == c && !(spendingOnly && t.isSplit)
            if (!own && t.splits.none { it.categoryId == c }) return false
        }
    }
    accountId?.let { if (t.accountId != it) return false }
    labelId?.let { if (it !in t.labelIds) return false }
    needsReview?.let { if (t.needsReview != it) return false }
    pending?.let { if (t.pending != it) return false }
    if (labelName != null) {
        search?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
            val hit = t.merchant.contains(q, ignoreCase = true) || t.note?.contains(q, ignoreCase = true) == true || t.labelIds.any { id -> labelName(id)?.contains(q, ignoreCase = true) == true }
            if (!hit) return false
        }
    }
    return true
}

/** Newest first, the server's order. */
internal val transactionOrder = compareByDescending<Transaction> { it.date }.thenBy { it.bankOrder }.thenByDescending { it.id }

internal fun <T> MutableStateFlow<Loadable<T>>.startLoading() = update { it.copy(loading = true, error = null) }
internal fun <T> MutableStateFlow<Loadable<T>>.loaded(value: T) { this.value = Loadable(value) }
internal fun <T> MutableStateFlow<Loadable<T>>.failed(error: AppError) = update { it.copy(loading = false, error = error) }

/**
 * A repository refresh: marks this flow loading, runs [call], then stores its value or error. Returns [call]'s result.
 * If the caches were cleared while [call] ran ([CacheCoordinator.generation] moved), the result is old data and isn't
 * stored: the clear already reset this flow.
 */
internal suspend fun <T> MutableStateFlow<Loadable<T>>.loadFrom(
    coordinator: CacheCoordinator,
    call: suspend () -> ApiResult<T>,
): ApiResult<T> {
    val generation = coordinator.generation
    startLoading()
    return call().also { r ->
        if (coordinator.generation != generation) return@also
        when (r) {
            is ApiResult.Ok -> loaded(r.value)
            is ApiResult.Err -> failed(r.error)
        }
    }
}
