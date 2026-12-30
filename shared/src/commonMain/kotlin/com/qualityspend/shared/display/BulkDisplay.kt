package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.BulkChange

/** What a finished bulk change says; [canUndo] false = nothing was changed. */
data class BulkMessage(val text: String, val canUndo: Boolean)

/**
 * The words for changing several transactions at once: the web's bulk bar, and selecting on the phones
 * ([TransactionSelection]). The ones the web uses are tested word for word against `web/test/golden/bulk.json`.
 */
object BulkDisplay {
    /** Most rows one bulk change touches (the server's `BULK_MAX`). */
    const val MAX = 1_000

    const val SET_CATEGORY = "Set category"
    const val LABELS = "Labels"
    const val MARK_REVIEWED = "Mark reviewed"
    const val MORE = "More"
    const val CLEAR = "Clear"
    const val NEEDS_REVIEW = "Back to Needs review"
    const val EXCLUDE = "Leave out of budgets"
    const val INCLUDE = "Count in budgets"
    const val ADD_LABEL = "Add a label"
    const val REMOVE_LABEL = "Remove a label"
    const val TOOLBAR_LABEL = "Selected transactions"

    // ---------- Selecting on the phones ----------

    /** The top bar's button, and a row's TalkBack / VoiceOver action. */
    const val SELECT = "Select"
    /** iOS's button. */
    const val CANCEL = "Cancel"
    /** Android's × (read aloud). */
    const val CANCEL_LABEL = "Cancel selection"
    /** In the Needs review intro's place while selecting. */
    const val TAP_TO_SELECT = "Tap purchases to select them."
    /** The title while the count is asked for again, and the select-all row's caption. */
    const val ALL_MATCHING = "All matching"
    /** Over [MAX] ticked by hand. */
    const val TOO_MANY_SELECTED = "Select up to 1,000 at once."
    /** A ticked purchase was gone, so the server changed none. */
    const val ROWS_GONE = "Some of these are no longer there. Check the list and try again."
    /** Undo tapped just as it closed. */
    const val UNDO_CLOSED = "These changed since, so there's nothing to undo."
    /** Only split purchases: before the sheet opens, or as the result. */
    const val ONLY_SPLITS = "Split purchases keep their splits. Open one to change it."

    /** "Search: costco". */
    fun searchCaption(search: String): String = "Search: $search"

    /** "All matching", or "All matching “costco”" while searching. */
    fun allMatchingCaption(search: String): String = if (search.isEmpty()) ALL_MATCHING else "$ALL_MATCHING “$search”"

    /** One of all matching was unticked: "Only the 49 loaded rows are selected now." */
    fun onlyLoadedSelected(count: Int): String =
        if (count == 1) "Only 1 loaded row is selected now." else "Only the ${count.grouped()} loaded rows are selected now."

    /** Ticked rows left the list: "1 selected purchase is no longer in this list." */
    fun noLongerInList(count: Int): String =
        if (count == 1) "1 selected purchase is no longer in this list." else "${count.grouped()} selected purchases are no longer in this list."

    /** A label row, read aloud: the same label can be in both lists. */
    fun addLabelSpoken(labelName: String): String = "Add label $labelName"
    fun removeLabelSpoken(labelName: String): String = "Remove label $labelName"

    // ---------- The Set category sheet's subtitle: what a tap will do ----------

    /** "3 selected. Marks 1 reviewed. 1 split purchase keeps its split."; just "3 selected" when neither is true. */
    fun categorySubtitle(selected: Int, needReview: Int, splits: Int): String {
        val more = listOfNotNull(
            "Marks ${needReview.grouped()} reviewed.".takeIf { needReview > 0 },
            when {
                splits <= 0 -> null
                splits == 1 -> "1 split purchase keeps its split."
                else -> "${splits.grouped()} split purchases keep their splits."
            },
        )
        return if (more.isEmpty()) selectedCount(selected) else "${selectedCount(selected)}. ${more.joinToString(" ")}"
    }

    /** "All 214 matching selected. Marks them reviewed. Split purchases keep their splits." */
    fun categorySubtitleAllMatching(count: Int): String =
        "${allMatchingSelected(count)}. Marks them reviewed. Split purchases keep their splits."

    // ---------- The web's checkboxes and bar ----------

