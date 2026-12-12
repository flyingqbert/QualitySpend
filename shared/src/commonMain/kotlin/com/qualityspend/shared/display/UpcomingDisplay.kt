package com.qualityspend.shared.display

import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingCharge
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs

/**
 * Upcoming's words (design/upcoming-expenses/plan.md §5, §6): dates, cadence, amounts, subtitles, totals and spoken
 * text. **Words only**: the server decides status, section, date kind, card rows and the total; nothing here
 * recomputes them. Android, iOS and the web (`upcomingWords.ts`, against `web/test/golden/upcoming.json`) show these.
 *
 * [fresh]: the list's `today` is the device's date (`!UpcomingRepository.isStale`). A stale list never shows relative
 * words ("Today", "Tomorrow", "Mon, Dec 14" for being near) or totals: rows read absolute dates ("Fri, Dec 11").
 *
 * Date words, for a fresh list:
 * - single: "Today", "Tomorrow", within 6 days the weekday ("Mon, Dec 14"), otherwise "Dec 14";
 * - range: "Dec 16–19", "Dec 30–Jan 2"; a range that starts tomorrow reads "Tomorrow–Dec 19";
 * - around: "Around Dec 22" ("Around tomorrow");
 * - by (today is inside the range): "By Dec 19"; "By tomorrow" when it ends tomorrow; "Today" when it ends today.
 * A date more than 6 months away in another year gets its year ("Mar 2, 2028"); "Dec 30–Jan 2" doesn't.
 */
object UpcomingDisplay {
    const val TITLE = "Upcoming"
    const val SEE_ALL = "See all"
    const val SEE_ALL_LABEL = "See all upcoming charges"
    const val SHOW_DETAILS = "Show details"
    const val CARD_EMPTY = "Nothing due in the next 30 days."
    const val LATE = "Late"
    const val LATER = "Later"
    const val DATE_UNKNOWN = "Date unknown"
    const val NOT_RECURRING = "Not recurring"
    const val NOT_RECURRING_SUBTITLE = "Stop showing it here and stop labeling new charges Recurring"
    const val NOT_RECURRING_LABEL = "Mark not recurring"
    const val BRING_BACK = "Bring back"
    const val UNDO = "Undo"
    const val TRY_AGAIN = "Try again"
    const val INFO_NOTE = "Found from charges that repeat. Label a purchase Recurring to add its merchant."
    const val EMPTY_TITLE = "No recurring charges yet"
    const val EMPTY_BODY =
        "Subscriptions and bills show up here after they've been charged a few times. To add one now, label a purchase Recurring."
    const val NEXT_CHARGE = "Next charge"
    const val USUALLY = "Usually"
    const val HOW_OFTEN = "How often"
    const val RECENT_CHARGES = "Recent charges"
    const val UNKNOWN_NOTE = "Not enough charges yet to tell when it repeats."

    /** A date further than this from today, in another year, shows its year. */
    private const val YEAR_AFTER_DAYS = 183
    /** Up to this many days ahead, a single date reads as its weekday. */
    private const val WEEKDAY_DAYS = 6

    // ---------- rows

    /** The next date's words ("Tomorrow", "Dec 16–19", "Around Dec 22", "By Dec 19", "Date unknown"). */
    fun dateText(item: UpcomingCharge, today: LocalDate, fresh: Boolean): String {
        val expected = item.expectedOn
        val earliest = item.earliest
        val latest = item.latest
        return when (item.dateKind) {
            UpcomingDateKind.Single -> expected?.let { day(it, today, fresh) }
            UpcomingDateKind.Range -> if (earliest != null && latest != null) range(earliest, latest, today, fresh) else expected?.let { day(it, today, fresh) }
            UpcomingDateKind.Around -> expected?.let { "Around " + (relative(it, today, fresh)?.lowercase() ?: plain(it, today)) }
            UpcomingDateKind.By -> (latest ?: expected)?.let { by(it, today, fresh) }
            UpcomingDateKind.Unknown -> null
        } ?: DATE_UNKNOWN
    }

    /** "Weekly", "Every 2 weeks", "Every 28 days", "Monthly", "Every 3 months", "Yearly"; null without a cadence. */
    fun cadenceText(item: UpcomingCharge): String? = when (item.cadence) {
        UpcomingCadence.Weekly -> "Weekly"
        UpcomingCadence.Biweekly -> "Every 2 weeks"
        UpcomingCadence.Monthly -> item.stepDays?.let { "Every $it days" } ?: "Monthly"
        UpcomingCadence.Quarterly -> "Every 3 months"
        UpcomingCadence.Yearly -> "Yearly"
        null -> null
    }

