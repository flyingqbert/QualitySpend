package com.qualityspend.service.notify

import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

/**
 * One pass of the notification job (delivery.md §3.4), every 5 minutes in Google Cloud: Cloud Scheduler's `POST /internal/notifications/tick`
 * in Google Cloud, [NotificationTicker] locally. In order: release deferred rows, retry and reclaim, the daily E3 and
 * E4 runs by each person's local time, housekeeping. No new claim starts after [PushTimings.claimWindow]. Every claim
 * is its own short conditional `UPDATE … RETURNING`, so overlapping passes and instances never handle a row twice.
 */
class NotificationTick(
    private val db: Db,
    private val clock: Clock,
    private val evaluator: NotificationEvaluator,
    private val dispatcher: NotificationDispatcher,
    private val timings: PushTimings = PushTimings(),
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val log = LoggerFactory.getLogger(NotificationTick::class.java)

    data class Result(val released: Int, val retried: Int, val ran: Int)

    suspend fun run(): Result {
        val start = time.markNow()
        val open = { start.elapsedNow() < timings.claimWindow }
        val released = release(open)
        val retried = retry(open)
        val ran = daily(open)
        housekeeping()
        log.info("Notification tick: released {}, retried {}, ran {}", released, retried, ran)
        return Result(released, retried, ran)
    }

    private suspend fun send(claim: Claim) {
        if (withTimeoutOrNull(timings.batchBudget) { dispatcher.dispatch(claim); true } == null) {
            log.warn("Notification batch {} ran past its send budget; it stays claimed", claim.batchId)
        }
    }

    /** 1. Deferred rows due now, one batch per person and family (E2 and E4: per row). */
    private suspend fun release(open: () -> Boolean): Int {
        val now = clock.instant()
        val due = db.tx {
            query(
                "SELECT person_id, event, ref_id, period FROM notification_log WHERE status = ? AND send_after <= ? ORDER BY created_at",
                LogStatus.DEFERRED, now,
            ) { LogKey(it.uuid("person_id"), it.getString("event"), it.getString("ref_id"), it.getString("period")) }
        }
        val groups = due.groupBy { k ->
            val family = EventFamily.of(k.event)
            Triple(k.personId, family, if (family == EventFamily.Reauth || family == EventFamily.Digest) k else null)
        }
        var n = 0
        for ((group, keys) in groups) {
            if (!open()) break
            val claim = Claim(group.first, group.second, UUID.randomUUID(), UUID.randomUUID())
            val claimed = db.tx {
                keys.count { k ->
                    update(
                        """UPDATE notification_log SET status = ?, claim_token = ?, claimed_at = ?, attempts = attempts + 1,
                               batch_id = ?
                           WHERE person_id = ? AND event = ? AND ref_id = ? AND period = ? AND status = ? AND send_after <= ?""",
                        LogStatus.PENDING, claim.token, now, claim.batchId, k.personId, k.event, k.refId, k.period, LogStatus.DEFERRED, now,
                    ) > 0
                }
            }
            if (claimed > 0) {
                n++
                send(claim)
            }
        }
        return n
    }

    /** 2. Backoff due, or a crashed sender's stale claim (attempts < 3); a stale claim already at 3 is abandoned. */
    private suspend fun retry(open: () -> Boolean): Int {
        val now = clock.instant()
        val stale = now.minus(timings.staleClaim.toJavaDuration())
        val max = PushTimings.MAX_ATTEMPTS
        val abandoned = db.tx {
            query(
                """UPDATE notification_log SET status = ?, last_error = 'abandoned', claim_token = NULL
                   WHERE status = ? AND attempts >= ? AND claim_token IS NOT NULL AND claimed_at < ? RETURNING batch_id""",
                LogStatus.FAILED, LogStatus.PENDING, max, stale,
            ) { it.getObject("batch_id", UUID::class.java) }.distinct()
        }
        abandoned.forEach { log.error("Notification batch {} abandoned at attempt {}", it, max) }

        val condition = "((claim_token IS NULL AND send_after <= ?) OR (claim_token IS NOT NULL AND claimed_at < ?))"
        val batches = db.tx {
            query(
                """SELECT DISTINCT batch_id, person_id, event FROM notification_log
                   WHERE status = ? AND attempts < ? AND batch_id IS NOT NULL AND $condition""",
                LogStatus.PENDING, max, now, stale,
            ) { Triple(it.uuid("batch_id"), it.uuid("person_id"), EventFamily.of(it.getString("event"))) }.distinctBy { it.first }
        }
        var n = 0
        for ((batch, person, family) in batches) {
            if (!open()) break
            val claim = Claim(person, family, batch, UUID.randomUUID())
            val claimed = db.tx {
                update(
                    """UPDATE notification_log SET claim_token = ?, claimed_at = ?, attempts = attempts + 1
                       WHERE batch_id = ? AND status = ? AND attempts < ? AND $condition""",
                    claim.token, now, batch, LogStatus.PENDING, max, now, stale,
                )
            }
            if (claimed > 0) {
                n++
                send(claim)
            }
        }
        return n
    }

    /** 3. E3 and E4 for each person whose time has come today, claimed per person-day with the rows in one transaction. */
    private suspend fun daily(open: () -> Boolean): Int {
        val people = db.tx {
            query(
                "SELECT person_id FROM notification_settings WHERE upcoming_enabled OR review_digest_enabled ORDER BY person_id",
            ) { it.uuid("person_id") }
        }
        var n = 0
        for (id in people) {
            if (!open()) break
            val now = clock.instant()
            val p = db.tx { loadPerson(id) } ?: continue
            val today = p.today(now)
            if (p.upcoming && p.upcomingRanOn.before(today) && !now.isBefore(p.at(today, p.upcomingTime))) {
                // Any time later that day is fine: E3's window already catches up across days.
                runDay(p, today, now, "upcoming_ran_on", run = true)?.let { claims -> n++; claims.forEach { send(it) } }
            }
            if (p.digest && p.digestRanOn.before(today) && !now.isBefore(p.at(today, p.digestTime))) {
                val late = now.isAfter(p.at(today, p.digestTime).plus(DIGEST_LATENESS.toJavaDuration()))
                runDay(p, today, now, "digest_ran_on", run = !late)?.let { claims -> n++; claims.forEach { send(it) } }
            }
        }
        return n
    }

    /** Claims [column] for [today] and, when [run], evaluates in the same transaction. Null when another pass had it. */
    private suspend fun runDay(p: Person, today: LocalDate, now: Instant, column: String, run: Boolean): List<Claim>? = db.tx {
        val claimed = update(
            "UPDATE notification_settings SET $column = ? WHERE person_id = ? AND ($column IS NULL OR $column < ?)",
            today, p.id, today,
        ) > 0
        if (!claimed) return@tx null
        val w = LogWriter(this, now)
        if (run) {
            with(evaluator) {
                if (column == "upcoming_ran_on") upcomingRun(p, today, now, w, baseline = false) else digestRun(p, today, now, w)
            }
        }
        w.claims
    }

    /** 4. Rows and mutes older than 13 months. */
    private suspend fun housekeeping() {
        val now = clock.instant()
        db.tx {
            update("DELETE FROM notification_log WHERE created_at < ?", now.atZone(java.time.ZoneOffset.UTC).minusMonths(KEEP_MONTHS).toInstant())
            update("DELETE FROM notification_mutes WHERE month < ?", YearMonth.from(now.atZone(java.time.ZoneOffset.UTC)).minusMonths(KEEP_MONTHS).atDay(1))
        }
    }

    private fun LocalDate?.before(today: LocalDate) = this == null || this.isBefore(today)

    companion object {
        /** A digest more than this late is skipped for the day (its purchases count next time). */
        val DIGEST_LATENESS: Duration = 2.hours
        const val KEEP_MONTHS = 13L
    }
}

/** Locally: the tick every minute in-process (first after 30 s). Off in tests and in Google Cloud (Cloud Scheduler). */
class NotificationTicker(private val tick: NotificationTick, private val every: Duration = 60.seconds, private val first: Duration = 30.seconds) {
    private val log = LoggerFactory.getLogger(NotificationTicker::class.java)

    fun start(scope: CoroutineScope) = scope.launch {
        delay(first)
        while (isActive) {
            runCatching { tick.run() }.onFailure {
                if (it is CancellationException) throw it
                log.warn("Notification tick failed: {}", it.message)
            }
            delay(every)
        }
    }
}
