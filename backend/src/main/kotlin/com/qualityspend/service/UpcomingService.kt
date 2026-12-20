package com.qualityspend.service

import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.service.RecurringDetector.Series
import com.qualityspend.shared.api.DismissedSeriesDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.UpcomingDismissResult
import com.qualityspend.shared.api.UpcomingItemDto
import com.qualityspend.shared.api.UpcomingListDto
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID
import kotlin.math.abs

/** How far a client's `today` may be from the server's date. */
private const val TODAY_TOLERANCE_DAYS = 2L

/** The client's `today` ([param]) when it parses and is within [TODAY_TOLERANCE_DAYS] of the server's date in [zone]; else the server's. */
internal fun clientToday(param: String?, clock: Clock, zone: ZoneId): LocalDate {
    val server = clock.today(zone)
    val client = param?.let { try { LocalDate.parse(it) } catch (e: DateTimeParseException) { null } } ?: return server
    return if (abs(ChronoUnit.DAYS.between(server, client)) <= TODAY_TOLERANCE_DAYS) client else server
}

/**
 * Upcoming expenses (design/upcoming-expenses/plan.md): recurring series from the data owner's Overview charges
 * ([OVERVIEW_TRANSACTIONS], not excluded, positive, pending included), planned by [UpcomingPlanner], plus "Not
 * recurring" (hide a merchant) and "Bring back". [ownerId] is always the family's data owner; [personId] only
 * records who hid a merchant.
 */
class UpcomingService(private val db: Db, private val clock: Clock, private val tagger: RecurringTagger = RecurringTagger()) {

    /** [clientToday] against the server's UTC date. */
    fun today(param: String?): LocalDate = clientToday(param, clock, ZoneOffset.UTC)

    suspend fun list(ownerId: UUID, today: LocalDate): UpcomingListDto = db.readTx {
        val all = load(ownerId)
        val plan = UpcomingPlanner.plan(all.listed().map { all.id(it) to it }, today)
        UpcomingListDto(
            today = today.toString(),
            horizonDays = UpcomingPlanner.HORIZON_DAYS,
            totalCents = plan.totalCents,
            totalApprox = plan.totalApprox,
            items = plan.items.map { it.toDto() },
            dismissed = all.dismissed.map { (key, merchant) -> DismissedSeriesDto(seriesId(ownerId, key), merchant) }
                .sortedWith(compareBy({ it.merchant.lowercase() }, { it.id })),
        )
    }

    /**
     * A series' newest [CHARGES] charges, newest first. 404 unless [id] is one of the owner's series that's listed or
     * hidden and not gone as of [today].
     */
    suspend fun charges(ownerId: UUID, id: String, today: LocalDate): List<TransactionDto> = db.readTx {
        val all = load(ownerId)
        val series = all.series.firstOrNull { all.id(it) == id && (it.key in all.dismissed || it in all.listed()) }
            ?.takeIf { UpcomingPlanner.item(id, it, today) != null }
            ?: throw notFound(SERIES)
        val ids = series.charges.take(CHARGES).map { it.id }
        val rows = query("SELECT * FROM transactions WHERE user_id = ? AND id = ANY(?)", ownerId, uuids(ids)) { it.toRow() }
            .associateBy { it.id }
        toDtos(ids.mapNotNull { rows[it] })
    }

    /** Hides [id]'s merchant from Upcoming and from new Recurring labels. Idempotent. */
    suspend fun dismiss(ownerId: UUID, personId: UUID, id: String): UpcomingDismissResult = db.tx {
        val all = load(ownerId)
        val series = all.series.firstOrNull { all.id(it) == id }
        when {
            series != null -> update(
                """INSERT INTO recurring_dismissals (owner_id, merchant_key, merchant, key_version, dismissed_by)
                   VALUES (?, ?, ?, ?, ?) ON CONFLICT (owner_id, merchant_key) DO NOTHING""",
                ownerId, series.key, series.merchant, RecurringDetector.MERCHANT_KEY_VERSION, personId,
            )
            all.dismissed.keys.none { seriesId(ownerId, it) == id } -> throw notFound(SERIES)
        }
        UpcomingDismissResult(id, dismissed = true)
    }

