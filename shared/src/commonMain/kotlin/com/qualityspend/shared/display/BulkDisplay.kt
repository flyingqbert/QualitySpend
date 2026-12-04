package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money

/**
 * The bulk bar's words (web Transactions: row checkboxes, "Select all N matching", the bar's actions and the one Undo
 * toast). Android has no bulk editing; iOS would use these if it adds it. Tested word for word on the web against
 * `web/test/golden/bulk.json`.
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

    /** A row's checkbox: "Select Chipotle, $23.85". */
    fun selectLabel(merchant: String, amount: Money): String = "Select $merchant, ${amount.format()}"

    /** The header checkbox over the loaded rows: "Select all 12 shown". */
    fun selectShownLabel(shown: Int): String = "Select all $shown shown"

    /** "3 selected". */
    fun selectedCount(count: Int): String = "$count selected"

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
