package com.qualityspend.shared.model

import com.qualityspend.shared.api.NotificationSettingsUpdate

/**
 * Notification settings' defaults and allowed values (design/push-notifications/events.md §5), shared by the server
 * (which validates with [check]) and the apps' pickers.
 */
object NotificationSettingsRules {
    const val OVER_BUDGET_DEFAULT = true
    /** The warning is off (null) by default; switching it on preselects [WARN_PRESELECTED]. */
    const val WARN_PRESELECTED = 80
    val warnRange: IntProgression = 50..95 step 5
    const val REAUTH_DEFAULT = true
    const val UPCOMING_DEFAULT = true
    const val UPCOMING_DAYS_BEFORE_DEFAULT = 2
    /** 0 = on the day. */
    val daysBeforeRange: IntRange = 0..7
    const val UPCOMING_MIN_CENTS_DEFAULT = 2500L
    /** "Any amount", "$10 or more", "$25 or more", … */
    val upcomingMinChoices: List<Long> = listOf(0L, 1000L, 2500L, 5000L, 10000L, 25000L)
    const val UPCOMING_INCLUDE_WEEKLY_DEFAULT = false
    const val UPCOMING_TIME_DEFAULT = "09:00"
    const val REVIEW_DIGEST_DEFAULT = false
    const val REVIEW_DIGEST_TIME_DEFAULT = "19:00"
    const val QUIET_HOURS_DEFAULT = true
    const val QUIET_START_DEFAULT = "22:00"
    const val QUIET_END_DEFAULT = "07:00"
    const val PUSH_TOKEN_MAX_LENGTH = 4096

    /** Every pickable time: "00:00", "00:30", … "23:30". */
    val halfHourTimes: List<String> = (0 until 48).map { i -> "${pad(i / 2)}:${if (i % 2 == 0) "00" else "30"}" }

    fun isHalfHour(time: String): Boolean = time in halfHourTimes

    /**
     * The first problem with [update] as a (field, message) pair, or null when every value it sets is allowed.
     * Quiet hours' start ≠ end needs the merged values: see [quietHoursProblem].
     */
    fun check(update: NotificationSettingsUpdate): Pair<String, String>? = with(update) {
        when {
            warnPercent != null && warnPercent !in warnRange -> "warnPercent" to "warnPercent must be 50 to 95, in steps of 5"
            upcomingDaysBefore != null && upcomingDaysBefore !in daysBeforeRange -> "upcomingDaysBefore" to "upcomingDaysBefore must be 0 to 7"
            upcomingMinCents != null && upcomingMinCents !in upcomingMinChoices ->
                "upcomingMinCents" to "upcomingMinCents must be one of ${upcomingMinChoices.joinToString()}"
            upcomingTime != null && !isHalfHour(upcomingTime) -> "upcomingTime" to TIME_MESSAGE
            reviewDigestTime != null && !isHalfHour(reviewDigestTime) -> "reviewDigestTime" to TIME_MESSAGE
            quietStart != null && !isHalfHour(quietStart) -> "quietStart" to TIME_MESSAGE
            quietEnd != null && !isHalfHour(quietEnd) -> "quietEnd" to TIME_MESSAGE
            else -> null
        }
    }

    /** Quiet hours must not start and end at the same time. */
    fun quietHoursProblem(start: String, end: String): String? = if (start == end) "Quiet hours can't start and end at the same time" else null

    private const val TIME_MESSAGE = "Times must look like 07:30, on the hour or half hour"
    private fun pad(n: Int) = if (n < 10) "0$n" else "$n"
}
