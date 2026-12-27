package com.qualityspend.service.notify

import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.instantOrNull
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.service.BudgetService
import com.qualityspend.service.ItemStatus
import com.qualityspend.service.NotificationPeriods
import com.qualityspend.service.AlertEpisode
import com.qualityspend.service.AlertMode
import com.qualityspend.service.BalanceAlertEpisodes
import com.qualityspend.service.NotificationService.Companion.EVENT_BUDGET_WARN
import com.qualityspend.service.NotificationService.Companion.EVENT_CREDIT_LIMIT
import com.qualityspend.service.NotificationService.Companion.EVENT_LOW_BALANCE
import com.qualityspend.service.NotificationService.Companion.EVENT_OVER_BUDGET
import com.qualityspend.service.NotificationService.Companion.EVENT_REAUTH
import com.qualityspend.service.NotificationService.Companion.EVENT_REVIEW_DIGEST
import com.qualityspend.service.NotificationService.Companion.EVENT_UPCOMING
import com.qualityspend.service.RecurringDetector.Cadence
import com.qualityspend.service.SpendingKey
import com.qualityspend.service.UpcomingPlanner
import com.qualityspend.service.UpcomingService
import com.qualityspend.service.VISIBLE_TRANSACTIONS
import com.qualityspend.service.ensureSettings
import com.qualityspend.service.notificationZone
import com.qualityspend.shared.model.UpcomingStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** One recipient's settings, zone and family place, as the evaluator and the tick need them (events.md §5, §3.2). */
internal data class Person(
    val id: UUID,
    /** The family's data owner (themselves when they aren't a member). */
    val ownerId: UUID,
    val zone: ZoneId,
    val overBudget: Boolean,
    val warnPercent: Int?,
    val reauth: Boolean,
    val upcoming: Boolean,
    val daysBefore: Int,
    val minCents: Long,
    val includeWeekly: Boolean,
    val upcomingTime: LocalTime,
    val digest: Boolean,
    val digestTime: LocalTime,
    val quiet: Boolean,
    val quietStart: LocalTime,
    val quietEnd: LocalTime,
    /** E5 Near credit limit. */
    val creditLimit: Boolean,
    /** E6 Low balance. */
    val lowBalance: Boolean,
    val upcomingRanOn: LocalDate?,
    val digestRanOn: LocalDate?,
    val lastDigestAt: Instant?,
) {
    val isOwner: Boolean get() = ownerId == id
    fun today(now: Instant): LocalDate = now.atZone(zone).toLocalDate()
    fun month(now: Instant): YearMonth = YearMonth.from(now.atZone(zone))

    /** When quiet hours end, if [now] is inside them (events.md §4.1: local wall-clock, a window may cross midnight). */
    fun quietUntil(now: Instant): Instant? {
        if (!quiet || quietStart == quietEnd) return null
        val local = now.atZone(zone)
        val t = local.toLocalTime()
        val inside = if (quietStart < quietEnd) t >= quietStart && t < quietEnd else t >= quietStart || t < quietEnd
        if (!inside) return null
        val endDate = if (t >= quietEnd) local.toLocalDate().plusDays(1) else local.toLocalDate()
        return ZonedDateTime.of(endDate, quietEnd, zone).toInstant()
    }

    /**
     * Today's [time] in the person's zone (events.md §3.2). A time the spring-forward gap skips is the moment the clocks
     * jump (02:30 → 03:00; Java alone would say 03:30); a fall-back time that happens twice is its first.
     */
    fun at(today: LocalDate, time: LocalTime): Instant {
        val local = today.atTime(time)
        if (zone.rules.getValidOffsets(local).isEmpty()) return zone.rules.getTransition(local).instant
        return ZonedDateTime.of(local, zone).toInstant()
    }
}

