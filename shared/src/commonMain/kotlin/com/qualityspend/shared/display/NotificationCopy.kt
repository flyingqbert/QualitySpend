package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.UpcomingDateKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth

/**
 * One notification's words: what the server sends (design/push-notifications/events.md §2) and what the apps show
 * on a lock screen that hides content ([publicTitle], [publicBody]). [lines] are the expanded rows (Android
 * InboxStyle) of a several-charges Upcoming notification; [action] the one action's label, if any.
 */
data class NotificationText(
    val title: String,
    val body: String,
    val publicTitle: String,
    val publicBody: String? = null,
    val lines: List<String> = emptyList(),
    val action: String? = null,
)

/**
 * Every notification string (events.md §2, §4.4; delivery.md §5), built on the server from current data and used by
 * the apps for local notifications and their channel / category registration. Written to be read aloud: no "••",
 * "·" or en dashes, full weekday names. Amounts are spending only: nothing here takes a balance. Balance alerts (E5, E6)
 * may name the alert level a person set ("below $500", "90% of its limit"), never a balance or available credit
 * (events.md §7, Matt's rule of Dec 27 2026: "alert levels may appear, balances never").
 */
object NotificationCopy {
    // ---------- E1: over budget and the warning

    /** "Groceries is over by $42.18" / "$642.18 spent of $600.00 in December." [limitCents] is budget + carry-in. */
    fun overBudget(category: String, spentCents: Long, limitCents: Long, month: YearMonth): NotificationText = NotificationText(
        title = "$category is over by ${Money(spentCents - limitCents).format()}",
        body = "${Money(spentCents).format()} spent of ${Money(limitCents).format()} in ${Formatters.monthName(month.month)}.",
        publicTitle = OVER_BUDGET_PUBLIC,
        action = muteAction(category),
    )

    /** "Groceries is at 82% of its budget" / "$108.40 left for December, 15 days to go." ("Last day of the month."). */
    fun budgetWarn(category: String, percent: Int, leftCents: Long, month: YearMonth, today: LocalDate): NotificationText {
        val left = Formatters.daysLeft(month, today)
        val togo = when (left) {
            0 -> "Last day of the month."
            1 -> "1 day to go."
            else -> "$left days to go."
        }
        val leftText = "${Money(leftCents).format()} left for ${Formatters.monthName(month.month)}"
        return NotificationText(
            title = "$category is at $percent% of its budget",
            body = if (left == 0) "$leftText. $togo" else "$leftText, $togo",
            publicTitle = WARN_PUBLIC,
            action = muteAction(category),
        )
    }

    /**
     * Several categories in one run: "2 categories went over budget" / "Groceries and Dining out." With any warning
     * among them: "went over or near budget". The action mutes them all.
     */
    fun budgetMany(names: List<String>, anyWarn: Boolean): NotificationText = NotificationText(
        title = "${names.size} categories went ${if (anyWarn) "over or near" else "over"} budget",
        body = names(names) + ".",
        publicTitle = OVER_BUDGET_PUBLIC,
        action = MUTE_ALL,
    )

    /** "Mute Groceries for this month" for a name up to [MUTE_NAME_MAX] characters, else "Mute for this month". */
    fun muteAction(category: String): String = if (category.length <= MUTE_NAME_MAX) "Mute $category for this month" else MUTE_SHORT

    /** iOS fixes action titles at registration, so it always shows the short labels (delivery.md §2.3, [M2]). */
    fun muteActionIos(many: Boolean): String = if (many) MUTE_ALL else MUTE_SHORT

    const val MUTE_SHORT = "Mute for this month"
    const val MUTE_ALL = "Mute all for this month"
    const val MUTE_NAME_MAX = 14
    const val UNDO = "Undo"
    const val OVER_BUDGET_PUBLIC = "Over budget"
    const val WARN_PUBLIC = "Budget warning"

    /** The confirmation that replaces the alert: "Groceries muted for December" / "No more Groceries budget alerts this month." */
    fun muteDone(category: String, month: YearMonth) =
        "$category muted for ${Formatters.monthName(month.month)}" to "No more $category budget alerts this month."