    /** "$15.49", or "about $84" (whole dollars) when the amount varies. */
    fun amountText(item: UpcomingCharge): String = if (item.amountVaries) "about " + item.usual.formatWhole() else item.usual.format()

    /**
     * The row's second line. Upcoming: "{date} · {cadence}". Late: "Late · expected Dec 3" on Overview's card
     * ([onCard] true), "Expected Dec 3 · Monthly" on the screen (under the Late header). Unknown: "Last charged Feb 9 ·
     * labeled Recurring".
     */
    fun subtitle(item: UpcomingCharge, today: LocalDate, fresh: Boolean, onCard: Boolean): String = when (item.status) {
        UpcomingStatus.Late -> {
            val expected = (item.expectedOn ?: item.latest)?.let { plain(it, today) }
            when {
                expected == null -> listOfNotNull(LATE, cadenceText(item)).joinToString(" · ")
                onCard -> "Late · expected $expected"
                else -> listOfNotNull("Expected $expected", cadenceText(item)).joinToString(" · ")
            }
        }
        UpcomingStatus.Unknown -> lastCharged(item, today)
        UpcomingStatus.Upcoming -> listOfNotNull(dateText(item, today, fresh), cadenceText(item)).joinToString(" · ")
    }

    /**
     * One TalkBack / VoiceOver node per row: "Xcel Energy, about 84 dollars, expected between December 16 and 19, monthly",
     * "Spotify, late, expected December 3, $11.99, monthly", "Costco Membership, $65.00, date unknown, last charged February 9".
     */
    fun accessibilityText(item: UpcomingCharge, today: LocalDate, fresh: Boolean): String {
        val cadence = cadenceText(item)?.lowercase()
        val amount = spokenAmount(item)
        return when (item.status) {
            UpcomingStatus.Late -> listOfNotNull(
                item.merchant, "late", (item.expectedOn ?: item.latest)?.let { "expected " + spokenPlain(it, today) }, amount, cadence,
            )
            UpcomingStatus.Unknown -> listOf(item.merchant, amount, "date unknown", "last charged " + spokenPlain(item.lastChargedOn, today))
            UpcomingStatus.Upcoming -> listOfNotNull(item.merchant, amount, spokenDate(item, today, fresh), cadence)
        }.joinToString(", ")
    }

    // ---------- card and screen

    /** "About $2,356 in the next 30 days" / "$1,612.49 in the next 30 days"; null when stale or nothing is counted. */
    fun totalText(list: UpcomingList, fresh: Boolean): String? {
        if (!fresh || list.total.isZero) return null
        val amount = if (list.totalApprox) "About " + list.total.formatWhole() else list.total.format()
        return "$amount in the next ${list.horizonDays} days"
    }

    /** "Nothing due in the next 30 days." when the server put nothing in Next 30 days (the card's only line then). */
    fun cardEmptyText(list: UpcomingList): String? = CARD_EMPTY.takeIf { list.section(UpcomingSection.Next30).isEmpty() }

    /** "Late", "Next 30 days · about $2,356" (no total when stale), "Later", "Date unknown". */
    fun sectionTitle(section: UpcomingSection, list: UpcomingList, fresh: Boolean): String = when (section) {
        UpcomingSection.Late -> LATE
        UpcomingSection.Next30 -> {
            val title = "Next ${list.horizonDays} days"
            val total = if (fresh && !list.total.isZero) (if (list.totalApprox) "about " + list.total.formatWhole() else list.total.format()) else null
            listOfNotNull(title, total).joinToString(" · ")
        }
        UpcomingSection.Later -> LATER
        UpcomingSection.Unknown -> DATE_UNKNOWN
    }

    /** The screen's sections in order, leaving out empty ones. */
    fun sections(list: UpcomingList): List<UpcomingSection> = UpcomingSection.entries.filter { list.section(it).isNotEmpty() }

    /** "Xcel Energy won't show as upcoming." (snackbar after Not recurring, with [UNDO]). */
    fun dismissedMessage(merchant: String): String = "$merchant won't show as upcoming."

