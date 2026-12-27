package com.qualityspend.service

import com.qualityspend.auth.FamilyRole
import com.qualityspend.auth.UserContext
import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.notFound
import com.qualityspend.shared.api.MutedSeriesDto
import com.qualityspend.shared.api.NotificationSettingsDto
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.model.NotificationSettingsRules
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/**
 * Notification settings (design/push-notifications/events.md §5): per person ([UserContext.personId]), never the
 * family's. Every category and series id is checked against the caller's data owner ([UserContext.userId]): another
 * family's ids are 404s. Lists are only ever written one item at a time.
 */
class NotificationService(
    private val db: Db,
    private val clock: Clock,
    private val upcoming: UpcomingService,
    private val hooks: NotificationHooks = NotificationHooks.None,
) {
    private val log = LoggerFactory.getLogger(NotificationService::class.java)

    /** The caller's settings, creating the row with defaults the first time. */
    suspend fun get(ctx: UserContext): NotificationSettingsDto = db.tx {
        ensureSettings(ctx.personId)
        read(ctx)
    }

    /**
     * Partial update of the scalar fields. A member sending `reauthEnabled` gets 403 `owner_only`. Turning an event on
     * (or the warning on or lower) tells [hooks] after commit, so N1b can baseline it.
     */
    suspend fun update(ctx: UserContext, req: NotificationSettingsUpdate): NotificationSettingsDto {
        if (req.reauthEnabled != null) ctx.requireOwner()
        if (req.warnPercent != null && req.clearWarnPercent) {
            throw badRequest("Send warnPercent or clearWarnPercent, not both", field = "warnPercent")
        }
        NotificationSettingsRules.check(req)?.let { (field, message) -> throw badRequest(message, field = field) }
        val (dto, enabled) = db.tx {
            ensureSettings(ctx.personId)
            val before = scalars(ctx.personId)
            val after = before.merge(req)
            NotificationSettingsRules.quietHoursProblem(after.quietStart, after.quietEnd)?.let {
                throw badRequest(it, field = if (req.quietEnd != null) "quietEnd" else "quietStart")
            }
            update(
                """UPDATE notification_settings SET over_budget_enabled = ?, warn_percent = ?, reauth_enabled = ?,
                       upcoming_enabled = ?, upcoming_days_before = ?, upcoming_min_cents = ?, upcoming_include_weekly = ?,
                       upcoming_time = ?::time, review_digest_enabled = ?, review_digest_time = ?::time,
                       quiet_hours_enabled = ?, quiet_start = ?::time, quiet_end = ?::time, credit_limit_enabled = ?,
                       low_balance_enabled = ?, updated_at = now()
                   WHERE person_id = ?""",
                after.overBudget, after.warnPercent, after.reauth, after.upcoming, after.upcomingDaysBefore,
                after.upcomingMinCents, after.upcomingIncludeWeekly, after.upcomingTime, after.reviewDigest,
                after.reviewDigestTime, after.quietHours, after.quietStart, after.quietEnd, after.creditLimit,
                after.lowBalance, ctx.personId,
            )
            read(ctx) to enabledEvents(before, after, ctx.role)
        }
        if (enabled.isNotEmpty()) {
            runCatching { hooks.settingsEnabled(ctx.personId, enabled) }
                .onFailure { log.error("Notification settings hook failed", it) }
        }
        return dto
    }

    /** Adds ([off]) or removes one of the data owner's categories from "never alert". Idempotent; archived is fine. */
    suspend fun setCategoryOff(ctx: UserContext, categoryId: UUID, off: Boolean) = db.tx {
        requireOwned(Owned.CATEGORY, categoryId, ctx.userId)
        if (off) {
            update(
                "INSERT INTO notification_off_categories (person_id, category_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                ctx.personId, categoryId,
            )
        } else {
            update("DELETE FROM notification_off_categories WHERE person_id = ? AND category_id = ?", ctx.personId, categoryId)
        }
    }

    /**
     * Mutes ([muted]) or unmutes a category's budget alerts for [month] (events.md §2.1). The person's current month
     * changes the mute; the previous month is accepted and changes nothing (that mute has ended on its own; a retry
     * after midnight); an older month is 400 `month_closed`, a later one 400 `bad_request`.
     */
    suspend fun setCategoryMuted(ctx: UserContext, categoryId: UUID, month: YearMonth, muted: Boolean) = db.tx {
        requireOwned(Owned.CATEGORY, categoryId, ctx.userId)
        val current = currentMonth(ctx.personId)
        when {
            month == current -> if (muted) {
                update(
                    "INSERT INTO notification_mutes (person_id, category_id, month) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                    ctx.personId, categoryId, month.atDay(1),
                )
            } else {
                update(
                    "DELETE FROM notification_mutes WHERE person_id = ? AND category_id = ? AND month = ?",
                    ctx.personId, categoryId, month.atDay(1),
                )
            }
            month == current.minusMonths(1) -> Unit
            month < current -> throw badRequest("That month is over, so its mute has already ended", code = "month_closed", field = "month")
            else -> throw badRequest("month must be this month or last month", field = "month")
        }
    }

    /**
     * Mutes ([muted]) or unmutes one Upcoming series' reminders. Stored by merchant key: PUT 404s unless [seriesId]
     * is one of the data owner's series (detected, hidden, or already muted); DELETE of an unmuted id is a no-op.
     */
    suspend fun setSeriesMuted(ctx: UserContext, seriesId: String, muted: Boolean) = db.tx {
        val mutedKey = query(
            "SELECT merchant_key FROM notification_muted_series WHERE person_id = ? AND owner_id = ?",
            ctx.personId, ctx.userId,
        ) { it.getString("merchant_key") }.firstOrNull { UpcomingService.seriesId(ctx.userId, it) == seriesId }
        if (muted) {
            if (mutedKey != null) return@tx
            val (key, merchant) = upcoming.findSeries(this, ctx.userId, seriesId) ?: throw notFound("Recurring charge")
            update(
                """INSERT INTO notification_muted_series (person_id, owner_id, merchant_key, merchant, key_version)
                   VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""",
                ctx.personId, ctx.userId, key, merchant, RecurringDetector.MERCHANT_KEY_VERSION,
            )
        } else if (mutedKey != null) {
            update(
                "DELETE FROM notification_muted_series WHERE person_id = ? AND owner_id = ? AND merchant_key = ?",
                ctx.personId, ctx.userId, mutedKey,
            )
        }
    }

    private data class Scalars(
        val overBudget: Boolean,
        val warnPercent: Int?,
        val reauth: Boolean,
        val upcoming: Boolean,
        val upcomingDaysBefore: Int,
        val upcomingMinCents: Long,
        val upcomingIncludeWeekly: Boolean,
        val upcomingTime: String,
        val reviewDigest: Boolean,
        val reviewDigestTime: String,
        val quietHours: Boolean,
        val quietStart: String,
        val quietEnd: String,
        val creditLimit: Boolean,
        val lowBalance: Boolean,
    ) {
        fun merge(u: NotificationSettingsUpdate) = Scalars(
            overBudget = u.overBudgetEnabled ?: overBudget,
            warnPercent = if (u.clearWarnPercent) null else u.warnPercent ?: warnPercent,
            reauth = u.reauthEnabled ?: reauth,
            upcoming = u.upcomingEnabled ?: upcoming,
            upcomingDaysBefore = u.upcomingDaysBefore ?: upcomingDaysBefore,
            upcomingMinCents = u.upcomingMinCents ?: upcomingMinCents,
            upcomingIncludeWeekly = u.upcomingIncludeWeekly ?: upcomingIncludeWeekly,
            upcomingTime = u.upcomingTime ?: upcomingTime,
            reviewDigest = u.reviewDigestEnabled ?: reviewDigest,
            reviewDigestTime = u.reviewDigestTime ?: reviewDigestTime,
            quietHours = u.quietHoursEnabled ?: quietHours,
            quietStart = u.quietStart ?: quietStart,
            quietEnd = u.quietEnd ?: quietEnd,
            creditLimit = u.creditLimitEnabled ?: creditLimit,
            lowBalance = u.lowBalanceEnabled ?: lowBalance,
        )
    }

    /** The events whose baseline a change from [b] to [a] needs (events.md §5 Rules). */
    private fun enabledEvents(b: Scalars, a: Scalars, role: FamilyRole): Set<String> = buildSet {
        if (a.overBudget && !b.overBudget) add(EVENT_OVER_BUDGET)
        if (a.warnPercent != null && (b.warnPercent == null || a.warnPercent < b.warnPercent)) add(EVENT_BUDGET_WARN)
        if (role == FamilyRole.Owner && a.reauth && !b.reauth) add(EVENT_REAUTH)
        if (a.upcoming && !b.upcoming) add(EVENT_UPCOMING)
        if (a.reviewDigest && !b.reviewDigest) add(EVENT_REVIEW_DIGEST)
        if (a.creditLimit && !b.creditLimit) add(EVENT_CREDIT_LIMIT)
        if (a.lowBalance && !b.lowBalance) add(EVENT_LOW_BALANCE)
    }

    /** Locks the row (concurrent PATCHes of different fields both land). */
    private fun Tx.scalars(personId: UUID): Scalars = one(
        """SELECT over_budget_enabled, warn_percent, reauth_enabled, upcoming_enabled, upcoming_days_before,
                  upcoming_min_cents, upcoming_include_weekly, to_char(upcoming_time, 'HH24:MI') AS upcoming_time,
                  review_digest_enabled, to_char(review_digest_time, 'HH24:MI') AS review_digest_time, quiet_hours_enabled,
                  to_char(quiet_start, 'HH24:MI') AS quiet_start, to_char(quiet_end, 'HH24:MI') AS quiet_end,
                  credit_limit_enabled, low_balance_enabled
           FROM notification_settings WHERE person_id = ? FOR UPDATE""",
        personId,
    ) {
        Scalars(
            overBudget = it.getBoolean("over_budget_enabled"),
            warnPercent = it.longOrNull("warn_percent")?.toInt(),
            reauth = it.getBoolean("reauth_enabled"),
            upcoming = it.getBoolean("upcoming_enabled"),
            upcomingDaysBefore = it.getInt("upcoming_days_before"),
            upcomingMinCents = it.getLong("upcoming_min_cents"),
            upcomingIncludeWeekly = it.getBoolean("upcoming_include_weekly"),
            upcomingTime = it.getString("upcoming_time"),
            reviewDigest = it.getBoolean("review_digest_enabled"),
            reviewDigestTime = it.getString("review_digest_time"),
            quietHours = it.getBoolean("quiet_hours_enabled"),
            quietStart = it.getString("quiet_start"),
            quietEnd = it.getString("quiet_end"),
            creditLimit = it.getBoolean("credit_limit_enabled"),
            lowBalance = it.getBoolean("low_balance_enabled"),
        )
    }!!

    private fun Tx.read(ctx: UserContext): NotificationSettingsDto {
        val s = scalars(ctx.personId)
        val month = currentMonth(ctx.personId)
        val off = query(
            """SELECT o.category_id FROM notification_off_categories o JOIN categories c ON c.id = o.category_id
               WHERE o.person_id = ? AND c.user_id = ? ORDER BY c.position, c.id""",
            ctx.personId, ctx.userId,
        ) { it.uuid("category_id").toString() }
        val mutedCategories = query(
            """SELECT m.category_id FROM notification_mutes m JOIN categories c ON c.id = m.category_id
               WHERE m.person_id = ? AND c.user_id = ? AND m.month = ? ORDER BY c.position, c.id""",
            ctx.personId, ctx.userId, month.atDay(1),
        ) { it.uuid("category_id").toString() }
        val mutedSeries = query(
            "SELECT merchant_key, merchant FROM notification_muted_series WHERE person_id = ? AND owner_id = ?",
            ctx.personId, ctx.userId,
        ) { MutedSeriesDto(UpcomingService.seriesId(ctx.userId, it.getString("merchant_key")), it.getString("merchant")) }
            .sortedWith(compareBy({ it.merchant.lowercase() }, { it.id }))
        return NotificationSettingsDto(
            overBudgetEnabled = s.overBudget,
            warnPercent = s.warnPercent,
            reauthEnabled = s.reauth.takeIf { ctx.role == FamilyRole.Owner },
            upcomingEnabled = s.upcoming,
            upcomingDaysBefore = s.upcomingDaysBefore,
            upcomingMinCents = s.upcomingMinCents,
            upcomingIncludeWeekly = s.upcomingIncludeWeekly,
            upcomingTime = s.upcomingTime,
            reviewDigestEnabled = s.reviewDigest,
            reviewDigestTime = s.reviewDigestTime,
            quietHoursEnabled = s.quietHours,
            quietStart = s.quietStart,
            quietEnd = s.quietEnd,
            creditLimitEnabled = s.creditLimit,
            lowBalanceEnabled = s.lowBalance,
            offCategoryIds = off,
            mutesMonth = month.toString(),
            mutedCategoryIds = mutedCategories,
            mutedSeries = mutedSeries,
        )
    }

    private fun Tx.currentMonth(personId: UUID): YearMonth = YearMonth.from(clock.instant().atZone(notificationZone(personId)))

    companion object {
        const val EVENT_OVER_BUDGET = "over_budget"
        const val EVENT_BUDGET_WARN = "budget_warn"
        const val EVENT_REAUTH = "reauth"
        const val EVENT_UPCOMING = "upcoming"
        const val EVENT_REVIEW_DIGEST = "review_digest"
        /** E5 Near credit limit (design/balance-alerts/plan.md). */
        const val EVENT_CREDIT_LIMIT = "credit_limit"
        /** E6 Low balance. */
        const val EVENT_LOW_BALANCE = "low_balance"

        /** A person with no zone yet, whose family owner has none either (events.md §3.2). */
        val FALLBACK_ZONE: ZoneId = ZoneId.of("America/Chicago")
    }
}