    /** "3 categories muted for December" / "No more budget alerts for them this month." */
    fun muteAllDone(count: Int, month: YearMonth) =
        "$count categories muted for ${Formatters.monthName(month.month)}" to "No more budget alerts for them this month."

    /** Title of the failure notice (its body is `AppError.message`). */
    fun muteFailed(category: String) = "Couldn't mute $category"
    fun muteAllFailed(count: Int) = "Couldn't mute $count categories"
    fun muting(category: String) = "Muting $category…"
    fun mutingAll(count: Int) = "Muting $count categories…"
    fun unmuting(category: String) = "Unmuting $category…"
    fun unmutingAll(count: Int) = "Unmuting $count categories…"
    const val UNDO_FAILED = "Couldn't undo the mute"

    // ---------- E2: bank needs re-auth

    /**
     * "BCU needs re-auth" (or "… needs re-auth soon" for a pending disconnect). [disambiguation] is the account's
     * description when two connections share an institution: "card ending in 4417".
     */
    fun reauth(institution: String, disambiguation: String?, soon: Boolean): NotificationText {
        val name = if (disambiguation != null) "$institution, $disambiguation" else institution
        return NotificationText(
            title = if (soon) "$name needs re-auth soon" else "$name needs re-auth",
            body = if (soon) "Sign in to your bank again before it stops syncing." else "Sign in to your bank again so purchases keep syncing.",
            publicTitle = REAUTH_PUBLIC_TITLE,
            publicBody = REAUTH_PUBLIC_BODY,
            action = FIX_CONNECTION,
        )
    }

    /** "card ending in 4417" or "account ending in 0000", for [reauth]. */
    fun endingIn(mask: String, card: Boolean) = "${if (card) "card" else "account"} ending in $mask"

    const val FIX_CONNECTION = "Fix connection"
    const val REAUTH_PUBLIC_TITLE = "Bank connection"
    const val REAUTH_PUBLIC_BODY = "A bank needs re-auth."

    // ---------- E5 / E6: balance alerts (design/balance-alerts/plan.md §5)

    /**
     * An account as a notification names it, safe to read aloud: "BCU card ending in 4417", "BCU checking ending in
     * 0000" (kind: card, checking, savings, else account). Without a mask, the account's [name]; without an
     * institution, "Card ending in 4417".
     */
    fun accountName(institution: String?, type: String, subtype: String?, mask: String?, name: String): String {
        if (mask.isNullOrBlank()) return name
        val kind = when {
            type == "credit" -> "card"
            type == "depository" && subtype?.lowercase() == "checking" -> "checking"
            type == "depository" && subtype?.lowercase() == "savings" -> "savings"
            else -> "account"
        }
        val inst = institution?.trim()?.takeIf { it.isNotEmpty() }
        return if (inst != null) "$inst $kind ending in $mask" else "${kind.replaceFirstChar { it.uppercase() }} ending in $mask"
    }

    /**
     * E5: "BCU card ending in 4417 is near its limit" / "It has $500 or less of credit left." [atLimit] (nothing left
     * when it's sent): "… is at its limit" / "New charges may be declined." Inputs are the amount the owner set
     * ([leftCents]) and a flag, never a balance.
     */
    fun nearLimit(name: String, leftCents: Long, atLimit: Boolean): NotificationText = NotificationText(
        title = if (atLimit) "$name is at its limit" else "$name is near its limit",
        body = if (atLimit) "New charges may be declined." else "It has ${Money(leftCents).formatShort()} or less of credit left.",
        publicTitle = CREDIT_LIMIT_PUBLIC_TITLE,
        publicBody = CREDIT_LIMIT_PUBLIC_BODY,
    )