    /**
     * Brings [id]'s merchant back, and labels the charges that arrived while it was hidden right away. Idempotent: Undo
     * after someone else already brought it back is a no-op.
     */
    suspend fun restore(ownerId: UUID, id: String): UpcomingDismissResult = db.tx {
        val all = load(ownerId)
        val key = all.dismissed.keys.firstOrNull { seriesId(ownerId, it) == id }
        when {
            key != null -> {
                update("DELETE FROM recurring_dismissals WHERE owner_id = ? AND merchant_key = ?", ownerId, key)
                tagger.tag(this, ownerId)
            }
            all.series.none { all.id(it) == id } -> throw notFound(SERIES)
        }
        UpcomingDismissResult(id, dismissed = false)
    }

    /**
     * The merchant key and stored name behind [id], one of [ownerId]'s series: detected (listed or not) or hidden.
     * Null when the id maps to neither. For notification mutes, which are stored by merchant key.
     */
    internal fun findSeries(tx: Tx, ownerId: UUID, id: String): Pair<String, String>? = with(tx) {
        val all = load(ownerId)
        all.series.firstOrNull { all.id(it) == id }?.let { it.key to it.merchant }
            ?: all.dismissed.entries.firstOrNull { seriesId(ownerId, it.key) == id }?.let { it.key to it.value }
    }

    /**
     * The planner's items for [ownerId] as of [today], each with its series' merchant key (what notification rows and
     * muted series are keyed by). The same items `/v1/upcoming` lists. For the E3 notification evaluator.
     */
    internal fun planned(tx: Tx, ownerId: UUID, today: LocalDate): List<Pair<String, UpcomingPlanner.Item>> = with(tx) {
        val all = load(ownerId)
        val listed = all.listed()
        val keys = listed.associate { all.id(it) to it.key }
        UpcomingPlanner.plan(listed.map { all.id(it) to it }, today).items.mapNotNull { item -> keys[item.id]?.let { it to item } }
    }

    private class Loaded(
        val ownerId: UUID,
        val series: List<Series>,
        /** Charges (in the planner input) that carry the Recurring label, by hand or by the tagger. */
        val labeled: Set<UUID>,
        /** Hidden merchant key to its stored name. */
        val dismissed: Map<String, String>,
    ) {
        private val ids = HashMap<String, String>()
        fun id(s: Series): String = ids.getOrPut(s.key) { seriesId(ownerId, s.key) }

        /** Listed: at least one charge carries the Recurring label, and the merchant isn't hidden. */
        fun listed(): List<Series> = series.filter { s -> s.key !in dismissed && s.charges.any { it.id in labeled } }
    }

    private fun Tx.load(ownerId: UUID): Loaded {
        val charges = query(
            """SELECT t.id, t.merchant, t.date, t.amount_cents, t.pending FROM $OVERVIEW_TRANSACTIONS t
               WHERE t.user_id = ? AND NOT t.excluded AND t.amount_cents > 0""",
            ownerId,
        ) { RecurringDetector.Charge(it.uuid("id"), it.getString("merchant"), it.date("date"), it.getLong("amount_cents"), it.getBoolean("pending")) }
        val labeled = query(
            """SELECT tl.transaction_id FROM transaction_labels tl JOIN labels l ON l.id = tl.label_id
               WHERE l.user_id = ? AND lower(l.name) = 'recurring'""",
            ownerId,
        ) { it.uuid("transaction_id") }.toSet()
        val dismissed = query("SELECT merchant_key, merchant FROM recurring_dismissals WHERE owner_id = ?", ownerId) {
            it.getString("merchant_key") to it.getString("merchant")
        }.toMap()
        return Loaded(ownerId, RecurringDetector.series(charges, recurringMarkedByHand(ownerId)), labeled, dismissed)
    }

    private fun UpcomingPlanner.Item.toDto() = UpcomingItemDto(
        id = id, merchant = merchant, status = status.wire, section = section.wire, onCard = onCard,
        cadence = cadence?.let { UpcomingPlanner.upcomingCadence(it).wire }, stepDays = stepDays,
        expectedOn = expectedOn?.toString(), earliest = earliest?.toString(), latest = latest?.toString(),
        dateKind = dateKind.wire, dropAfter = dropAfter?.toString(),
        usualCents = usualCents, amountVaries = amountVaries, minCents = minCents, maxCents = maxCents, recentCount = recentCount,
        lastChargedOn = lastChargedOn.toString(), lastCents = lastCents, lastPending = lastPending,
        source = source.wire,
    )

