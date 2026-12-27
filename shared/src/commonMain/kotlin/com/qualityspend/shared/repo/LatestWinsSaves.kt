package com.qualityspend.shared.repo

import com.qualityspend.shared.core.ApiResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serialized, latest-wins saves of one value per key (a 529 plan per account; design/529-projection/projection.md §7.2).
 *
 * Web twin: web/src/data/latestWins.ts — change both.
 *
 * - Optimistic: [save] shows the new value at once.
 * - One save in flight per key; an edit made while one is in flight replaces the single queued save (only the newest is
 *   sent next). Each edit gets a generation number.
 * - The last **confirmed** value (from the last successful response, or what was shown when nothing was pending) is
 *   kept. A failure rolls back to it only when nothing newer is queued or in flight; otherwise the newer save settles
 *   the state and this one reports nothing.
 */
internal class LatestWinsSaves<V> {
    private class Slot<V>(var confirmed: V, var latest: V) {
        val send = Mutex()
        var generation = 0L
        var pending = 0
        /** [version] when this key last showed a value (an edit, a rollback or a confirmation). */
        var touched = 0L
    }

    private val book = Mutex()
    private val slots = HashMap<String, Slot<V>>()
    /** Bumped each time any key shows a value: a refresh compares it with the stamp it took before fetching. */
    private var version = 0L

    /** Take before fetching; pass to [commit] with the fetched data. */
    suspend fun stamp(): Long = book.withLock { version }

    /**
     * Commits a refresh fetched after [since], atomically with every save's bookkeeping: [block] gets the keys whose
     * on-screen value must stay (a save is pending, or one showed a value after the fetch started, so the server's copy
     * may be older) and writes the merged data.
     */
    suspend fun <T> commit(since: Long, block: suspend (keep: Set<String>) -> T): T = book.withLock {
        block(slots.filterValues { it.pending > 0 || it.touched > since }.keys)
    }

    private fun Slot<V>.showing(show: (V) -> Unit, value: V) {
        touched = ++version
        show(value)
    }

    /**
     * Saves [value] for [key]. [shown] is what's on screen now (it becomes the confirmed value when nothing is pending);
     * [show] puts a value on screen; [send] makes the request; [onConfirmed] runs with the server's answer when this
     * save is the newest (so it can replace the optimistic copy).
     *
     * Returns Err only when this save failed and was rolled back; a save replaced by a newer one (never sent, or failed
     * with a newer one pending) returns Ok: the newer save reports for both.
     */
    suspend fun <R> save(
        key: String,
        value: V,
        shown: V,
        show: (V) -> Unit,
        send: suspend (V) -> ApiResult<R>,
        confirmedFrom: (R) -> V,
        onConfirmed: (R) -> Unit,
    ): ApiResult<Unit> {
        val (slot, generation) = book.withLock {
            val s = slots.getOrPut(key) { Slot(shown, shown) }
            if (s.pending == 0) s.confirmed = shown
            s.pending++
            s.latest = value
            s.showing(show, value)
            s to ++s.generation
        }
        val result = slot.send.withLock {
            if (book.withLock { generation != slot.generation }) null else send(value)
        }
        return book.withLock {
            slot.pending--
            val newest = generation == slot.generation
            when (result) {
                null -> ApiResult.Ok(Unit)
                is ApiResult.Ok -> {
                    slot.confirmed = confirmedFrom(result.value)
                    if (newest) {
                        slot.touched = ++version
                        onConfirmed(result.value)
                    }
                    ApiResult.Ok(Unit)
                }
                is ApiResult.Err -> if (newest) {
                    slot.showing(show, slot.confirmed)
                    result
                } else {
                    ApiResult.Ok(Unit)
                }
            }
        }
    }
}
