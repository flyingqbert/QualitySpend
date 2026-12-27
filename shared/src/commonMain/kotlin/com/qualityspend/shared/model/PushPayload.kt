package com.qualityspend.shared.model

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** A push notification's kind (`type` in the payload), with its iOS category, thread and level (events.md §4.4). */
enum class PushType(val wire: String, val iosCategory: String, val threadId: String, val passive: Boolean = false) {
    OverBudget("over_budget", "OVER_BUDGET", "over-budget"),
    BudgetWarn("budget_warn", "OVER_BUDGET", "over-budget"),
    OverBudgetMany("over_budget_many", "OVER_BUDGET_MANY", "over-budget"),
    Reauth("reauth", "REAUTH", "bank"),
    /** E5: one account per notification ([PushPayload.accountId]). */
    CreditLimit("credit_limit", "CREDIT_LIMIT", "credit-limit"),
    /** E6: one account per notification ([PushPayload.accountId]). */
    LowBalance("low_balance", "LOW_BALANCE", "low-balance"),
    Upcoming("upcoming", "UPCOMING", "upcoming"),
    UpcomingMany("upcoming_many", "UPCOMING", "upcoming"),
    ReviewDigest("review_digest", "REVIEW", "review", passive = true);

    companion object {
        fun parse(s: String?): PushType? = entries.firstOrNull { it.wire == s }
    }
}

/** What a notification's one action does (`actionKind`). */
enum class PushActionKind(val wire: String) {
    Mute("mute"), MuteAll("mute_all"), Fix("fix");