    /**
     * E6: "BCU checking ending in 0000 is below $500" / "A sync brought it under the alert level you set." (a member:
     * "… the alert level set for it."). [levelCents] is the level, never the balance.
     */
    fun lowBalance(name: String, levelCents: Long, isOwner: Boolean): NotificationText = NotificationText(
        title = "$name is below ${Money(levelCents).formatShort()}",
        body = if (isOwner) "A sync brought it under the alert level you set." else "A sync brought it under the alert level set for it.",
        publicTitle = LOW_BALANCE_PUBLIC_TITLE,
        publicBody = LOW_BALANCE_PUBLIC_BODY,
    )

    const val CREDIT_LIMIT_PUBLIC_TITLE = "Card alert"
    const val CREDIT_LIMIT_PUBLIC_BODY = "A card is near its limit."
    const val LOW_BALANCE_PUBLIC_TITLE = "Balance alert"
    const val LOW_BALANCE_PUBLIC_BODY = "An account is running low."

    /** Tapped a balance alert, but the account is gone or hidden. */
    const val ACCOUNT_GONE = "That account isn't in QualitySpend anymore."

    // ---------- E3: upcoming charges

    /** One series in an Upcoming notification, as the server planned it. */
    data class UpcomingEntry(
        val merchant: String,
        val usualCents: Long,
        val amountVaries: Boolean,
        val dateKind: UpcomingDateKind,
        val expectedOn: LocalDate?,
        val earliest: LocalDate?,
        val latest: LocalDate?,
    )

    /**
     * One: "Netflix, $15.49" / "Expected Thursday, Dec 17." Several: "3 charges coming up" / "Xcel Energy, Netflix and
     * AT&T, about $219.49 in all.", with one line each ("Xcel Energy, about $84.00, Dec 16 to 19"), at most [MAX_LINES].
     */
    fun upcoming(entries: List<UpcomingEntry>, today: LocalDate): NotificationText {
        require(entries.isNotEmpty())
        if (entries.size == 1) {
            val e = entries.single()
            return NotificationText(
                title = "${e.merchant}, ${amount(e)}",
                body = "Expected ${dateWords(e, today)}.",
                publicTitle = UPCOMING_PUBLIC,
            )
        }
        val approx = entries.any { it.amountVaries || it.dateKind != UpcomingDateKind.Single }
        val total = Money(entries.sumOf { it.usualCents }).format()
        return NotificationText(
            title = "${entries.size} charges coming up",
            body = "${names(entries.map { it.merchant })}, ${if (approx) "about " else ""}$total in all.",
            publicTitle = "${entries.size} upcoming charges",
            lines = entries.take(MAX_LINES).map { "${it.merchant}, ${amount(it)}, ${dateWords(it, today)}" },
        )
    }

    const val UPCOMING_PUBLIC = "Upcoming charge"
    const val MAX_LINES = 6

    private fun amount(e: UpcomingEntry) = (if (e.amountVaries) "about " else "") + Money(e.usualCents).format()

    /** "Thursday, Dec 17", "today", "Dec 16 to 19", "around Dec 18", "by Dec 19": absolute, since it may be read later. */
    private fun dateWords(e: UpcomingEntry, today: LocalDate): String {
        fun day(d: LocalDate) = if (d == today) "today" else "${weekday(d)}, ${Formatters.shortDate(d)}"
        val expected = e.expectedOn
        return when (e.dateKind) {
            UpcomingDateKind.Range -> if (e.earliest != null && e.latest != null) range(e.earliest, e.latest) else expected?.let(::day)
            UpcomingDateKind.Around -> expected?.let { if (it == today) "today" else "around ${Formatters.shortDate(it)}" }
            UpcomingDateKind.By -> (e.latest ?: expected)?.let { if (it == today) "today" else "by ${Formatters.shortDate(it)}" }
            UpcomingDateKind.Single -> expected?.let(::day)
            UpcomingDateKind.Unknown -> null
        } ?: "soon"
    }

    private fun range(a: LocalDate, b: LocalDate) =
        if (a.month == b.month && a.year == b.year) "${Formatters.shortDate(a)} to ${b.day}" else "${Formatters.shortDate(a)} to ${Formatters.shortDate(b)}"

