package com.qualityspend.shared.model

import com.qualityspend.shared.api.DismissedSeriesDto
import com.qualityspend.shared.api.UpcomingItemDto
import com.qualityspend.shared.api.UpcomingListDto
import kotlinx.datetime.LocalDate

/*
 * Upcoming expenses (design/upcoming-expenses/plan.md). The server (`UpcomingPlanner`) decides every status, section,
 * date bound, card row and total for the client's `today`; these types only carry them. The enums' [wire] values are
 * the API's, and the backend planner uses these same enums, so the two can't drift. Apps parse leniently: an unknown
 * value from a newer server reads as a safe default.
 */

enum class UpcomingStatus(val wire: String) {
    /** Next charge is today or later (`today ≤ latest`). */
    Upcoming("upcoming"),
    /** Past its latest expected date with no charge yet; leaves the list after `dropAfter`. */
    Late("late"),
    /** No cadence (labeled Recurring by hand, not enough charges to tell). */
    Unknown("unknown");

    companion object {
        fun parse(s: String): UpcomingStatus = entries.firstOrNull { it.wire == s } ?: Unknown
    }
}

enum class UpcomingSection(val wire: String) {
    Late("late"), Next30("next30"), Later("later"), Unknown("unknown");

    companion object {
        fun parse(s: String): UpcomingSection = entries.firstOrNull { it.wire == s } ?: Later
    }
}

/** How the next date reads: one date, a range, "Around …", "By …" (today is inside the range), or no date. */
enum class UpcomingDateKind(val wire: String) {
    Single("single"), Range("range"), Around("around"), By("by"), Unknown("unknown");

    companion object {
        fun parse(s: String): UpcomingDateKind = entries.firstOrNull { it.wire == s } ?: Unknown
    }
}

/** [Labeled]: a series only because one of its charges was labeled Recurring by hand. */
enum class UpcomingSource(val wire: String) {
    Detected("detected"), Labeled("labeled");

    companion object {
        fun parse(s: String): UpcomingSource = entries.firstOrNull { it.wire == s } ?: Detected
    }
}

enum class UpcomingCadence(val wire: String) {
    Weekly("weekly"), Biweekly("biweekly"), Monthly("monthly"), Quarterly("quarterly"), Yearly("yearly");

    companion object {
        /** Null for null or a value this build doesn't know (reads as no cadence). */
        fun parse(s: String?): UpcomingCadence? = entries.firstOrNull { it.wire == s }
    }
}

/** One recurring series as the server planned it. Dates are null when [dateKind] is [UpcomingDateKind.Unknown]. */
data class UpcomingCharge(
    /** Opaque; never parse it. */
    val id: String,
    val merchant: String,
    val status: UpcomingStatus,
    val section: UpcomingSection,
    /** One of Overview card's rows (the server picks them). */
    val onCard: Boolean,
    val cadence: UpcomingCadence?,
    /** A monthly series that steps by days ("Every 28 days"); null otherwise. */
    val stepDays: Int?,
    val expectedOn: LocalDate?,
    val earliest: LocalDate?,
    val latest: LocalDate?,
    val dateKind: UpcomingDateKind,
    /** A late series leaves the list after this date. */
    val dropAfter: LocalDate?,
    val usual: Money,
    /** Show "about $84" (whole dollars) instead of the exact amount. */
    val amountVaries: Boolean,
    /** Lowest and highest of the last 6 posted charges; null before any has posted. */
    val min: Money?,
    val max: Money?,
    /** How many posted charges [min]..[max] cover (up to 6). */
    val recentCount: Int,
    val lastChargedOn: LocalDate,
    val last: Money,
    val lastPending: Boolean,
    val source: UpcomingSource,
)

/** A merchant hidden with "Not recurring" ("Bring back" restores it). */
data class DismissedSeries(val id: String, val merchant: String)

/**
 * GET /v1/upcoming as of [today] (the date the server used). [items] are in the server's order (section, then date).
 * The list is stale once the device's date isn't [today]: see `UpcomingRepository.isStale`.
 */
data class UpcomingList(
    val today: LocalDate,
    val horizonDays: Int,
    val items: List<UpcomingCharge>,
    /** Every expected charge in the next [horizonDays] days; late and unknown series aren't counted. */
    val total: Money,
    /** Some counted amount varies or some counted date isn't exact: "About $2,356". */
    val totalApprox: Boolean,
    val dismissed: List<DismissedSeries>,
) {
    /** Overview card's rows, in order (the server marks them). */
    val cardItems: List<UpcomingCharge> get() = items.filter { it.onCard }

    /** One section's rows, in the server's order. */
    fun section(section: UpcomingSection): List<UpcomingCharge> = items.filter { it.section == section }

    fun item(id: String): UpcomingCharge? = items.firstOrNull { it.id == id }

    /**
     * The one stale rule (§2.6): the list was made for the device's date [localToday]. A list that isn't fresh shows
     * absolute dates and no totals until a refetch succeeds; `UpcomingRepository.isStale` is its negation.
     */
    fun isFreshFor(localToday: LocalDate): Boolean = today == localToday
}

internal fun UpcomingListDto.toDomain() = UpcomingList(
    today = LocalDate.parse(today),
    horizonDays = horizonDays,
    items = items.map { it.toDomain() },
    total = Money(totalCents),
    totalApprox = totalApprox,
    dismissed = dismissed.map { it.toDomain() },
)

internal fun UpcomingItemDto.toDomain() = UpcomingCharge(
    id = id,
    merchant = merchant,
    status = UpcomingStatus.parse(status),
    section = UpcomingSection.parse(section),
    onCard = onCard,
    cadence = UpcomingCadence.parse(cadence),
    stepDays = stepDays,
    expectedOn = expectedOn?.let(LocalDate::parse),
    earliest = earliest?.let(LocalDate::parse),
    latest = latest?.let(LocalDate::parse),
    dateKind = UpcomingDateKind.parse(dateKind),
    dropAfter = dropAfter?.let(LocalDate::parse),
    usual = Money(usualCents),
    amountVaries = amountVaries,
    min = minCents?.let(::Money),
    max = maxCents?.let(::Money),
    recentCount = recentCount,
    lastChargedOn = LocalDate.parse(lastChargedOn),
    last = Money(lastCents),
    lastPending = lastPending,
    source = UpcomingSource.parse(source),
)

internal fun DismissedSeriesDto.toDomain() = DismissedSeries(id, merchant)

/** The wire form (fakes and web fixtures). */
fun UpcomingList.toDto() = UpcomingListDto(
    today = today.toString(),
    horizonDays = horizonDays,
    totalCents = total.cents,
    totalApprox = totalApprox,
    items = items.map { it.toDto() },
    dismissed = dismissed.map { DismissedSeriesDto(it.id, it.merchant) },
)

fun UpcomingCharge.toDto() = UpcomingItemDto(
    id = id, merchant = merchant, status = status.wire, section = section.wire, onCard = onCard,
    cadence = cadence?.wire, stepDays = stepDays,
    expectedOn = expectedOn?.toString(), earliest = earliest?.toString(), latest = latest?.toString(),
    dateKind = dateKind.wire, dropAfter = dropAfter?.toString(),
    usualCents = usual.cents, amountVaries = amountVaries, minCents = min?.cents, maxCents = max?.cents, recentCount = recentCount,
    lastChargedOn = lastChargedOn.toString(), lastCents = last.cents, lastPending = lastPending, source = source.wire,
)