    companion object {
        fun parse(s: String?): PushActionKind? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * The data map of a push (design/push-notifications/delivery.md §2.3): built by the server, parsed by the apps. Only
 * routing ids, display strings and delivery metadata: the allowlist is [KEYS], and nothing here is a balance.
 * [nid] is the notification id (the same on every device and every resend); [to] the recipient device row's id.
 */
data class PushPayload(
    val type: PushType,
    val nid: String,
    val to: String,
    val channel: String,
    val title: String,
    val body: String,
    val publicTitle: String,
    val publicBody: String? = null,
    val lines: List<String> = emptyList(),
    val action: String? = null,
    val actionKind: PushActionKind? = null,
    val categoryId: String? = null,
    val categoryIds: List<String> = emptyList(),
    val categoryName: String? = null,
    val month: String? = null,
    val itemId: String? = null,
    val seriesId: String? = null,
    val transactionId: String? = null,
    /** E5 / E6: the account the alert is about (routing only: never a balance). */
    val accountId: String? = null,
    /** Epoch milliseconds of the send (Android `setWhen`). */
    val sentAt: Long,
) {
    /** The FCM data map: strings only, absent fields left out. */
    fun build(): Map<String, String> = buildMap {
        put(V, VERSION.toString())
        put(TYPE, type.wire)
        put(NID, nid)
        put(TO, to)
        put(CHANNEL, channel)
        put(TITLE, title)
        put(BODY, body)
        put(PUBLIC_TITLE, publicTitle)
        publicBody?.let { put(PUBLIC_BODY, it) }
        if (lines.isNotEmpty()) put(LINES, json.encodeToString(LINES_SERIALIZER, lines))
        action?.let { put(ACTION, it) }
        actionKind?.let { put(ACTION_KIND, it.wire) }
        categoryId?.let { put(CATEGORY_ID, it) }
        if (categoryIds.isNotEmpty()) put(CATEGORY_IDS, categoryIds.joinToString(","))
        categoryName?.let { put(CATEGORY_NAME, it) }
        month?.let { put(MONTH, it) }
        itemId?.let { put(ITEM_ID, it) }
        seriesId?.let { put(SERIES_ID, it) }
        transactionId?.let { put(TRANSACTION_ID, it) }
        accountId?.let { put(ACCOUNT_ID, it) }
        put(SENT_AT, sentAt.toString())
    }

    /**
     * The routing-only map an iOS push carries beside `aps` (its text is in `aps.alert`): [build] filtered to
     * [ROUTING_KEYS]. The apps read it back with [parseRouting].
     */
    fun routing(): Map<String, String> = build().filterKeys { it in ROUTING_KEYS }

    companion object {
        const val VERSION = 1
        const val V = "v"
        const val TYPE = "type"
        const val NID = "nid"
        const val TO = "to"
        const val CHANNEL = "channel"
        const val TITLE = "title"
        const val BODY = "body"
        const val LINES = "lines"
        const val PUBLIC_TITLE = "publicTitle"
        const val PUBLIC_BODY = "publicBody"
        const val ACTION = "action"
        const val ACTION_KIND = "actionKind"
        const val CATEGORY_ID = "categoryId"
        const val CATEGORY_IDS = "categoryIds"
        const val CATEGORY_NAME = "categoryName"
        const val MONTH = "month"
        const val ITEM_ID = "itemId"
        const val SERIES_ID = "seriesId"
        const val TRANSACTION_ID = "transactionId"
        const val ACCOUNT_ID = "accountId"
        const val SENT_AT = "sentAt"

        /** Every key a payload may carry (events.md §7): anything else is a bug, and the server's test fails on it. */
        val KEYS: Set<String> = setOf(
            V, TYPE, NID, TO, CHANNEL, TITLE, BODY, LINES, PUBLIC_TITLE, PUBLIC_BODY, ACTION, ACTION_KIND,
            CATEGORY_ID, CATEGORY_IDS, CATEGORY_NAME, MONTH, ITEM_ID, SERIES_ID, TRANSACTION_ID, ACCOUNT_ID, SENT_AT,
        )

        /**
         * The keys an iOS push carries beside `aps` (delivery.md §2.3): version, type, ids and routing ids. Android gets
         * every key in [KEYS] and parses with [parse]; iOS gets only these and parses with [parseRouting].
         */
        val ROUTING_KEYS: Set<String> = setOf(
            V, TYPE, NID, TO, CATEGORY_ID, CATEGORY_IDS, CATEGORY_NAME, MONTH, ITEM_ID, SERIES_ID, TRANSACTION_ID, ACCOUNT_ID,
        )

        /** The routing part of a push (an iOS `userInfo`), or null for an unknown version or type, or no `nid` / `to`. */
        fun parseRouting(map: Map<String, String>): PushRoute? {
            if (map[V]?.toIntOrNull() != VERSION) return null
            return PushRoute(
                type = PushType.parse(map[TYPE]) ?: return null,
                nid = map[NID] ?: return null,
                to = map[TO] ?: return null,
                categoryId = map[CATEGORY_ID],
                categoryIds = map[CATEGORY_IDS]?.split(",")?.filter { it.isNotEmpty() }.orEmpty(),
                categoryName = map[CATEGORY_NAME],
                month = map[MONTH],
                itemId = map[ITEM_ID],
                seriesId = map[SERIES_ID],
                transactionId = map[TRANSACTION_ID],
                accountId = map[ACCOUNT_ID],
            )
        }

        /** The Android channel ids (events.md §4.4). */
        val CHANNELS: Set<String> = setOf("over_budget", "bank_stopped", "bank_soon", "credit_limit", "low_balance", "upcoming", "review")

        /** FCM's data payload limit is 4 KB; ours stays under this (pinned by a test). */
        const val MAX_BYTES = 2048

        private val json = Json
        private val LINES_SERIALIZER = ListSerializer(String.serializer())

        /** The payload in [map], or null for an unknown version or type, or a missing required key. */
        fun parse(map: Map<String, String>): PushPayload? {
            if (map[V]?.toIntOrNull() != VERSION) return null
            val type = PushType.parse(map[TYPE]) ?: return null
            return PushPayload(
                type = type,
                nid = map[NID] ?: return null,
                to = map[TO] ?: return null,
                channel = map[CHANNEL]?.takeIf { it in CHANNELS } ?: return null,
                title = map[TITLE] ?: return null,
                body = map[BODY] ?: return null,
                publicTitle = map[PUBLIC_TITLE] ?: return null,
                publicBody = map[PUBLIC_BODY],
                lines = map[LINES]?.let { runCatching { json.decodeFromString(LINES_SERIALIZER, it) }.getOrNull() }.orEmpty(),
                action = map[ACTION],
                actionKind = PushActionKind.parse(map[ACTION_KIND]),
                categoryId = map[CATEGORY_ID],
                categoryIds = map[CATEGORY_IDS]?.split(",")?.filter { it.isNotEmpty() }.orEmpty(),
                categoryName = map[CATEGORY_NAME],
                month = map[MONTH],
                itemId = map[ITEM_ID],
                seriesId = map[SERIES_ID],
                transactionId = map[TRANSACTION_ID],
                accountId = map[ACCOUNT_ID],
                sentAt = map[SENT_AT]?.toLongOrNull() ?: return null,
            )
        }
    }
}

/**
 * What a push routes to, without its text: what iOS reads from a remote notification's `userInfo` (the title and body
 * are in `aps.alert`, the action labels in the category registered at launch). See [PushPayload.parseRouting].
 */
data class PushRoute(
    val type: PushType,
    val nid: String,
    val to: String,
    val categoryId: String? = null,
    val categoryIds: List<String> = emptyList(),
    val categoryName: String? = null,
    val month: String? = null,
    val itemId: String? = null,
    val seriesId: String? = null,
    val transactionId: String? = null,
    val accountId: String? = null,
)