/** [personId]'s settings (created with the defaults if missing), or null when there's no such person. */
internal fun Tx.loadPerson(personId: UUID): Person? {
    if (!exists("SELECT 1 FROM users WHERE id = ?", personId)) return null
    ensureSettings(personId)
    val zone = notificationZone(personId)
    return one(
        """SELECT s.*, m.owner_id FROM notification_settings s LEFT JOIN family_members m ON m.member_id = s.person_id
           WHERE s.person_id = ?""",
        personId,
    ) {
        Person(
            id = personId,
            ownerId = it.uuidOrNull("owner_id") ?: personId,
            zone = zone,
            overBudget = it.getBoolean("over_budget_enabled"),
            warnPercent = it.longOrNull("warn_percent")?.toInt(),
            reauth = it.getBoolean("reauth_enabled"),
            upcoming = it.getBoolean("upcoming_enabled"),
            daysBefore = it.getInt("upcoming_days_before"),
            minCents = it.getLong("upcoming_min_cents"),
            includeWeekly = it.getBoolean("upcoming_include_weekly"),
            upcomingTime = it.getObject("upcoming_time", LocalTime::class.java),
            digest = it.getBoolean("review_digest_enabled"),
            digestTime = it.getObject("review_digest_time", LocalTime::class.java),
            quiet = it.getBoolean("quiet_hours_enabled"),
            quietStart = it.getObject("quiet_start", LocalTime::class.java),
            quietEnd = it.getObject("quiet_end", LocalTime::class.java),
            creditLimit = it.getBoolean("credit_limit_enabled"),
            lowBalance = it.getBoolean("low_balance_enabled"),
            upcomingRanOn = it.getObject("upcoming_ran_on", LocalDate::class.java),
            digestRanOn = it.getObject("digest_ran_on", LocalDate::class.java),
            lastDigestAt = it.instantOrNull("last_digest_at"),
        )
    }
}

/** A budgeted, unarchived category's line for one month, as Budgets shows it (BudgetService, over SPENDING_TRANSACTIONS). */
internal data class Line(
    val categoryId: UUID,
    val name: String,
    val spentCents: Long,
    /** Budget + carry-in: what the line measures against. */
    val limitCents: Long,
    val remainingCents: Long,
    val over: Boolean,
    /** Spent as a whole percent of the limit, uncapped. */
    val percent: Int,
) {
    /** The levels this line is past for a person warned at [warnPercent] (over is past the warning too). */
    fun past(warnPercent: Int?): Set<String> = buildSet {
        if (over) add(EVENT_OVER_BUDGET)
        if (warnPercent != null && (over || percent >= warnPercent)) add(EVENT_BUDGET_WARN)
    }
}

/**
 * Task 1's rules (design/push-notifications/events.md §2, §3; delivery.md §3.1): decides each key once, writing the
 * `notification_log` row (pending = claimed by this run, deferred in quiet hours, silent when it must never be sent)
 * and returns the claims to send. Budget figures come from [BudgetService] and Upcoming from [UpcomingService]'s
 * planner, so nothing here re-derives their math.
 */
