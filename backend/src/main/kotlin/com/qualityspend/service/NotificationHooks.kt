package com.qualityspend.service

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Where data changes hand off to the push-notification evaluator (design/push-notifications, build N1b). Every call
 * comes after the change has committed and must never throw back into it. N1a wires [None]: nothing is evaluated or
 * sent yet, but each trigger already fires from the one place that knows it happened.
 */
interface NotificationHooks {
    /** A person's first device got a push token (no device of theirs had one): the E1, E2 and E3 baselines. */
    suspend fun firstDeviceRegistered(personId: UUID) {}

    /** A Plaid item moved from connected to needs re-auth ([SyncService.markStatus]): the E2 evaluator. */
    suspend fun reauthStarted(itemId: UUID) {}

    /** A person joined a family (their notification rows were reset in the join): the E1, E3 and E4 baselines. */
    suspend fun joinedFamily(personId: UUID) {}

    /** A PATCH turned events on or the warning on / lower: that event's baseline, so the change itself sends nothing. */
    suspend fun settingsEnabled(personId: UUID, events: Set<String>) {}

    object None : NotificationHooks
}

/** The `notification_log.period` of each event, written the same way by Kotlin and by SQL (V29's backfill). */
object NotificationPeriods {
    /** E2: the episode's start, whole seconds, as `Instant.toString()` prints it ("2026-12-16T09:30:00Z"). */
    fun reauth(reauthSince: Instant): String = reauthSince.truncatedTo(ChronoUnit.SECONDS).toString()
}
