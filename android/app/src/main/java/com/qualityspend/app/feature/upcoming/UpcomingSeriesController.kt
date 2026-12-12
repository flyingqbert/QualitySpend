package com.qualityspend.app.feature.upcoming

import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.UpcomingDisplay
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.UpcomingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * The series sheet and its writes, for whichever screen hosts it (Overview's card, the Upcoming screen): open a series,
 * load its newest charges, "Not recurring" (closes the sheet; the snackbar offers Undo), Undo and "Bring back". The
 * repository updates optimistically and rolls back; a failed write shows `AppError.message` here.
 */
class UpcomingSeriesController(private val repo: UpcomingRepository, private val scope: CoroutineScope) {
    private data class Open(val id: String, val charges: Loadable<List<Transaction>> = Loadable(loading = true))

    private val open = MutableStateFlow<Open?>(null)
    private val _message = MutableStateFlow<UiMessage?>(null)
    /** Snackbar text; "Not recurring" carries an [UpcomingUndo]. */
    val message: StateFlow<UiMessage?> = _message.asStateFlow()
    private var chargesJob: Job? = null
    /**
     * Not recurring, Undo and Bring back reach the server one at a time, in the order they were tapped: an Undo tapped
     * while its dismiss is still in flight waits for it, so the restore can't arrive first (and be undone by it).
     */
    private val writes = Mutex()

    /** The open sheet; null when closed, or when its series left the list. */
    fun sheet(
        today: Flow<LocalDate>,
        categoryName: (String?) -> String,
        labelName: (String) -> String?,
        vararg names: Flow<*>,
    ): Flow<UpcomingSheetUiState?> = combine(listOf(open, repo.list, today) + names) { values ->
        @Suppress("UNCHECKED_CAST")
        val o = values[0] as Open?
        val list = (values[1] as Loadable<com.qualityspend.shared.model.UpcomingList>).value
        o?.let { com.qualityspend.shared.display.upcomingSheet(list, it.id, values[2] as LocalDate, it.charges, categoryName, labelName) }
    }

    fun open(id: String) {
        open.value = Open(id)
        loadCharges(id)
    }

    fun close() {
        chargesJob?.cancel()
        open.value = null
    }

    fun retryCharges() {
        open.value?.id?.let(::loadCharges)
    }

    private fun loadCharges(id: String) {
        chargesJob?.cancel()
        open.update { o -> if (o?.id == id) o.copy(charges = Loadable(o.charges.value, loading = true)) else o }
        chargesJob = scope.launch {
            val r = repo.charges(id)
            open.update { o ->
                if (o?.id != id) o
                else o.copy(
                    charges = when (r) {
                        is ApiResult.Ok -> Loadable(r.value)
                        is ApiResult.Err -> Loadable(o.charges.value, error = r.error)
                    },
                )
            }
        }
    }

    /** "Not recurring": the sheet closes, the row collapses out, and the snackbar offers Undo at once. */
    fun notRecurring(id: String) {
        val merchant = repo.list.value.value?.item(id)?.merchant ?: return
        close()
        _message.value = UiMessage(UiText.Plain(UpcomingDisplay.dismissedMessage(merchant)), undo = UpcomingUndo(id))
        scope.launch {
            val r = writes.withLock { repo.dismiss(id) }
            if (r is ApiResult.Err) _message.value = UiMessage.writeFailed(r.error)
        }
    }

    /** The snackbar's Undo: the row comes back where it was. */
    fun undo(token: Any) {
        val id = (token as? UpcomingUndo)?.id ?: return
        scope.launch {
            val r = writes.withLock { repo.restore(id) }
            if (r is ApiResult.Err) _message.value = UiMessage.writeFailed(r.error)
        }
    }

    /** "Bring back" a merchant hidden earlier. */
    fun bringBack(id: String) {
        val merchant = repo.list.value.value?.dismissed?.firstOrNull { it.id == id }?.merchant ?: return
        scope.launch {
            _message.value = when (val r = writes.withLock { repo.restore(id) }) {
                is ApiResult.Ok -> UiMessage(UiText.Plain(UpcomingDisplay.restoredMessage(merchant)))
                is ApiResult.Err -> UiMessage.writeFailed(r.error)
            }
        }
    }

    fun messageShown() {
        _message.value = null
    }
}