class NotificationEvaluator(
    private val db: Db,
    private val clock: Clock,
    private val budgets: BudgetService,
    private val upcoming: UpcomingService,
) {
    // ---------- E1: over budget and the warning

    /**
     * The budgeted, unarchived lines of [ownerId]'s [month] in [zone], in Budgets' order. Uncategorized and lines
     * without a budget never count.
     */
    internal suspend fun lines(ownerId: UUID, month: YearMonth, zone: ZoneId): Map<UUID, Line> {
        val archived = db.tx {
            query("SELECT id FROM categories WHERE user_id = ? AND archived", ownerId) { it.uuid("id") }.toSet()
        }
        return budgets.month(ownerId, month, zone).lines.mapNotNull { l ->
            val id = UUID.fromString(l.categoryId)
            val budget = l.budgetCents ?: return@mapNotNull null
            if (l.status == "no_budget" || id in archived) return@mapNotNull null
            val limit = budget + l.carryInCents
            val remaining = l.remainingCents ?: (limit - l.spentCents)
            val over = l.status?.let { it == "over" } ?: (remaining < 0)
            Line(id, l.categoryName, l.spentCents, limit, remaining, over, l.percent ?: if (over) 100 else 0)
        }.associateBy { it.categoryId }
    }

    /** Categories [personId] doesn't want E1 for in [month]: muted for it, or on the "never alert" list. */
    internal fun Tx.silenced(personId: UUID, month: YearMonth): Set<UUID> = query(
        """SELECT category_id FROM notification_mutes WHERE person_id = ? AND month = ?
           UNION SELECT category_id FROM notification_off_categories WHERE person_id = ?""",
        personId, month.atDay(1), personId,
    ) { it.uuid("category_id") }.toSet()

    /** [ownerId] and their family's members. */
    internal fun Tx.recipients(ownerId: UUID): List<UUID> =
        listOf(ownerId) + query("SELECT member_id FROM family_members WHERE owner_id = ? ORDER BY joined_at", ownerId) { it.uuid("member_id") }

    /**
     * E1 after a spending change (events.md §2.1): for each family member, the [touched] categories of their current
     * month that are past a level now. The [actor] (null for a sync), a muted or "never" category, and back-dated
     * history ([historyReady] false) get `silent` rows; quiet hours `deferred`; everyone else `pending`.
     */
    suspend fun spending(ownerId: UUID, touched: Set<SpendingKey>, actor: UUID?, historyReady: Boolean): List<Claim> {
        if (touched.isEmpty()) return emptyList()
        val now = clock.instant()
        val people = db.tx { recipients(ownerId).mapNotNull { loadPerson(it) } }
        val cache = HashMap<Pair<YearMonth, ZoneId>, Map<UUID, Line>>()
        val plans = people.mapNotNull { p ->
            val month = p.month(now)
            val cats = touched.filter { it.month == month }.map { it.categoryId }.toSet()
            if (cats.isEmpty()) return@mapNotNull null
            Triple(p, month, cache.getOrPut(month to p.zone) { lines(ownerId, month, p.zone) }.filterKeys { it in cats }.values)
        }
        if (plans.none { it.third.isNotEmpty() }) return emptyList()
        return db.tx {
            val w = LogWriter(this, now)
            for ((p, month, lines) in plans) {
                val silenced = silenced(p.id, month)
                val quietUntil = p.quietUntil(now)
                for (line in lines) {
                    val past = line.past(p.warnPercent)
                    // Crossing both at once sends only over; the warning is written silent so it never arrives after.
                    val event = if (EVENT_OVER_BUDGET in past) EVENT_OVER_BUDGET else if (EVENT_BUDGET_WARN in past) EVENT_BUDGET_WARN else continue
                    val enabled = if (event == EVENT_OVER_BUDGET) p.overBudget else true
                    val decision = when {
                        !historyReady || actor == p.id || line.categoryId in silenced || !enabled -> Decision.Silent
                        quietUntil != null -> Decision.Deferred
                        else -> Decision.Pending
                    }
                    w.write(LogKey(p.id, event, line.categoryId.toString(), month.toString()), decision, quietUntil)
                    if (event == EVENT_OVER_BUDGET && EVENT_BUDGET_WARN in past) {
                        w.write(LogKey(p.id, EVENT_BUDGET_WARN, line.categoryId.toString(), month.toString()), Decision.Silent)
                    }
                }
            }
            w.claims
        }
    }

    // ---------- E2: a bank needs re-auth

    /**
     * E2 when [itemId] broke (events.md §2.2): its owner only, once per episode (`reauth_since`). A break within 24
     * hours of the last sent E2 for the item is `silent` (flapping).
     */
    suspend fun reauth(itemId: UUID): List<Claim> = db.tx {
        val now = clock.instant()
        data class Item(val owner: UUID, val status: ItemStatus, val since: Instant?)
        val item = one("SELECT user_id, status, reauth_since FROM plaid_items WHERE id = ?", itemId) {
            Item(it.uuid("user_id"), ItemStatus.parse(it.getString("status")), it.instantOrNull("reauth_since"))
        } ?: return@tx emptyList()
        if (item.status == ItemStatus.Connected || item.since == null) return@tx emptyList()
        val p = loadPerson(item.owner)?.takeIf { it.isOwner && it.reauth } ?: return@tx emptyList()
        val flapped = exists(
            """SELECT 1 FROM notification_log WHERE person_id = ? AND event = '$EVENT_REAUTH' AND ref_id = ?
                   AND status = '${LogStatus.SENT}' AND sent_at > ?""",
            p.id, itemId.toString(), now.minus(FLAP_WINDOW),
        )
        val quietUntil = p.quietUntil(now)
        val decision = when {
            flapped -> Decision.Silent
            quietUntil != null -> Decision.Deferred
            else -> Decision.Pending
        }
        val w = LogWriter(this, now)
        w.write(LogKey(p.id, EVENT_REAUTH, itemId.toString(), NotificationPeriods.reauth(item.since)), decision, quietUntil)
        w.claims
    }

    // ---------- E3: upcoming charges

    // ---------- E5 / E6: balance alerts (design/balance-alerts/plan.md §2.2, §2.6)

    /**
     * The episodes [BalanceAlertEpisodes] started, after their transaction committed: for the account's owner and every
     * member, one row each, by their own switch. A silent episode (a first look, an edit), a switched-off event, and
     * a new episode within 24 hours of the last sent one for the same account (flapping) are `silent`; quiet hours
     * `deferred`; everyone else `pending`. One notification per account (each its own claim).
     */
    suspend fun balanceAlerts(started: List<AlertEpisode>): List<Claim> {
        if (started.isEmpty()) return emptyList()
        val now = clock.instant()
        return db.tx {
            val people = HashMap<UUID, List<Person>>()
            started.flatMap { e ->
                val w = LogWriter(this, now)
                for (p in people.getOrPut(e.ownerId) { recipients(e.ownerId).mapNotNull { loadPerson(it) } }) {
                    val enabled = if (e.event == EVENT_CREDIT_LIMIT) p.creditLimit else p.lowBalance
                    val ref = e.accountId.toString()
                    val flapped = !e.silent && enabled && exists(
                        """SELECT 1 FROM notification_log WHERE person_id = ? AND event = ? AND ref_id = ?
                               AND status = '${LogStatus.SENT}' AND sent_at > ?""",
                        p.id, e.event, ref, now.minus(FLAP_WINDOW),
                    )
                    val quietUntil = p.quietUntil(now)
                    val decision = when {
                        e.silent || !enabled || flapped -> Decision.Silent
                        quietUntil != null -> Decision.Deferred
                        else -> Decision.Pending
                    }
                    w.write(LogKey(p.id, e.event, ref, NotificationPeriods.episode(e.since)), decision, quietUntil)
                }
                w.claims
            }
        }
    }

    /** Silent rows for [p]'s family's open balance alert episodes of [events] (a baseline: nothing old is ever sent). */
    private fun Tx.balanceBaseline(p: Person, events: Set<String>, w: LogWriter, now: Instant) {
        val ids = query("SELECT id FROM accounts WHERE user_id = ?", p.ownerId) { it.uuid("id") }
        for (e in BalanceAlertEpisodes.recompute(this, ids, AlertMode.Baseline, now)) {
            if (e.event in events) w.write(LogKey(p.id, e.event, e.accountId.toString(), NotificationPeriods.episode(e.since)), Decision.Silent)
        }
    }

    /** The person's muted series' merchant keys. */
    private fun Tx.mutedSeries(p: Person): Set<String> = query(
        "SELECT merchant_key FROM notification_muted_series WHERE person_id = ? AND owner_id = ?", p.id, p.ownerId,
    ) { it.getString("merchant_key") }.toSet()

    /**
     * The planner's series [p] wants a reminder for and that are due one as of [today] (events.md §2.3): upcoming (not
     * late or unknown), a monthly or longer cadence (weekly ones only if asked for), at least the minimum, not muted,
     * and `earliest − daysBefore ≤ today ≤ earliest`.
     */
    internal fun Tx.dueSeries(p: Person, today: LocalDate): List<Pair<String, UpcomingPlanner.Item>> {
        val muted = mutedSeries(p)
        return upcoming.planned(this, p.ownerId, today).filter { (key, item) ->
            val earliest = item.earliest
            item.status == UpcomingStatus.Upcoming &&
                item.cadence != null &&
                (p.includeWeekly || (item.cadence != Cadence.Weekly && item.cadence != Cadence.Biweekly)) &&
                item.usualCents >= p.minCents &&
                key !in muted &&
                earliest != null && !today.isBefore(earliest.minusDays(p.daysBefore.toLong())) && !today.isAfter(earliest)
        }
    }

    /** E3 for [p] on [today]: one row per `(merchant key, lastChargedOn)`, all in one batch; [baseline] writes them silent. */
    internal fun Tx.upcomingRun(p: Person, today: LocalDate, now: Instant, w: LogWriter, baseline: Boolean) {
        val quietUntil = p.quietUntil(now)
        for ((key, item) in dueSeries(p, today)) {
            val decision = when {
                baseline -> Decision.Silent
                quietUntil != null -> Decision.Deferred
                else -> Decision.Pending
            }
            w.write(LogKey(p.id, EVENT_UPCOMING, key, item.lastChargedOn.toString()), decision, quietUntil)
        }
    }

    // ---------- E4: the review digest

    /** The review badge's count: the data owner's Needs review queue on visible accounts (events.md §2.4). */
    internal fun Tx.reviewCount(ownerId: UUID): Int =
        one("SELECT count(*) FROM $VISIBLE_TRANSACTIONS t WHERE t.user_id = ? AND t.needs_review", ownerId) { it.getInt(1) } ?: 0

    /** E4 for [p] on [today]: sent only with something waiting and something new since the last digest (or its baseline). */
    internal fun Tx.digestRun(p: Person, today: LocalDate, now: Instant, w: LogWriter) {
        if (reviewCount(p.ownerId) == 0) return
        val fresh = exists(
            """SELECT 1 FROM $VISIBLE_TRANSACTIONS t WHERE t.user_id = ? AND t.needs_review
                   AND (?::timestamptz IS NULL OR t.created_at > ?::timestamptz)""",
            p.ownerId, p.lastDigestAt, p.lastDigestAt,
        )
        if (!fresh) return
        val quietUntil = p.quietUntil(now)
        w.write(LogKey(p.id, EVENT_REVIEW_DIGEST, "", today.toString()), if (quietUntil != null) Decision.Deferred else Decision.Pending, quietUntil)
    }

    // ---------- baselines

    /**
     * Writes `silent` rows for whatever is already past or due for [events] (events.md §2, §5 Rules): E1 categories
     * already past a level this month, E2 items already broken (owners), E3 series already in their window today, E5 / E6
     * episodes already open on the family's accounts; E4 moves "new since" to now. So turning something on, a first device, or joining a family never sends anything old.
     */
    suspend fun baseline(personId: UUID, events: Set<String>) {
        val now = clock.instant()
        val p = db.tx { loadPerson(personId) } ?: return
        val month = p.month(now)
        val e1 = EVENT_OVER_BUDGET in events || EVENT_BUDGET_WARN in events
        val lines = if (e1) lines(p.ownerId, month, p.zone).values else emptyList()
        db.tx {
            val w = LogWriter(this, now)
            for (line in lines) {
                for (event in line.past(p.warnPercent)) {
                    w.write(LogKey(p.id, event, line.categoryId.toString(), month.toString()), Decision.Silent)
                }
            }
            if (EVENT_REAUTH in events && p.isOwner) {
                query(
                    "SELECT id, reauth_since FROM plaid_items WHERE user_id = ? AND status <> ? AND reauth_since IS NOT NULL",
                    p.id, ItemStatus.Connected.db,
                ) { it.uuid("id") to it.instantOrNull("reauth_since")!! }.forEach { (item, since) ->
                    w.write(LogKey(p.id, EVENT_REAUTH, item.toString(), NotificationPeriods.reauth(since)), Decision.Silent)
                }
            }
            if (EVENT_CREDIT_LIMIT in events || EVENT_LOW_BALANCE in events) balanceBaseline(p, events, w, now)
            if (EVENT_UPCOMING in events) upcomingRun(p, p.today(now), now, w, baseline = true)
            if (EVENT_REVIEW_DIGEST in events) {
                update("UPDATE notification_settings SET last_digest_at = now() WHERE person_id = ?", p.id)
            }
        }
    }

    companion object {
        /** A re-auth alert within this long of the item's last sent one is silent (events.md §2.2). */
        val FLAP_WINDOW: Duration = Duration.ofHours(24)
    }
}
