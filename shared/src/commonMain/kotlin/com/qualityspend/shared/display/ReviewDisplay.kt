package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money

/**
 * The review queue's words (web Review screen, and iOS when it lands): the queue header, "1 of 6", the "Next: …" line
 * under Mark reviewed, and the one sentence a screen reader hears after an item is reviewed.
 *
 * Intentional exception: Android shows [nextLine], [LAST_ONE] and the caught-up text from its own pluralized,
 * localizable resources (`strings_detail.xml` `detail_next` / `detail_last` / `detail_caught_up`, `strings_overview.xml`
 * `overview_caught_up`), so changing that wording means editing both places. [reviewedAnnouncement], [position] and
 * [confirmLabel] have no Android equivalent yet; Android could adopt [reviewedAnnouncement] for a TalkBack live region.
 */
object ReviewDisplay {
    const val CAUGHT_UP_TITLE = "All caught up"
    const val CAUGHT_UP_BODY = "Nothing left to review. New transactions show up here."
    const val LAST_ONE = "This is the last one to review"

    /** "6 to review"; "Nothing to review". */
    fun queueCount(count: Int): String = if (count <= 0) "Nothing to review" else "$count to review"

    /** "1 of 6". */
    fun position(index: Int, count: Int): String = "${index + 1} of $count"

    /** "Suggested: Dining out". */
    fun suggestion(categoryName: String): String = "Suggested: $categoryName"

    /** The one-click (or `C`) button: "Confirm Dining out". */
    fun confirmLabel(categoryName: String): String = "Confirm $categoryName"

    /**
     * Under Mark reviewed: "Next: Amazon, $34.99 · 5 more to review" ([remainingAfter] = items after the open one),
     * or [LAST_ONE] when nothing follows.
     */
    fun nextLine(nextMerchant: String?, nextAmount: Money?, remainingAfter: Int): String =
        if (nextMerchant == null || nextAmount == null || remainingAfter <= 0) LAST_ONE
        else "Next: $nextMerchant, ${nextAmount.format()} · $remainingAfter more to review"

    /**
     * Said once after Mark reviewed / Confirm (a polite live region): "Filed Chipotle as Dining out. Next: Amazon,
     * $34.99. 4 left." [categoryName] null = split or no category ("Marked Target reviewed."). [leftAfterNext] = items
     * after the one that opens next. Nothing next: "… All caught up."
     */
    fun reviewedAnnouncement(merchant: String, categoryName: String?, nextMerchant: String?, nextAmount: Money?, leftAfterNext: Int): String {
        val done = if (categoryName != null) "Filed $merchant as $categoryName." else "Marked $merchant reviewed."
        val next = if (nextMerchant == null || nextAmount == null) "$CAUGHT_UP_TITLE."
        else "Next: $nextMerchant, ${nextAmount.format()}. " + if (leftAfterNext <= 0) "Last one." else "$leftAfterNext left."
        return "$done $next"
    }
}
