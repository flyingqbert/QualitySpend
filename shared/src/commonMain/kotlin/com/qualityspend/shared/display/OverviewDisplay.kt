package com.qualityspend.shared.display

import com.qualityspend.shared.core.AppError

/**
 * Overview's sentences that carry a count, a name or a state (web Overview, and iOS when it lands): the Spent card's
 * link ([spentCardLink]: "Recent transactions" or "3 transactions need review"), the re-auth card, the account card's
 * controls, the Spent card's heading and bar, Sync now's result, and the error state's body.
 *
 * Intentional exception (as [ReviewDisplay]): Android takes [spentCardLink]'s state but shows the same words from its
 * own pluralized, localizable resources (`strings_overview.xml` `overview_recent`, `overview_review_title`,
 * `overview_review_link_a11y`, `overview_reauth_title`, `overview_fix_a11y`, `overview_manage_connection`,
 * `overview_spent_in`, `overview_budget_bar`, `overview_budget_state`; `strings_common.xml` `common_sync_up_to_date` /
 * `common_sync_new`), so changing that wording means editing both places. [loadErrorBody] has no Android equivalent
 * (Android's ErrorState shows `readMessage`).
 */
object OverviewDisplay {
    const val RECENT = "Recent transactions"
    const val SYNC_UP_TO_DATE = "Up to date. No new transactions."
    /** Sync now found nothing, but the bank was asked to check (Plaid's transactions refresh). */
    const val SYNC_CHECKING_BANK = "Nothing new yet. Asked the bank to check again; sync again in a few minutes."

    /** "6 transactions need review", "1 transaction needs review". */
    fun reviewTitle(count: Int): String = if (count == 1) "1 transaction needs review" else "$count transactions need review"

    /**
     * The Spent card's link. With purchases needing review in the month on screen ([needsReviewCount]: Overview's
     * `needsReviewCount`, Count-in-Overview accounts only) it is "3 transactions need review" and opens Transactions
     * filtered to Needs review for that month; otherwise "Recent transactions" (the last 2 days), current month only.
     * Null: no link (another month with nothing to review).
     */
    fun spentCardLink(needsReviewCount: Int, isCurrentMonth: Boolean): SpentCardLink? = when {
        needsReviewCount > 0 -> SpentCardLink(
            label = reviewTitle(needsReviewCount),
            accessibilityLabel = reviewLinkA11y(needsReviewCount),
            opensReview = true,
            reviewCount = needsReviewCount,
        )
        isCurrentMonth -> SpentCardLink(RECENT, RECENT, opensReview = false, reviewCount = 0)
        else -> null
    }

    /** The review link's accessible name: "1 transaction needs review. Show it in Transactions". */
    fun reviewLinkA11y(count: Int): String = "${reviewTitle(count)}. Show ${if (count == 1) "it" else "them"} in Transactions"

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

    /**
     * Sync now's result: [SYNC_UP_TO_DATE], "1 new transaction.", "3 new transactions."; nothing new while the bank is
     * being checked ([refreshing]) → [SYNC_CHECKING_BANK].
     */
    fun syncResult(added: Int, refreshing: Boolean = false): String = when (added) {
        0 -> if (refreshing) SYNC_CHECKING_BANK else SYNC_UP_TO_DATE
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
    fun syncOutcome(added: Int, syncedNames: List<String>, failedNames: List<String>, firstReadMessage: String?, reauthNames: List<String>, refreshing: Boolean = false): String {
        if (failedNames.isNotEmpty()) {
            val failed = "${nameList(failedNames)} failed: ${firstReadMessage.orEmpty()}"
            if (syncedNames.isEmpty()) return firstReadMessage.orEmpty()
            val from = nameList(syncedNames)
            return if (added == 0) "Nothing new from $from, but $failed" else "Synced $added new from $from, but $failed"
        }
        if (syncedNames.isEmpty() && reauthNames.isNotEmpty()) {
            return if (reauthNames.size == 1) "${reauthNames[0]} needs reconnecting" else "${reauthNames.size} banks need reconnecting"
        }
        return syncResult(added, refreshing)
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

/** [OverviewDisplay.spentCardLink]: the Spent card's one link and where it goes. */
data class SpentCardLink(
    val label: String,
    val accessibilityLabel: String,
    /** True: Transactions › Needs review for the month on screen. False: the recent transactions (last 2 days). */
    val opensReview: Boolean,
    val reviewCount: Int,
)
