package com.qualityspend.service

import kotlinx.serialization.Serializable

/*
 * Upcoming's wire types (design/upcoming-expenses/plan.md §7). They live in the backend for Phase 1 (backend only);
 * Phase 2 moves them to shared `api/Dtos` with the same names and fields. The wire stays the same, but the spec will
 * change: status, section, dateKind, source and cadence become enums there, so openapi.yaml lists their values
 * (regenerate with `./gradlew :backend:openApi`).
 * Dates are YYYY-MM-DD; money is integer cents (positive = spent).
 */

/** GET /v1/upcoming: every listed series as of [today] (the client's date when it was within 2 days of the server's). */
@Serializable
data class UpcomingListDto(
    val today: String,
    val horizonDays: Int,
    /** Every expected charge in [today, today + 29] (a weekly series once per week); late and unknown not counted. */
    val totalCents: Long,
    /** Some counted amount varies or some counted date isn't a single date. */
    val totalApprox: Boolean,
    /** In section order (late, next30, later, unknown), by date within a section. */
    val items: List<UpcomingItemDto>,
    /** Merchants hidden with "Not recurring", by name. */
    val dismissed: List<DismissedSeriesDto>,
)

@Serializable
data class UpcomingItemDto(
    /** Opaque; stable while the merchant key is. */
    val id: String,
    val merchant: String,
    /** upcoming | late | unknown */
    val status: String,
    /** late | next30 | later | unknown */
    val section: String,
    /** One of Overview card's rows (at most 4, at most 1 late). */
    val onCard: Boolean,
    /** weekly | biweekly | monthly | quarterly | yearly; null when unknown. */
    val cadence: String?,
    /** Monthly that steps by days ("Every 28 days"); null for calendar monthly and the rest. */
    val stepDays: Int?,
    val expectedOn: String?,
    val earliest: String?,
    val latest: String?,
    /** single | range | around | by | unknown */
    val dateKind: String,
    /** A late series leaves the list after this date. */
    val dropAfter: String?,
    val usualCents: Long,
    val amountVaries: Boolean,
    /** Lowest and highest of the last 6 posted charges; null before any has posted. */
    val minCents: Long?,
    val maxCents: Long?,
    val lastChargedOn: String,
    val lastCents: Long,
    val lastPending: Boolean,
    /** detected | labeled (a series only because a charge was labeled Recurring by hand) */
    val source: String,
)

@Serializable
data class DismissedSeriesDto(val id: String, val merchant: String)

/** POST /v1/upcoming/{id}/dismiss and /restore. */
@Serializable
data class UpcomingDismissResult(val id: String, val dismissed: Boolean)
