package com.qualityspend.shared.display

import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.DatePeriod
import kotlin.time.Duration
import kotlin.time.Instant

/** en-US date and time text, identical on Android and iOS. */
object Formatters {

    fun monthName(m: Month): String = m.name.lowercase().replaceFirstChar { it.uppercase() }
    fun monthAbbr(m: Month): String = monthName(m).take(3)
    fun weekdayAbbr(d: DayOfWeek): String = d.name.lowercase().replaceFirstChar { it.uppercase() }.take(3)

    /** "$1,234.56" for cents (Swift can't call `Money.format()`: a value class is a plain Int64 there). */
    fun money(cents: Long): String = com.qualityspend.shared.model.Money(cents).format()
    /** "$1,700", or "$1,700.50" with cents (Swift). */
    fun moneyShort(cents: Long): String = com.qualityspend.shared.model.Money(cents).formatShort()

    /** "November 2026". */
    fun monthTitle(ym: YearMonth): String = "${monthName(ym.month)} ${ym.year}"

    /** "Nov 2026". */
    fun monthShort(ym: YearMonth): String = "${monthAbbr(ym.month)} ${ym.year}"

    /** "Nov 27". */
    fun shortDate(d: LocalDate): String = "${monthAbbr(d.month)} ${d.day}"

    /** "Fri, Nov 27". */
    /** "Nov 3 – Nov 18, 2026"; "Dec 20, 2025 – Jan 4, 2026" across years; "Nov 3, 2026" for one day. */
    fun dateRange(from: LocalDate, to: LocalDate): String = when {
        from == to -> "${shortDate(from)}, ${from.year}"
        from.year == to.year -> "${shortDate(from)} – ${shortDate(to)}, ${to.year}"
        else -> "${shortDate(from)}, ${from.year} – ${shortDate(to)}, ${to.year}"
    }

    fun weekdayDate(d: LocalDate): String = "${weekdayAbbr(d.dayOfWeek)}, ${shortDate(d)}"

    /** Transaction list group header: "Today", "Yesterday · Fri, Nov 27", "Tue, Nov 24"; adds the year when it differs. */
    fun dayHeader(d: LocalDate, today: LocalDate): String {
        val base = weekdayDate(d) + if (d.year != today.year) ", ${d.year}" else ""
        return when (d) {
            today -> "Today · $base"
            today.minus(DatePeriod(days = 1)) -> "Yesterday · $base"
            else -> base
        }
    }

    /** Whole days left in [month] after [today] (2 on Sat, Nov 28). Zero outside the month. */
    fun daysLeft(month: YearMonth, today: LocalDate): Int =
        if (today.yearMonth != month) 0 else today.daysUntil(month.lastDay)

    /** "2 days left", "1 day left", "Last day". */
    fun daysLeftText(month: YearMonth, today: LocalDate): String? {
        if (today.yearMonth != month) return null
        return daysLeftText(daysLeft(month, today))
    }

    /** [daysLeftText] for a count already worked out (the server's `daysLeft`). */
    fun daysLeftText(left: Int): String = when (left) {
        0 -> "Last day"
        1 -> "1 day left"
        else -> "$left days left"
    }

    /** "just now", "2 min ago", "3 hours ago", "yesterday", "Nov 27". */
    fun ago(then: Instant, now: Instant, today: LocalDate? = null, thenDate: LocalDate? = null): String {
        val d: Duration = now - then
        return when {
            d.inWholeMinutes < 1 -> "just now"
            d.inWholeMinutes < 60 -> "${d.inWholeMinutes} min ago"
            d.inWholeHours == 1L -> "1 hour ago"
            d.inWholeHours < 24 -> "${d.inWholeHours} hours ago"
            d.inWholeHours < 48 -> "yesterday"
            thenDate != null -> shortDate(thenDate)
            else -> "${d.inWholeDays} days ago"
        }
    }

    /** "3 transactions", "1 transaction". */
    fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
}

data class DayGroup(val date: LocalDate, val header: String, val items: List<Transaction>)

/** Groups newest-first transactions by day with headers for the list. */
fun groupByDay(transactions: List<Transaction>, today: LocalDate): List<DayGroup> =
    transactions.groupBy { it.date }
        .toList()
        .sortedByDescending { it.first }
        .map { (d, items) -> DayGroup(d, Formatters.dayHeader(d, today), items) }

/** Overview's "Recent transactions": today and the [RECENT_DAYS] days before it. */
const val RECENT_DAYS = 2