    /** "Xcel Energy is back in Upcoming." (after Bring back). */
    fun restoredMessage(merchant: String): String = "$merchant is back in Upcoming."

    // ---------- series sheet

    /** The series sheet's summary. Notes are null when they don't apply; [accessibilityText] reads the whole card. */
    data class SheetModel(
        val title: String,
        val nextCharge: String,
        val usually: String,
        /** Null without a cadence: leave the row out. */
        val howOften: String?,
        /** "Between $71.40 and $97.12 over the last 6 charges." (amount varies). */
        val rangeNote: String?,
        /** "Expected Dec 3, no charge yet. It leaves this list if nothing comes by Jan 2." */
        val lateNote: String?,
        /** "Not enough charges yet to tell when it repeats." */
        val unknownNote: String?,
        /** "Charged Dec 11 · pending" (the newest charge hasn't posted). */
        val pendingNote: String?,
        val accessibilityText: String,
    )

    fun sheetModel(item: UpcomingCharge, today: LocalDate, fresh: Boolean): SheetModel {
        val next = when (item.status) {
            UpcomingStatus.Late -> LATE
            UpcomingStatus.Unknown -> DATE_UNKNOWN
            UpcomingStatus.Upcoming -> dateText(item, today, fresh)
        }
        val min = item.min
        val max = item.max
        val range = if (item.amountVaries && min != null && max != null) "Between ${min.format()} and ${max.format()} over the last ${item.recentCount} charges." else null
        val late = if (item.status == UpcomingStatus.Late) {
            val expected = item.expectedOn ?: item.latest
            listOfNotNull(
                expected?.let { "Expected ${plain(it, today)}, no charge yet." } ?: "No charge yet.",
                item.dropAfter?.let { "It leaves this list if nothing comes by ${plain(it, today)}." },
            ).joinToString(" ")
        } else null
        val unknown = UNKNOWN_NOTE.takeIf { item.status == UpcomingStatus.Unknown }
        val pending = if (item.lastPending) "Charged ${plain(item.lastChargedOn, today)} · pending" else null
        val howOften = cadenceText(item)
        val spokenNext = when (item.status) {
            UpcomingStatus.Late -> "late"
            UpcomingStatus.Unknown -> "date unknown"
            UpcomingStatus.Upcoming -> spokenDate(item, today, fresh).removePrefix("expected ")
        }
        // Spoken: dates spelled out ("December 3"), like the rows.
        val spokenLate = if (item.status == UpcomingStatus.Late) {
            listOfNotNull(
                (item.expectedOn ?: item.latest)?.let { "Expected ${spokenPlain(it, today)}, no charge yet." } ?: "No charge yet.",
                item.dropAfter?.let { "It leaves this list if nothing comes by ${spokenPlain(it, today)}." },
            ).joinToString(" ")
        } else null
        val spoken = listOfNotNull(
            "$NEXT_CHARGE, $spokenNext.",
            "$USUALLY, ${spokenAmount(item)}.",
            howOften?.let { "$HOW_OFTEN, ${it.lowercase()}." },
            range, spokenLate, unknown,
            if (item.lastPending) "Charged ${spokenPlain(item.lastChargedOn, today)}, pending." else null,
        ).joinToString(" ")
        return SheetModel(item.merchant, next, amountText(item), howOften, range, late, unknown, pending, spoken)
    }

    // ---------- date words

    private fun lastCharged(item: UpcomingCharge, today: LocalDate): String =
        "Last charged ${plain(item.lastChargedOn, today)}" + if (item.source == UpcomingSource.Labeled) " · labeled Recurring" else ""

    private fun needsYear(d: LocalDate, today: LocalDate) = d.year != today.year && abs(today.daysUntil(d)) >= YEAR_AFTER_DAYS

    /** "Dec 14", or "Mar 2, 2028" far off in another year. */
    private fun plain(d: LocalDate, today: LocalDate) = Formatters.shortDate(d) + if (needsYear(d, today)) ", ${d.year}" else ""

    /** "Today" / "Tomorrow" on a fresh list; null otherwise. */
    private fun relative(d: LocalDate, today: LocalDate, fresh: Boolean): String? = if (!fresh) null else when (today.daysUntil(d)) {
        0 -> "Today"
        1 -> "Tomorrow"
        else -> null
    }