    companion object {
        /** How far the client's `today` may be from the server's UTC date (time zones span about ±1 day). */
        /** Charges the series sheet lists. */
        const val CHARGES = 6
        private const val SERIES = "Recurring charge"

        /** `"s_"` + the first 16 characters of base64url(sha256("<owner>:<merchant key>")). Opaque; never parsed. */
        fun seriesId(ownerId: UUID, merchantKey: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest("$ownerId:$merchantKey".toByteArray(Charsets.UTF_8))
            return "s_" + Base64.getUrlEncoder().withoutPadding().encodeToString(hash).take(16)
        }
    }
}

/**
 * Re-keys stored dismissals after [RecurringDetector.merchantKey]'s normalization changes (MERCHANT_KEY_VERSION bumped):
 * every row with an older `key_version` gets the key [key] gives its stored merchant name. When two rows collapse into
 * one, the older one is kept. Runs at startup; returns how many rows were re-keyed.
 */
internal fun Tx.rekeyRecurringDismissals(
    version: Int = RecurringDetector.MERCHANT_KEY_VERSION,
    key: (String) -> String = RecurringDetector::merchantKey,
): Int {
    data class Row(val owner: UUID, val merchant: String, val by: UUID?, val at: java.sql.Timestamp)
    val rows = query(
        "SELECT owner_id, merchant, dismissed_by, created_at FROM recurring_dismissals WHERE key_version < ? ORDER BY created_at",
        version,
    ) { Row(it.uuid("owner_id"), it.getString("merchant"), it.uuidOrNull("dismissed_by"), it.getTimestamp("created_at")) }
    if (rows.isEmpty()) return 0
    update("DELETE FROM recurring_dismissals WHERE key_version < ?", version)
    // Oldest first, and a newer row already at the key gives way: when rows collapse into one, the oldest is kept.
    rows.forEach { r ->
        update(
            """INSERT INTO recurring_dismissals (owner_id, merchant_key, merchant, key_version, dismissed_by, created_at)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT (owner_id, merchant_key) DO UPDATE SET merchant = excluded.merchant, key_version = excluded.key_version,
                   dismissed_by = excluded.dismissed_by, created_at = excluded.created_at
               WHERE recurring_dismissals.created_at > excluded.created_at""",
            r.owner, key(r.merchant), r.merchant, version, r.by, r.at,
        )
    }
    return rows.size
}

/**
 * [rekeyRecurringDismissals] for notification_muted_series (muted Upcoming reminders): the same re-keying, per person
 * and owner, so a key change never silently un-mutes a series. When two rows collapse into one, the older one is kept.
 */
internal fun Tx.rekeyMutedSeries(
    version: Int = RecurringDetector.MERCHANT_KEY_VERSION,
    key: (String) -> String = RecurringDetector::merchantKey,
): Int {
    data class Row(val person: UUID, val owner: UUID, val merchant: String, val at: java.sql.Timestamp)
    val rows = query(
        "SELECT person_id, owner_id, merchant, created_at FROM notification_muted_series WHERE key_version < ? ORDER BY created_at",
        version,
    ) { Row(it.uuid("person_id"), it.uuid("owner_id"), it.getString("merchant"), it.getTimestamp("created_at")) }
    if (rows.isEmpty()) return 0
    update("DELETE FROM notification_muted_series WHERE key_version < ?", version)
    rows.forEach { r ->
        update(
            """INSERT INTO notification_muted_series (person_id, owner_id, merchant_key, merchant, key_version, created_at)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT (person_id, owner_id, merchant_key) DO UPDATE SET merchant = excluded.merchant,
                   key_version = excluded.key_version, created_at = excluded.created_at
               WHERE notification_muted_series.created_at > excluded.created_at""",
            r.person, r.owner, key(r.merchant), r.merchant, version, r.at,
        )
    }
    return rows.size
}

/** Startup: [rekeyRecurringDismissals] and [rekeyMutedSeries] at the current [RecurringDetector.MERCHANT_KEY_VERSION]. */
fun rekeyRecurringDismissalsOnStart(tx: Tx): Int = tx.rekeyRecurringDismissals() + tx.rekeyMutedSeries()