    /** A row's checkbox: "Select Chipotle, $23.85". */
    fun selectLabel(merchant: String, amount: Money): String = "Select $merchant, ${amount.format()}"

    /** The header checkbox over the loaded rows: "Select all 12 shown". */
    fun selectShownLabel(shown: Int): String = "Select all ${shown.grouped()} shown"

    /** "3 selected", "1,000 selected". */
    fun selectedCount(count: Int): String = "${count.grouped()} selected"

    /** The wide bar's amounts, up to three ("$86.42 · $212.63 · $41.07"); null for more (they wouldn't fit). */
    fun selectedAmounts(amounts: List<Money>): String? =
        if (amounts.isEmpty() || amounts.size > 3) null else amounts.joinToString(" · ") { it.format() }

    /** Offered when every loaded row is selected and more match: "Select all 214 matching". */
    fun selectAllMatching(count: Int): String = "Select all ${count.grouped()} matching"

    /** Every row the filters match is selected (not just the loaded ones): "All 214 matching selected". */
    fun allMatchingSelected(count: Int): String = "All ${count.grouped()} matching selected"

    /** More match than one change can touch: "1,214 match. Narrow the filters to change up to 1,000 at once." */
    fun tooManyMatching(count: Int): String = "${count.grouped()} match. Narrow the filters to change up to ${MAX.grouped()} at once."

    // ---------- The toast after a bulk change (with Undo) ----------

    /**
     * What [change] did, from the server's numbers: "Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its
     * split." [name]: the category's or label's. Undo is offered only when something changed.
     */
    fun resultMessage(change: BulkChange, name: String, updated: Int, reviewed: Int, splitsKept: Int): BulkMessage = when {
        updated <= 0 -> BulkMessage(if (change is BulkChange.SetCategory && splitsKept > 0) ONLY_SPLITS else NOTHING_CHANGED, canUndo = false)
        else -> BulkMessage(
            when (change) {
                is BulkChange.SetCategory -> listOfNotNull(
                    filed(updated, name),
                    "${reviewed.grouped()} marked reviewed.".takeIf { reviewed > 0 },
                    when {
                        splitsKept <= 0 -> null
                        splitsKept == 1 -> "1 split purchase kept its split."
                        else -> "${splitsKept.grouped()} split purchases kept their splits."
                    },
                ).joinToString(" ")
                is BulkChange.AddLabel -> labelAdded(updated, name)
                is BulkChange.RemoveLabel -> labelRemoved(updated, name)
            },
            canUndo = true,
        )
    }

    /** "Filed 3 as Groceries." */
    fun filed(count: Int, categoryName: String): String = "Filed ${count.grouped()} as $categoryName."

    /** "Added Kids to 3." */
    fun labelAdded(count: Int, labelName: String): String = "Added $labelName to ${count.grouped()}."

    /** "Removed Kids from 3." */
    fun labelRemoved(count: Int, labelName: String): String = "Removed $labelName from ${count.grouped()}."

    /** "Marked 3 reviewed." */
    fun markedReviewed(count: Int): String = "Marked ${count.grouped()} reviewed."

    /** "Moved 3 back to Needs review." */
    fun movedToNeedsReview(count: Int): String = "Moved ${count.grouped()} back to Needs review."

    /** "Left 3 out of budgets." */
    fun excluded(count: Int): String = "Left ${count.grouped()} out of budgets."

    /** "Counted 3 in budgets again." */
    fun included(count: Int): String = "Counted ${count.grouped()} in budgets again."

    /** Nothing matched any more (the server changed 0 rows). */
    const val NOTHING_CHANGED = "Nothing to change. The list may have changed."

    /**
     * After Undo: "Put 3 back." Rows the server skipped (gone, hidden, or now paid from savings) are said:
     * "Put 2 back. 1 couldn't be: it's gone or hidden now." / "… 2 couldn't be: they're gone or hidden now."
     */
    fun undone(restored: Int, skipped: Int): String {
        val back = "Put ${restored.grouped()} back."
        return when {
            skipped <= 0 -> back
            skipped == 1 -> "$back 1 couldn't be: it's gone or hidden now."
            else -> "$back ${skipped.grouped()} couldn't be: they're gone or hidden now."
        }
    }

    /** 1214 → "1,214". */
    private fun Int.grouped(): String = toString().reversed().chunked(3).joinToString(",").reversed()
}