/** Newest-first transactions from the last [days] days (and today), grouped by day. */
fun recentByDay(transactions: List<Transaction>, today: LocalDate, days: Int = RECENT_DAYS): List<DayGroup> =
    groupByDay(transactions.filter { it.date >= today.minus(DatePeriod(days = days)) && it.date <= today }, today)

/** Signed-in devices row subtitle: "This device · active now", "iOS · active 3 hours ago", "Web · active now". */
fun deviceSubtitle(device: com.qualityspend.shared.model.Device, now: Instant): String {
    if (device.current) return "This device · active now"
    val platform = when (device.platform) { "android" -> "Android"; "ios" -> "iOS"; "web" -> "Web"; else -> device.platform }
    val d = now - device.lastActiveAt
    val active = if (d < com.qualityspend.shared.core.DevicePolicy.ACTIVE_NOW) "active now" else "active " + Formatters.ago(device.lastActiveAt, now)
    return "$platform · $active"
}

/** Connection row: "Connected · updated 2 min ago", "Needs re-auth", "Connected · syncing history…". */
fun connectionSubtitle(c: com.qualityspend.shared.model.Connection, now: Instant): String =
    if (c.status == com.qualityspend.shared.model.ConnectionStatus.NeedsReauth) "Needs re-auth"
    else listOfNotNull("Connected", connectionSyncDetail(c, now)).joinToString(" · ")

/**
 * Just the sync part, for a row that shows the status as a chip: "updated 2 min ago" (when Plaid last checked the
 * bank), "synced 2 min ago" (only when the server hasn't read that yet), "syncing history…", "syncing paused" (needs
 * re-auth), or null before the first sync.
 */
fun connectionSyncDetail(c: com.qualityspend.shared.model.Connection, now: Instant): String? = when {
    c.status == com.qualityspend.shared.model.ConnectionStatus.NeedsReauth -> "syncing paused"
    c.historyPending -> "syncing history…"
    c.bankCheckedAt != null -> "updated " + Formatters.ago(c.bankCheckedAt, now)
    c.lastSyncedAt != null -> "synced " + Formatters.ago(c.lastSyncedAt, now)
    else -> null
}

/**
 * What a connection (one bank login) is called on Accounts and Overview: a single account goes by its own
 * name ("BCU Visa Signature ••4417"); several go by the bank's ("Baxter Credit Union"), not whichever
 * account sorts first. Falls back to the first account, then "Bank account".
 */
fun connectionTitle(c: com.qualityspend.shared.model.Connection): String =
    c.accounts.singleOrNull()?.displayName ?: c.institutionName ?: c.accounts.firstOrNull()?.displayName ?: "Bank account"

/**
 * Accounts card subtitle: "Baxter Credit Union · via Plaid", plus " · 2 accounts" when there are several.
 * When [connectionTitle] is already the bank's name, the bank is left out ("via Plaid · 2 accounts").
 */
fun connectionSourceText(c: com.qualityspend.shared.model.Connection): String {
    val titledByBank = c.accounts.size > 1 && c.institutionName != null
    val source = if (titledByBank) "via Plaid" else (c.institutionName ?: "Bank") + " · via Plaid"
    return source + if (c.accounts.size > 1) " · ${c.accounts.size} accounts" else ""
}

/**
 * Accounts card detail line: "Last synced 2 min ago · updates arrive automatically", the history-pending
 * note, or the re-auth explanation.
 */
fun connectionDetail(c: com.qualityspend.shared.model.Connection, now: Instant): String = when {
    c.status == com.qualityspend.shared.model.ConnectionStatus.NeedsReauth ->
        "Syncing is paused. Fix opens Plaid to sign in again; every device resumes."
    c.historyPending -> "Syncing your history. This can take a few minutes."
    else -> Formatters.syncedDetail(c, now)
}

/**
 * "Bank checked 13 hours ago · updates arrive automatically" (when Plaid last pulled from the bank), "Last synced 2 min
 * ago · updates arrive automatically" until the server has read that, or "Updates arrive automatically" before the first sync.
 */
fun Formatters.syncedDetail(c: com.qualityspend.shared.model.Connection, now: Instant): String =
    c.bankCheckedAt?.let { "Bank checked ${ago(it, now)} · updates arrive automatically" }
        ?: c.lastSyncedAt?.let { "Last synced ${ago(it, now)} · updates arrive automatically" } ?: "Updates arrive automatically"