/** Creates [personId]'s settings row with the defaults, if it isn't there yet. */
internal fun Tx.ensureSettings(personId: UUID) {
    update("INSERT INTO notification_settings (person_id) VALUES (?) ON CONFLICT (person_id) DO NOTHING", personId)
}

/**
 * The zone that decides a person's month, times, quiet hours and when a mute ends (events.md §3.2): their own
 * `time_zone`, else their family owner's, else [NotificationService.FALLBACK_ZONE].
 */
internal fun Tx.notificationZone(personId: UUID): ZoneId {
    val zones = one(
        """SELECT u.time_zone, o.time_zone AS owner_zone FROM users u
           LEFT JOIN family_members m ON m.member_id = u.id LEFT JOIN users o ON o.id = m.owner_id
           WHERE u.id = ?""",
        personId,
    ) { listOfNotNull(it.getString("time_zone"), it.getString("owner_zone")) }.orEmpty()
    return zones.firstNotNullOfOrNull { runCatching { ZoneId.of(it) }.getOrNull() } ?: NotificationService.FALLBACK_ZONE
}

/**
 * Family join, leave and removal (events.md §3.4), in the caller's transaction: deletes [personId]'s notification
 * child rows and log and puts their settings back to the defaults (E2 on: as a joiner it's simply never sent; after
 * leaving they own an empty account). Their devices and push tokens are theirs and stay.
 */
internal fun Tx.resetNotifications(personId: UUID) {
    for (table in NOTIFICATION_PERSON_TABLES) update("DELETE FROM $table WHERE person_id = ?", personId)
    ensureSettings(personId)
}

/** Every table keyed by `person_id`; [resetNotifications] clears them all. */
internal val NOTIFICATION_PERSON_TABLES = listOf(
    "notification_off_categories", "notification_mutes", "notification_muted_series", "notification_log", "notification_settings",
)