    private fun weekday(d: LocalDate) = d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }

    // ---------- E4: purchases to review

    /** A purchase waiting in Needs review, newest first. */
    data class ReviewEntry(val merchant: String, val amountCents: Long)

    /**
     * "1 purchase to review" / "Trader Joe's, $42.18."; 2: "… $42.18, and Shell, $38.00."; 3+: "Newest: Trader
     * Joe's, $42.18, and Shell, $38.00, and 3 more." [newest]: up to the 2 newest.
     */
    fun reviewDigest(count: Int, newest: List<ReviewEntry>): NotificationText {
        val shown = newest.take(2).map { "${it.merchant}, ${Money(it.amountCents).format()}" }
        val body = when {
            count <= 1 || shown.size < 2 -> shown.firstOrNull()?.let { "$it." } ?: ""
            count == 2 -> "${shown[0]}, and ${shown[1]}."
            else -> "Newest: ${shown[0]}, and ${shown[1]}, and ${count - 2} more."
        }
        return NotificationText(
            title = if (count == 1) "1 purchase to review" else "$count purchases to review",
            body = body,
            publicTitle = REVIEW_PUBLIC,
        )
    }

    const val REVIEW_PUBLIC = "Purchases to review"

    // ---------- channels and iOS categories (events.md §4.4)

    /** Android channel names by channel id. */
    val channelNames: Map<String, String> = linkedMapOf(
        "over_budget" to "Over budget",
        "bank_stopped" to "Bank stopped syncing",
        "bank_soon" to "Bank needs re-auth soon",
        "credit_limit" to "Near credit limit",
        "low_balance" to "Low balance",
        "upcoming" to "Upcoming charges",
        "review" to "Purchases to review",
    )

    /** Android channel descriptions by channel id (shown in the phone's notification settings). */
    val channelDescriptions: Map<String, String> = linkedMapOf(
        "over_budget" to "When a category goes over its budget, or nears it if the warning is on.",
        "bank_stopped" to "When a bank connection stops syncing until you sign in to the bank again.",
        "bank_soon" to "When a bank connection will stop syncing soon unless you sign in to the bank again.",
        "credit_limit" to "When a card passes the alert level set for it.",
        "low_balance" to "When a checking or savings account drops below the level set for it.",
        "upcoming" to "Recurring charges expected in the next few days.",
        "review" to "A daily reminder of purchases waiting for review.",
    )

    // ---------- opening the app from a notification (events.md §2.2, §2.3)

    /** Fix connection, but the bank was fixed meanwhile: "BCU is connected again." */
    fun reconnected(institution: String?) = "${institution ?: "Your bank"} is connected again."

    /** An Upcoming series that's gone by the time it's opened: "Netflix isn't coming up anymore." */
    fun seriesGone(merchant: String?) = "${merchant ?: "That charge"} isn't coming up anymore."

    /** iOS hidden-preview placeholder and summary format by category. */
    val iosCategories: Map<String, Pair<String, String>> = linkedMapOf(
        "OVER_BUDGET" to ("Budget alert" to "%u budget alerts"),
        "OVER_BUDGET_MANY" to ("Budget alert" to "%u budget alerts"),
        "REAUTH" to ("Bank connection" to "%u bank alerts"),
        "CREDIT_LIMIT" to ("Card alert" to "%u card alerts"),
        "LOW_BALANCE" to ("Balance alert" to "%u balance alerts"),
        "UPCOMING" to ("Upcoming charge" to "%u upcoming charges"),
        "REVIEW" to ("Purchases to review" to "%u reminders"),
        "MUTE_DONE" to ("Budget alert" to "%u budget alerts"),
    )

    // ---------- helpers

    /** "A", "A and B", "A, B and C", "A, B, C and D"; 5 or more: "A, B, C and 2 more". */
    fun names(list: List<String>): String = when {
        list.size <= 1 -> list.firstOrNull().orEmpty()
        list.size <= 4 -> list.dropLast(1).joinToString(", ") + " and " + list.last()
        else -> list.take(3).joinToString(", ") + " and ${list.size - 3} more"
    }
}
