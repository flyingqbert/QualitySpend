package com.qualityspend.service.notify

import com.qualityspend.db.Tx
import com.qualityspend.service.NotificationService
import java.time.Instant
import java.util.UUID

/**
 * Which rows go out together (delivery.md §3.3): every E1 row of a person in one run is one notification (combined if
 * 2+), every E3 row one; E2, E4, E5 and E6 are one row each ([perRow]: one notification per bank or account).
 */
enum class EventFamily(val events: List<String>, val perRow: Boolean = false) {
    Budget(listOf(NotificationService.EVENT_OVER_BUDGET, NotificationService.EVENT_BUDGET_WARN)),
    Reauth(listOf(NotificationService.EVENT_REAUTH), perRow = true),
    Upcoming(listOf(NotificationService.EVENT_UPCOMING)),
    Digest(listOf(NotificationService.EVENT_REVIEW_DIGEST), perRow = true),
    CreditLimit(listOf(NotificationService.EVENT_CREDIT_LIMIT), perRow = true),
    LowBalance(listOf(NotificationService.EVENT_LOW_BALANCE), perRow = true);

    companion object {
        fun of(event: String): EventFamily = entries.first { event in it.events }
    }
}

/** A `notification_log` key (events.md §3.1). */
data class LogKey(val personId: UUID, val event: String, val refId: String, val period: String)

/** What an evaluation decided for one key. */
enum class Decision { Pending, Deferred, Silent }

/** Rows this instance owns, to send as one notification: the batch and the fence token its finishing writes need. */
data class Claim(val personId: UUID, val family: EventFamily, val batchId: UUID, val token: UUID)

/** The row statuses (the V28 CHECK). */
internal object LogStatus {
    const val PENDING = "pending"
    const val DEFERRED = "deferred"
    const val SENT = "sent"
    const val SILENT = "silent"
    const val DROPPED = "dropped"
    const val FAILED = "failed"
}

/**
 * Writes one evaluation run's decisions in [tx] (events.md §3.1, delivery.md §3.3). Every pending row of one person and
 * family shares one [Claim]: inserted with `attempts = 1` and the claim token, or revived from `dropped`. A key that
 * already has a row keeps it (`sent` and `silent` are never revived), so two evaluations of one crossing write once.
 */
internal class LogWriter(private val tx: Tx, private val now: Instant) {
    private val batches = LinkedHashMap<Pair<UUID, EventFamily>, Claim>()
    private val used = HashSet<UUID>()

    /** The batches that got at least one row. */
    val claims: List<Claim> get() = batches.values.filter { it.batchId in used }

    /** Writes [key] as [decision] ([sendAfter] for deferred). True when this run owns a pending or deferred row for it. */
    fun write(key: LogKey, decision: Decision, sendAfter: Instant? = null): Boolean {
        val claim = if (decision == Decision.Pending) {
            batches.getOrPut(key.personId to EventFamily.of(key.event)) {
                Claim(key.personId, EventFamily.of(key.event), UUID.randomUUID(), UUID.randomUUID())
            }
        } else {
            null
        }
        val status = when (decision) {
            Decision.Pending -> LogStatus.PENDING
            Decision.Deferred -> LogStatus.DEFERRED
            Decision.Silent -> LogStatus.SILENT
        }
        val attempts = if (decision == Decision.Pending) 1 else 0
        val claimedAt = if (decision == Decision.Pending) now else null
        val inserted = tx.one(
            """INSERT INTO notification_log (person_id, event, ref_id, period, status, send_after, claimed_at, attempts, batch_id,
                   claim_token, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (person_id, event, ref_id, period) DO NOTHING RETURNING 1""",
            key.personId, key.event, key.refId, key.period, status, sendAfter, claimedAt, attempts, claim?.batchId, claim?.token, now,
        ) { true } ?: false
        // A real crossing of a key whose earlier alert was dropped unseen (§3.1): revive it, atomically, once.
        val owned = inserted || (decision != Decision.Silent && tx.one(
            """UPDATE notification_log SET status = ?, send_after = ?, claimed_at = ?, attempts = ?, batch_id = ?, claim_token = ?,
                   last_error = NULL, sent_at = NULL, delivered_to = NULL
               WHERE person_id = ? AND event = ? AND ref_id = ? AND period = ? AND status = '${LogStatus.DROPPED}' RETURNING 1""",
            status, sendAfter, claimedAt, attempts, claim?.batchId, claim?.token, key.personId, key.event, key.refId, key.period,
        ) { true } == true)
        // A silent write (a baseline, the actor's own change, a muted or switched-off alert) settles a key whose earlier
        // alert was dropped unseen, so a later change can't revive that old alert.
        if (!inserted && decision == Decision.Silent) {
            tx.update(
                """UPDATE notification_log SET status = '${LogStatus.SILENT}', send_after = NULL, claimed_at = NULL, batch_id = NULL,
                       claim_token = NULL, last_error = NULL
                   WHERE person_id = ? AND event = ? AND ref_id = ? AND period = ? AND status = '${LogStatus.DROPPED}'""",
                key.personId, key.event, key.refId, key.period,
            )
        }
        if (owned && claim != null) used += claim.batchId
        return owned && decision != Decision.Silent
    }
}
