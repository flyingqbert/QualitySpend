package com.qualityspend.shared.display

import com.qualityspend.shared.model.Label
import com.qualityspend.shared.repo.BulkTarget
import com.qualityspend.shared.repo.PagedState

/**
 * Selecting several purchases on Transactions (design/multi-select/plan.md §2–3); null in the app's state = not
 * selecting. Pure, and the phones' port of the web's `selection.ts`.
 *
 * Ticks count only under the [filters] they were made with: another filter shows none, and coming back to the first one
 * before ticking anything brings them back. [allMatching]: everything the filters match, loaded or not ([ids] then don't
 * matter). [shownFor]: the last filter whose list had rows. [goneSaid]: a refused save just said some rows are gone, so the
 * reload that unticks them says nothing more ([restored]).
 */
data class TransactionSelection(
    val filters: TxnFilters,
    val ids: Set<String> = emptySet(),
    val allMatching: Boolean = false,
    val shownFor: TxnFilters? = null,
    val goneSaid: Boolean = false,
) {
    /**
     * A row was tapped. [loaded]: the shown rows' ids, in order. Unticking one of all matching leaves the loaded rows
     * minus that one (the server has no "all except"), and says so.
     */
    fun toggle(id: String, filters: TxnFilters, loaded: List<String>): SelectionToggle {
        val now = under(filters).copy(goneSaid = false)
        if (now.allMatching) {
            val rest = loaded.filter { it != id }.toSet()
            return SelectionToggle(now.copy(ids = rest, allMatching = false), rest.size.takeIf { it > 0 }?.let(BulkDisplay::onlyLoadedSelected))
        }
        return SelectionToggle(now.copy(ids = if (id in now.ids) now.ids - id else now.ids + id), null)
    }

    /** The select-all button was tapped. */
    fun apply(offer: SelectAllOffer, filters: TxnFilters, loaded: List<String>): TransactionSelection {
        val now = under(filters).copy(goneSaid = false)
        return when (offer) {
            is SelectAllOffer.Shown -> now.copy(ids = loaded.toSet(), allMatching = false)
            is SelectAllOffer.Matching -> now.copy(ids = loaded.toSet(), allMatching = true)
            is SelectAllOffer.Clear -> now.copy(ids = emptySet(), allMatching = false)
            is SelectAllOffer.Note -> this
        }
    }

    /**
     * Call on every list change, with that list's own filter. Null = end selecting: the list he was selecting in had rows
     * and is empty now. Ticks missing from a loaded, error-free list are dropped, with a message; never while it's loading
     * or failed, and never for another filter's list.
     */
    fun settled(filters: TxnFilters, paged: PagedState): SelectionToggle? {
        if (!paged.loaded || paged.loading || paged.error != null) return SelectionToggle(this, null)
        val shown = if (paged.items.isNotEmpty()) copy(shownFor = filters) else this
        if (filters != this.filters) return SelectionToggle(shown, null)
        if (paged.items.isEmpty() && paged.endReached && shownFor == filters) return null
        if (allMatching) return SelectionToggle(shown, null)
        val loaded = paged.items.mapTo(HashSet()) { it.id }
        val kept = ids.filterTo(LinkedHashSet()) { it in loaded }
        val gone = ids.size - kept.size
        if (gone == 0) return SelectionToggle(shown, null)
        return SelectionToggle(shown.copy(ids = kept, goneSaid = false), BulkDisplay.noLongerInList(gone).takeUnless { goneSaid })
    }

    /**
     * This selection back after a refused save, over the list as it is now; null = that list is empty, so selecting has
     * ended. [rowsGone]: the refusal (`AppError.NotFound`) already told him, so the ticks that go say nothing, now or when
     * the list reloads.
     */
    fun restored(filters: TxnFilters, paged: PagedState, rowsGone: Boolean): TransactionSelection? {
        val back = settled(filters, paged)?.selection ?: return null
        return back.copy(goneSaid = rowsGone && back.ids.size == ids.size)
    }

    /** Ask the server how many match ([MatchingCount]): there may be more than are loaded, or all of them are selected. */
    fun needsCount(filters: TxnFilters, paged: PagedState): Boolean =
        paged.loaded && (!paged.endReached || under(filters).allMatching)

    /** The selection as it is under [filters]: a different one starts over. */
    internal fun under(filters: TxnFilters): TransactionSelection =
        if (filters == this.filters) this else TransactionSelection(filters, shownFor = shownFor)
}

/** [message]: a line to show once ("Only the 49 loaded rows are selected now."), or null. */
data class SelectionToggle(val selection: TransactionSelection, val message: String?)

/** What the select-all button does now. */
sealed interface SelectAllOffer {
    val text: String

    /** Ticks the loaded rows. */
    data class Shown(override val text: String) : SelectAllOffer
    /** Selects everything the filters match, loaded or not. */
    data class Matching(override val text: String) : SelectAllOffer
    data class Clear(override val text: String) : SelectAllOffer
    /** More match than one change can touch: text, not a button. */
    data class Note(override val text: String) : SelectAllOffer
}

