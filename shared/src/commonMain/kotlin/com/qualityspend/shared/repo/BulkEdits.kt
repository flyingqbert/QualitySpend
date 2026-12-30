package com.qualityspend.shared.repo

import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Transaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What this does to one row, as the server does it: a category skips split purchases, and marks the others reviewed. */
internal fun BulkChange.applyTo(t: Transaction): Transaction = when (this) {
    is BulkChange.SetCategory ->
        if (t.isSplit) t else t.copy(categoryId = categoryId, categorySource = CategorySource.Manual, needsReview = false)
    is BulkChange.AddLabel -> if (labelId in t.labelIds) t else t.copy(labelIds = t.labelIds + labelId)
    is BulkChange.RemoveLabel -> t.copy(labelIds = t.labelIds - labelId)
}

/** [t] with everything a bulk change can touch put back as [this] says. */
internal fun TransactionSnapshotDto.applyTo(t: Transaction): Transaction = t.copy(
    categoryId = categoryId,
    categorySource = CategorySource.parse(categorySource),
    excluded = excluded,
    needsReview = needsReview,
    labelIds = labelIds,
)

/** The list's filter as a bulk body ("Select all 214 matching"): the same rows the list and its `summary` count. */
internal fun TransactionFilter.toBulkFilter() = TransactionFilterDto(
    month = month?.toString(),
    from = from?.toString(),
    to = to?.toString(),
    category = listOfNotNull(categoryId),
    accountId = accountId,
    labelId = labelId,
    needsReview = needsReview,
    pending = pending,
    search = search,
    overview = overviewOnly,
    spending = spendingOnly,
)

/** Rows edited while a bulk save (or its Undo) was under way, by anything but that save. [all]: could be any row. */
internal data class EditedRows(val ids: Set<String> = emptySet(), val all: Boolean = false) {
    operator fun contains(id: String) = all || id in ids
}

/**
 * The bulk change that can still be undone, and which rows were edited since each bulk save under way began.
 * `/restore` puts category, review state and labels back together, so an Undo offered after a newer edit of one of its
 * rows would wipe that edit: every edit is reported here ([edited], [allEdited]) and closes it.
 *
 * Safe from several threads (iOS): an edit is recorded in the saves first and closes the open Undo second, while
 * [finish] opens the Undo first and reads the save's edits second, so one of the two always sees the other.
 */
internal class BulkUndoTracker {
    /** One bulk save under way (compared by identity). */
    class Save

    private val _open = MutableStateFlow<BulkUndo?>(null)
    val open: StateFlow<BulkUndo?> = _open.asStateFlow()
    private val saves = MutableStateFlow<Map<Save, EditedRows>>(emptyMap())

    /** A person's edit of [ids] started. */
    fun edited(ids: Collection<String>) {
        saves.update { m -> m.mapValues { (_, e) -> e.copy(ids = e.ids + ids) } }
        _open.update { u -> u?.takeIf { it.previous.none { p -> p.id in ids } } }
    }

    /** Any row may have changed: a rule run over past purchases, a category merge, sign-out. */
    fun allEdited() {
        saves.update { m -> m.mapValues { (_, e) -> e.copy(all = true) } }
        _open.value = null
    }

    /** A bulk save starts: to every other one it's an edit of [ids] (null = of rows only the server knows). */
    fun begin(ids: Collection<String>?): Save {
        if (ids == null) allEdited() else edited(ids)
        return Save().also { s -> saves.update { it + (s to EditedRows()) } }
    }

    /** What else has been edited since [save] began. */
    fun editedSince(save: Save): EditedRows = saves.value[save] ?: EditedRows(all = true)

    /** [save] is done. Opens [undo] unless one of its rows was edited meanwhile; returns it if it's open. */
    fun finish(save: Save, undo: BulkUndo? = null): BulkUndo? {
        if (undo != null) _open.value = undo
        val edited = editedSince(save)
        saves.update { it - save }
        if (undo == null) return null
        if (undo.previous.any { it.id in edited }) {
            _open.compareAndSet(undo, null)
            return null
        }
        return undo
    }

    /** Undo was tapped: true once, and only while [undo] is still open. */
    fun take(undo: BulkUndo): Boolean = _open.compareAndSet(undo, null)
}
