package com.qualityspend.shared.core

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Signed-in device rules shared by the server and every client (the backend depends on `:shared`).
 *
 * - [IDLE_DAYS]: a device unused this long is signed out. Boundary: idle ⇔ `now - lastActiveAt >= IDLE_DAYS`
 *   (SQL: `last_active_at <= now() - IDLE_DAYS`), so exactly 60 days idle is expired on both sides.
 * - [ACTIVE_NOW]: the server writes `last_active_at` at most this often, so a device seen within it reads "active now".
 */
object DevicePolicy {
    const val IDLE_DAYS: Int = 60
    val ACTIVE_NOW: Duration = 5.minutes

    fun isIdle(lastActiveAt: Instant, now: Instant): Boolean = now - lastActiveAt >= IDLE_DAYS.days
}
