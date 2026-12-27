package com.qualityspend.shared.model

import com.qualityspend.shared.core.AppError

/**
 * Where tapping a notification (or its Fix connection action) opens the app (events.md §2, §9). Both apps map it to
 * their own navigation, which builds the back stack once: the tab root, then the pushed screen.
 * - [CategoryMonth]: one category's purchases for [month] ("YYYY-MM"), over Budgets › Spending (E1, a failed mute).
 * - [Budgets]: Budgets › Spending on [month] (E1 combined).
 * - [Accounts]: Accounts with the re-auth row pinned; [fixConnectionId] (the Fix connection action only) also launches
 *   the bank's update flow once; [accountId] (E5 / E6) scrolls that account's row into view and focuses it (no sheet).
 * - [Upcoming]: Upcoming over Overview, with [seriesId]'s sheet open when set (E3 one series).
 * - [Review]: Transactions on Needs review, with [transactionId] open in review mode when set (E4).
 *
 * [encode] / [decode] carry it through an Android intent's extras or an iOS local notification's `userInfo`.
 */
sealed interface NotificationRoute {
    data class CategoryMonth(val categoryId: String, val month: String) : NotificationRoute
    data class Budgets(val month: String? = null) : NotificationRoute
    data class Accounts(val fixConnectionId: String? = null, val accountId: String? = null) : NotificationRoute
    data class Upcoming(val seriesId: String? = null) : NotificationRoute
    data class Review(val transactionId: String? = null) : NotificationRoute

    /** Strings only, absent fields left out (round-trips through [decode]). */
    fun encode(): Map<String, String> = buildMap {
        when (val r = this@NotificationRoute) {
            is CategoryMonth -> { put(KIND, "category"); put(ID, r.categoryId); put(MONTH, r.month) }
            is Budgets -> { put(KIND, "budgets"); r.month?.let { put(MONTH, it) } }
            is Accounts -> { put(KIND, "accounts"); r.fixConnectionId?.let { put(ID, it) }; r.accountId?.let { put(ACCOUNT, it) } }
            is Upcoming -> { put(KIND, "upcoming"); r.seriesId?.let { put(ID, it) } }
            is Review -> { put(KIND, "review"); r.transactionId?.let { put(ID, it) } }
        }
    }

    companion object {
        const val KIND = "route"
        const val ID = "routeId"
        const val MONTH = "routeMonth"
        const val ACCOUNT = "routeAccountId"

        fun decode(map: Map<String, String?>): NotificationRoute? {
            val id = map[ID]?.takeIf { it.isNotEmpty() }
            val month = map[MONTH]?.takeIf { it.isNotEmpty() }
            return when (map[KIND]) {
                "category" -> if (id != null && month != null) CategoryMonth(id, month) else Budgets(month)
                "budgets" -> Budgets(month)
                "accounts" -> Accounts(id, map[ACCOUNT]?.takeIf { it.isNotEmpty() })
                "upcoming" -> Upcoming(id)
                "review" -> Review(id)
                else -> null
            }
        }

        /** Tapping the notification's body. A single-category alert missing its ids falls back to Budgets. */
        fun tap(r: PushRoute): NotificationRoute = when (r.type) {
            PushType.OverBudget, PushType.BudgetWarn ->
                if (r.categoryId != null && r.month != null) CategoryMonth(r.categoryId, r.month) else Budgets(r.month)
            PushType.OverBudgetMany -> Budgets(r.month)
            PushType.Reauth -> Accounts()
            PushType.CreditLimit, PushType.LowBalance -> Accounts(accountId = r.accountId)
            PushType.Upcoming -> Upcoming(r.seriesId)
            PushType.UpcomingMany -> Upcoming()
            PushType.ReviewDigest -> Review(r.transactionId)
        }

        /** The Fix connection action (re-auth only): Accounts, launching the update flow for [PushRoute.itemId]. */
        fun fix(r: PushRoute): NotificationRoute? =
            if (r.type == PushType.Reauth && r.itemId != null) Accounts(fixConnectionId = r.itemId) else null

        /** Where a failed mute's notice opens (events.md §2.1): the category's purchases, or Budgets for Mute all. */
        fun muteFailed(categoryIds: List<String>, month: String): NotificationRoute =
            categoryIds.singleOrNull()?.let { CategoryMonth(it, month) } ?: Budgets(month)
    }
}

/** The routing part of an Android payload (the same fields iOS reads with [PushPayload.parseRouting]). */
fun PushPayload.route(): PushRoute = PushRoute(
    type = type, nid = nid, to = to, categoryId = categoryId, categoryIds = categoryIds, categoryName = categoryName,
    month = month, itemId = itemId, seriesId = seriesId, transactionId = transactionId, accountId = accountId,
)

/**
 * The mute and undo calls a notification action makes in the background (events.md §2.1): the platform retries
 * [retryable] errors with backoff for up to [RETRY_WINDOW_MS], then shows the failure (`AppError.message`).
 */
object NotificationMutes {
    const val RETRY_WINDOW_MS = 60 * 60 * 1000L

    /** Offline or a server-side failure: worth another try. A 4xx (gone, not allowed, bad month) isn't. */
    fun retryable(error: AppError): Boolean = when (error) {
        AppError.Offline -> true
        is AppError.Server -> error.code != MONTH_CLOSED && !error.code.startsWith("http_4")
        else -> false
    }

    /** 400 `month_closed`: the mute's month is over, so the mute has already ended. Undo treats it as done. */
    fun alreadyEnded(error: AppError): Boolean = error is AppError.Server && error.code == MONTH_CLOSED

    private const val MONTH_CLOSED = "month_closed"
}
