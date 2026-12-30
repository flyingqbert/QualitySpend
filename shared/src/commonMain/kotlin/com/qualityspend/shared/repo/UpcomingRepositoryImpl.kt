package com.qualityspend.shared.repo

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.DismissedSeries
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.toDomain
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * Reads [clock] every [every] and emits when the date changes, so it fires within [every] of local midnight (and after
 * a time zone change or the device waking). Cold: it only runs while collected.
 */
class ClockDateTicker(private val clock: AppClock, private val every: Duration = 30.seconds) : LocalDateTicker {
    override val dates: Flow<LocalDate> = flow {
        while (true) {
            emit(clock.today())
            delay(every)
        }
    }.distinctUntilChanged()
}

/** [clock]'s date, once: the fakes' fixed day never changes. */
class FixedDateTicker(private val clock: AppClock) : LocalDateTicker {
    override val dates: Flow<LocalDate> = flow { emit(clock.today()) }
}

internal class UpcomingRepositoryImpl(
    private val api: QualitySpendApi,
    private val clock: AppClock,
    private val ticker: LocalDateTicker,
    private val store: TransactionStore,
    private val coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
) : UpcomingRepository {
    private val state = MutableStateFlow(Loadable<UpcomingList>())
    override val list: StateFlow<Loadable<UpcomingList>> = state.asStateFlow()

    /**
     * Bumped by every dismiss and restore. A fetch that started before one doesn't overwrite its optimistic list.
     * Written only under [editLock], together with the optimistic change or the fetch's write, so the two can't interleave.
     */
    @Volatile private var edits = 0
    private val editLock = Mutex()
    /** A fetch's list was dropped because an edit was under way; the edit refetches when it ends. */
    @Volatile private var dropped = false
    /** Rows hidden on this device and where they sat, so Undo puts them back in place before the refetch. */
    private val hiddenRows = MutableStateFlow<Map<String, Pair<Int, UpcomingCharge>>>(emptyMap())
    private var pending: Job? = null
    /** The date a fetch is under way for, so a second watcher or tick doesn't start the same fetch again. */
    @Volatile private var fetchingFor: LocalDate? = null

    init {
        coordinator.onClear {
            pending?.cancel()
            state.value = Loadable()
            hiddenRows.value = emptyMap()
        }
        coordinator.onDataChanged {
            // Labels, syncs, rules: series may have come or gone. Coalesce bursts into one fetch.
            if (state.value.value == null) return@onDataChanged
            pending?.cancel()
            pending = scope.launch { fetch() }
        }
        // While someone shows the list: refetch as soon as the device's date moves past the list's.
        scope.launch {
            state.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                if (watched) ticker.dates.collect { day -> if (isStale(day) && fetchingFor != day) fetch() }
            }
        }
    }

    override fun isStale(localToday: LocalDate): Boolean = state.value.value?.let { !it.isFreshFor(localToday) } ?: false

    override suspend fun refresh(): ApiResult<UpcomingList> = fetch()

    override suspend fun refreshIfStale(): ApiResult<UpcomingList>? =
        if (state.value.value == null || isStale(clock.today())) fetch() else null

    override suspend fun charges(id: String): ApiResult<List<Transaction>> =
        api.upcomingCharges(id, clock.today().toString()).map { list -> list.map { it.toDomain() }.also(store::putAll) }

    override suspend fun dismiss(id: String): ApiResult<Unit> {
        var index = -1
        var row: UpcomingCharge? = null
        val edit = editLock.withLock {
            val before = state.value.value
            index = before?.items?.indexOfFirst { it.id == id } ?: -1
            row = before?.items?.getOrNull(index)
            row?.let { r ->
                hiddenRows.update { it + (id to (index to r)) }
                put { l ->
                    l.copy(
                        items = l.items.filterNot { it.id == id },
                        dismissed = (l.dismissed.filterNot { it.id == id } + DismissedSeries(id, r.merchant)).sortedBy { it.merchant.lowercase() },
                    )
                }
            }
            ++edits
        }
        val hiddenRow = row
        return when (val r = api.dismissUpcoming(id)) {
            is ApiResult.Ok -> {
                fetchAfter(edit, always = true)
                ApiResult.Ok(Unit)
            }
            is ApiResult.Err -> {
                // Back in place, unless something newer (a refetch, an Undo) already settled it.
                if (hiddenRow != null) {
                    hiddenRows.update { it - id }
                    put { l ->
                        if (l.items.any { it.id == id }) l
                        else l.copy(items = l.items.insertAt(index, hiddenRow), dismissed = l.dismissed.filterNot { it.id == id })
                    }
                }
                // A stale id (404): the series was re-keyed or is gone. The fresh list shows what's there now.
                fetchAfter(edit, always = r.error is AppError.NotFound)
                r
            }
        }
    }

    override suspend fun restore(id: String): ApiResult<Unit> {
        val wasDismissed = state.value.value?.dismissed?.firstOrNull { it.id == id }
        val hidden = hiddenRows.value[id]
        val edit = editLock.withLock {
            put { l ->
                l.copy(
                    items = if (hidden != null && l.items.none { it.id == id }) l.items.insertAt(hidden.first, hidden.second) else l.items,
                    dismissed = l.dismissed.filterNot { it.id == id },
                )
            }
            ++edits
        }
        return when (val r = api.restoreUpcoming(id)) {
            is ApiResult.Ok -> {
                hiddenRows.update { it - id }
                // Restoring labels the charges that came while it was hidden (so a bulk Undo could take that label off).
                store.bulk.allEdited()
                store.markStale()
                fetchAfter(edit, always = true)
                ApiResult.Ok(Unit)
            }
            is ApiResult.Err -> {
                put { l ->
                    l.copy(
                        items = if (hidden != null) l.items.filterNot { it.id == id } else l.items,
                        dismissed = if (wasDismissed != null && l.dismissed.none { it.id == id }) (l.dismissed + wasDismissed).sortedBy { it.merchant.lowercase() } else l.dismissed,
                    )
                }
                fetchAfter(edit, always = r.error is AppError.NotFound)
                r
            }
        }
    }

    /** After an edit ends: refetch for the server's total and card rows ([always]), or because a fetch was dropped. */
    private suspend fun fetchAfter(edit: Int, always: Boolean) {
        if (edit != edits) return // a newer edit is under way and will refetch itself
        if (always || dropped) fetch()
    }

    /**
     * GET /v1/upcoming for the device's date. Keeps the cached list on failure (with the error). Its list is dropped
     * when an edit started meanwhile (the edit refetches when it ends) or the caches were cleared.
     */
    private suspend fun fetch(): ApiResult<UpcomingList> {
        val generation = coordinator.generation
        val edit = edits
        val day = clock.today()
        state.update { it.copy(loading = true, error = null) }
        fetchingFor = day
        val r = try {
            api.upcoming(day.toString()).map { it.toDomain() }
        } catch (e: CancellationException) {
            state.update { it.copy(loading = false) }
            throw e
        } finally {
            if (fetchingFor == day) fetchingFor = null
        }
        if (coordinator.generation != generation) return r
        when (r) {
            is ApiResult.Ok -> editLock.withLock {
                if (edit == edits) {
                    dropped = false
                    state.value = Loadable(r.value)
                } else {
                    dropped = true
                    state.update { it.copy(loading = false) }
                }
            }
            is ApiResult.Err -> state.update { it.copy(loading = false, error = r.error) }
        }
        return r
    }

    private fun put(f: (UpcomingList) -> UpcomingList) = state.update { s -> s.copy(value = s.value?.let(f)) }

    private fun <T> List<T>.insertAt(index: Int, item: T): List<T> = toMutableList().apply { add(index.coerceIn(0, size), item) }
}
