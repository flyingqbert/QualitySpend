package com.qualityspend.shared.display

import com.qualityspend.shared.core.AppError

/**
 * Overview's sentences that carry a count, a name or a state (web Overview, and iOS when it lands): the Review card's
 * title and caption, a review row's second line, Confirm's name and toast, the re-auth card, the account card's
 * controls, the Spent card's heading and bar, Sync now's result, and the error state's body.
 *
 * Intentional exception (as [ReviewDisplay]): Android shows the same words from its own pluralized, localizable
 * resources (`strings_overview.xml` `overview_review_title`, `overview_review_caption_uncat`, `overview_suggested`,
 * `overview_uncategorized_row`, `overview_confirm_a11y`, `overview_choose_a11y`, `overview_confirmed`,
 * `overview_reauth_title`, `overview_fix_a11y`, `overview_manage_connection`, `overview_spent_in`, `overview_budget_bar`,
 * `overview_budget_state`, `overview_review_elsewhere`, `overview_review_elsewhere_action`; `strings_common.xml` `common_sync_up_to_date` / `common_sync_new`), so changing that wording
 * means editing both places. [loadErrorBody] has no Android equivalent (Android's ErrorState shows `readMessage`).
 */
object OverviewDisplay {
    const val REVIEW_CAPTION = "Confirm or change each category"
    const val SYNC_UP_TO_DATE = "Up to date. No new transactions."

    /**
     * The caught-up card's second line when Overview is clear but accounts with Count in Overview off still have
     * transactions to review: "1 to review in accounts not counted here." Null with none.
     */
    fun reviewElsewhere(count: Int): String? = if (count <= 0) null else "$count to review in accounts not counted here."

    /** The link after [reviewElsewhere], opening Review: "Review it", "Review them". */
    fun reviewElsewhereAction(count: Int): String = if (count == 1) "Review it" else "Review them"

    /** "6 transactions need review", "1 transaction needs review". */
    fun reviewTitle(count: Int): String = if (count == 1) "1 transaction needs review" else "$count transactions need review"

    /** "Confirm categories, including 1 uncategorized", or [REVIEW_CAPTION] with none. */
    fun reviewCaption(uncategorized: Int): String =
        if (uncategorized > 0) "Confirm categories, including $uncategorized uncategorized" else REVIEW_CAPTION

    /** A review row's second line: "Suggested: Dining out · Fri, Nov 27", or "Uncategorized · Tue, Nov 24". */
    fun reviewRowLine(suggestedName: String?, date: String): String =
        if (suggestedName != null) "Suggested: $suggestedName · $date" else "Uncategorized · $date"

    /** Confirm's accessible name: "Confirm Chipotle as Dining out". */
    fun confirmA11y(merchant: String, categoryName: String): String = "Confirm $merchant as $categoryName"

    /** Choose's accessible name: "Choose a category for Amazon". */
    fun chooseA11y(merchant: String): String = "Choose a category for $merchant"

    /** After Confirm (with Undo): "Chipotle confirmed as Dining out." */
    fun confirmed(merchant: String, categoryName: String): String = "$merchant confirmed as $categoryName."

    /** "Checking ••0000 needs re-auth". */
    fun reauthTitle(connectionName: String): String = "$connectionName needs re-auth"

    /** "Fix connection for Checking ••0000". */
    fun fixA11y(connectionName: String): String = "Fix connection for $connectionName"

    /** "Manage BCU Visa Signature ••4417 connection". */
    fun manageConnection(connectionName: String): String = "Manage $connectionName connection"

    /** "Spent in November". */
    fun spentIn(monthName: String): String = "Spent in $monthName"

    /** The month bar's name: "November budget". */
    fun budgetBarLabel(monthName: String): String = "$monthName budget"

    /** The month bar's value: "78% of budget used, $615.63 left". */
    fun budgetBarState(percent: Int, leftText: String): String = "$percent% of budget used, $leftText"

    /** Sync now's result: [SYNC_UP_TO_DATE], "1 new transaction.", "3 new transactions." */
    fun syncResult(added: Int): String = when (added) {
        0 -> SYNC_UP_TO_DATE
        1 -> "1 new transaction."
        else -> "$added new transactions."
    }

    /**
     * Sync now's toast across every bank (web; Android hasn't adopted it yet and still shows [syncResult] or the first
     * error). [syncedNames] synced, [failedNames] failed for a reason other than re-auth (the first one's
     * [firstReadMessage] is shown), [reauthNames] need reconnecting (skipped or answered `needs_reauth`).
     * - every bank synced: [syncResult] ("3 new transactions.").
     * - some failed: "Synced 3 new from BCU, but Checking failed: You're offline. Try again." / "Nothing new from BCU, but …".
     * - all failed: [firstReadMessage].
     * - nothing synced, every bank needs re-auth: "BCU needs reconnecting" / "2 banks need reconnecting".
     */
    fun syncOutcome(added: Int, syncedNames: List<String>, failedNames: List<String>, firstReadMessage: String?, reauthNames: List<String>): String {
        if (failedNames.isNotEmpty()) {
            val failed = "${nameList(failedNames)} failed: ${firstReadMessage.orEmpty()}"
            if (syncedNames.isEmpty()) return firstReadMessage.orEmpty()
            val from = nameList(syncedNames)
            return if (added == 0) "Nothing new from $from, but $failed" else "Synced $added new from $from, but $failed"
        }
        if (syncedNames.isEmpty() && reauthNames.isNotEmpty()) {
            return if (reauthNames.size == 1) "${reauthNames[0]} needs reconnecting" else "${reauthNames.size} banks need reconnecting"
        }
        return syncResult(added)
    }

    /** "BCU", "BCU and Checking", "BCU, Checking and Savings". */
    private fun nameList(names: List<String>): String =
        if (names.size <= 1) names.firstOrNull().orEmpty() else names.dropLast(1).joinToString(", ") + " and " + names.last()

    /**
     * The body under "Couldn't load this" when nothing is cached: says what to do without repeating the title.
     * [AppError.readMessage] stays the snackbar/banner wording.
     */
    fun loadErrorBody(error: AppError): String = when (error) {
        AppError.Offline -> "Check your connection and try again."
        is AppError.Server, is AppError.Plaid -> "Something went wrong on our end."
        else -> error.readMessage
    }
}