/** The server's count for one filter (`summary(filter).count`: every match, card payments too); ignored under any other. */
data class MatchingCount(val filters: TxnFilters, val count: Int)

/** Everything the selecting screen and its two sheets draw. */
data class SelectionView(
    val title: String,
    /** The shown rows that are ticked. */
    val ticked: Set<String>,
    val count: Int,
    /** Set category and Labels are enabled ([target] isn't null). */
    val canAct: Boolean,
    /** Null = no rows to offer (loading, failed or empty list). */
    val offer: SelectAllOffer?,
    /** At the end of the select-all row: "All matching", or "All matching “costco”"; null = none. */
    val caption: String?,
    /** "Search: costco", there when [caption] is null and the search box is hidden. */
    val searchCaption: String?,
    /** Over 1,000 ticked by hand: why the buttons are disabled. Before the captions; wrap it, never cut it. */
    val tooMany: String?,
    val categorySubtitle: String,
    val labelsSubtitle: String,
    /** Say this instead of opening Set category: only split purchases are ticked. Null with all matching (unloaded rows can't be known). */
    val categoryRefusal: String?,
    val addLabels: List<Label>,
    val removeLabels: List<Label>,
    val target: BulkTarget?,
)

/**
 * `canAct` is false at 0 selected, over 1,000, while [paged] is loading, failed or empty, and for all matching without a
 * count (or with one over 1,000). Then the button offers the loaded rows, so a count that can't be had (offline, after
 * "The list changed") is no dead end. [labels]: every label, in display order.
 */
fun TransactionSelection.view(filters: TxnFilters, paged: PagedState, matching: MatchingCount?, labels: List<Label>): SelectionView {
    val now = under(filters)
    val loaded = paged.items.map { it.id }
    val total = matching?.takeIf { it.filters == filters }?.count
    val rows = if (now.allMatching) paged.items else paged.items.filter { it.id in now.ids }
    val ticked = rows.mapTo(LinkedHashSet()) { it.id }
    // A list that's still loading hasn't got its rows back yet; the ticks still count.
    val count = if (now.allMatching) total ?: ticked.size else now.ids.size
    val allShown = ticked.size == loaded.size

    val offer = when {
        loaded.isEmpty() -> null
        now.allMatching ->
            if (total != null && total <= BulkDisplay.MAX) SelectAllOffer.Clear(BulkDisplay.CLEAR)
            else SelectAllOffer.Shown(BulkDisplay.selectShownLabel(loaded.size))
        // Not when the count is behind the list: it would be refused.
        !paged.endReached && total != null && total > loaded.size -> when {
            total <= BulkDisplay.MAX -> SelectAllOffer.Matching(BulkDisplay.selectAllMatching(total))
            allShown -> SelectAllOffer.Note(BulkDisplay.tooManyMatching(total))
            else -> SelectAllOffer.Shown(BulkDisplay.selectShownLabel(loaded.size))
        }
        allShown -> SelectAllOffer.Clear(BulkDisplay.CLEAR)
        else -> SelectAllOffer.Shown(BulkDisplay.selectShownLabel(loaded.size))
    }

    val listReady = paged.loaded && !paged.loading && paged.error == null && loaded.isNotEmpty()
    val target = when {
        !listReady || count == 0 || count > BulkDisplay.MAX -> null
        now.allMatching -> total?.let { BulkTarget.Matching(filters.toFilter(), it, loaded) }
        else -> ticked.toList().takeIf { it.isNotEmpty() }?.let { BulkTarget.Rows(it) }
    }

    val search = filters.search.trim()
    val carried = rows.flatMapTo(HashSet()) { it.labelIds }
    return SelectionView(
        title = if (now.allMatching && total == null) BulkDisplay.ALL_MATCHING else BulkDisplay.selectedCount(count),
        ticked = ticked,
        count = count,
        canAct = target != null,
        offer = offer,
        caption = if (now.allMatching) BulkDisplay.allMatchingCaption(search) else null,
        searchCaption = if (search.isEmpty()) null else BulkDisplay.searchCaption(search),
        tooMany = if (!now.allMatching && count > BulkDisplay.MAX) BulkDisplay.TOO_MANY_SELECTED else null,
        categorySubtitle = when {
            !now.allMatching -> BulkDisplay.categorySubtitle(count, rows.count { it.needsReview && !it.isSplit }, rows.count { it.isSplit })
            total != null -> BulkDisplay.categorySubtitleAllMatching(total)
            else -> BulkDisplay.ALL_MATCHING
        },
        labelsSubtitle = when {
            !now.allMatching -> BulkDisplay.selectedCount(count)
            total != null -> BulkDisplay.allMatchingSelected(total)
            else -> BulkDisplay.ALL_MATCHING
        },
        categoryRefusal = if (target != null && !now.allMatching && rows.all { it.isSplit }) BulkDisplay.ONLY_SPLITS else null,
        // One that every selected row has already is only under Remove. Unloaded rows may carry any, or none.
        addLabels = if (now.allMatching) labels else labels.filter { l -> rows.isEmpty() || rows.any { l.id !in it.labelIds } },
        removeLabels = if (now.allMatching) labels else labels.filter { it.id in carried },
        target = target,
    )
}