    /** A single date: "Today", "Tomorrow", "Mon, Dec 14" (within 6 days), "Dec 14"; stale: always "Fri, Dec 11". */
    private fun day(d: LocalDate, today: LocalDate, fresh: Boolean): String {
        relative(d, today, fresh)?.let { return it }
        val near = today.daysUntil(d) in 2..WEEKDAY_DAYS
        return if (!fresh || near) Formatters.weekdayDate(d) + if (needsYear(d, today)) ", ${d.year}" else "" else plain(d, today)
    }

    /** "Dec 16–19", "Dec 30–Jan 2", "Tomorrow–Dec 19", "Mar 2–5, 2028", "Dec 30, 2027–Jan 2, 2028". */
    private fun range(a: LocalDate, b: LocalDate, today: LocalDate, fresh: Boolean): String {
        if (fresh && today.daysUntil(a) == 1) return "Tomorrow–" + plain(b, today)
        if (!needsYear(a, today) && !needsYear(b, today)) {
            return Formatters.shortDate(a) + "–" + if (a.month == b.month && a.year == b.year) "${b.day}" else Formatters.shortDate(b)
        }
        return if (a.year == b.year) {
            Formatters.shortDate(a) + "–" + (if (a.month == b.month) "${b.day}" else Formatters.shortDate(b)) + ", ${b.year}"
        } else {
            "${Formatters.shortDate(a)}, ${a.year}–${Formatters.shortDate(b)}, ${b.year}"
        }
    }

    /** "By Dec 19", "By tomorrow", or "Today" when the range ends today. */
    private fun by(latest: LocalDate, today: LocalDate, fresh: Boolean): String = when (relative(latest, today, fresh)) {
        "Today" -> "Today"
        "Tomorrow" -> "By tomorrow"
        else -> "By " + plain(latest, today)
    }

    // ---------- spoken

    private fun spokenAmount(item: UpcomingCharge): String =
        if (item.amountVaries) "about " + item.usual.formatWhole().removePrefix("$") + " dollars" else item.usual.format()

    /** "December 14", or "March 2, 2028" far off in another year. */
    private fun spokenPlain(d: LocalDate, today: LocalDate) =
        "${Formatters.monthName(d.month)} ${d.day}" + if (needsYear(d, today)) ", ${d.year}" else ""

    private fun spokenWeekday(d: LocalDate) = d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }

    private fun spokenDay(d: LocalDate, today: LocalDate, fresh: Boolean): String {
        relative(d, today, fresh)?.let { return it.lowercase() }
        val near = today.daysUntil(d) in 2..WEEKDAY_DAYS
        return if (!fresh || near) spokenWeekday(d) + ", " + spokenPlain(d, today) else spokenPlain(d, today)
    }

    /** "expected between December 16 and 19", "expected tomorrow", "expected around December 22", "expected by December 19". */
    private fun spokenDate(item: UpcomingCharge, today: LocalDate, fresh: Boolean): String {
        val expected = item.expectedOn
        val earliest = item.earliest
        val latest = item.latest
        val words = when (item.dateKind) {
            UpcomingDateKind.Single -> expected?.let { spokenDay(it, today, fresh) }
            UpcomingDateKind.Range -> if (earliest != null && latest != null) {
                val tomorrow = fresh && today.daysUntil(earliest) == 1
                val sameMonth = earliest.month == latest.month && earliest.year == latest.year
                when {
                    tomorrow -> "between tomorrow and " + spokenPlain(latest, today)
                    sameMonth -> "between ${Formatters.monthName(earliest.month)} ${earliest.day} and ${latest.day}" +
                        if (needsYear(latest, today)) ", ${latest.year}" else ""
                    else -> "between ${spokenPlain(earliest, today)} and ${spokenPlain(latest, today)}"
                }
            } else expected?.let { spokenDay(it, today, fresh) }
            UpcomingDateKind.Around -> expected?.let { "around " + (relative(it, today, fresh)?.lowercase() ?: spokenPlain(it, today)) }
            UpcomingDateKind.By -> (latest ?: expected)?.let {
                when (relative(it, today, fresh)) {
                    "Today" -> "today"
                    "Tomorrow" -> "by tomorrow"
                    else -> "by " + spokenPlain(it, today)
                }
            }
            UpcomingDateKind.Unknown -> null
        }
        return words?.let { "expected $it" } ?: "date unknown"
    }
}

