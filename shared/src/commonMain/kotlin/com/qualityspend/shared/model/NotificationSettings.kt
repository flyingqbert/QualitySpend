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
    /** E5 Near credit limit and E6 Low balance: on for everyone (owner and members); the levels are per account. */
    const val CREDIT_LIMIT_DEFAULT = true
    const val LOW_BALANCE_DEFAULT = true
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

    /** A person's settings before they change anything (a member has no re-auth setting). */
    fun defaults(isOwner: Boolean, mutesMonth: String): NotificationSettings = NotificationSettings(
        overBudgetEnabled = OVER_BUDGET_DEFAULT, warnPercent = null, reauthEnabled = if (isOwner) REAUTH_DEFAULT else null,
        upcomingEnabled = UPCOMING_DEFAULT, upcomingDaysBefore = UPCOMING_DAYS_BEFORE_DEFAULT, upcomingMinCents = UPCOMING_MIN_CENTS_DEFAULT,
        upcomingIncludeWeekly = UPCOMING_INCLUDE_WEEKLY_DEFAULT, upcomingTime = UPCOMING_TIME_DEFAULT,
        reviewDigestEnabled = REVIEW_DIGEST_DEFAULT, reviewDigestTime = REVIEW_DIGEST_TIME_DEFAULT,
        quietHoursEnabled = QUIET_HOURS_DEFAULT, quietStart = QUIET_START_DEFAULT, quietEnd = QUIET_END_DEFAULT,
        creditLimitEnabled = CREDIT_LIMIT_DEFAULT, lowBalanceEnabled = LOW_BALANCE_DEFAULT,
        offCategoryIds = emptyList(), mutesMonth = mutesMonth, mutedCategoryIds = emptyList(), mutedSeries = emptyList(),
    )

    private const val TIME_MESSAGE = "Times must look like 07:30, on the hour or half hour"
    private fun pad(n: Int) = if (n < 10) "0$n" else "$n"
}

/** The notification settings as the apps hold them: the server's GET / PATCH body (events.md §5). */
typealias NotificationSettings = com.qualityspend.shared.api.NotificationSettingsDto

/** One on/off setting the Accounts sheet shows (design/push-notifications/settings-sheet.md), with its field. */
enum class NotificationSwitch {
    OverBudget, Reauth, CreditLimit, LowBalance, Upcoming, ReviewDigest, QuietHours;

    /** Null: not this person's setting (a family member's [Reauth]). */
    fun read(s: NotificationSettings): Boolean? = when (this) {
        OverBudget -> s.overBudgetEnabled
        Reauth -> s.reauthEnabled
        CreditLimit -> s.creditLimitEnabled
        LowBalance -> s.lowBalanceEnabled
        Upcoming -> s.upcomingEnabled
        ReviewDigest -> s.reviewDigestEnabled
        QuietHours -> s.quietHoursEnabled
    }

    fun write(s: NotificationSettings, on: Boolean): NotificationSettings = when (this) {
        OverBudget -> s.copy(overBudgetEnabled = on)
        Reauth -> s.copy(reauthEnabled = on)
        CreditLimit -> s.copy(creditLimitEnabled = on)
        LowBalance -> s.copy(lowBalanceEnabled = on)
        Upcoming -> s.copy(upcomingEnabled = on)
        ReviewDigest -> s.copy(reviewDigestEnabled = on)
        QuietHours -> s.copy(quietHoursEnabled = on)
    }

    /** The one-field PATCH. */
    fun update(on: Boolean): NotificationSettingsUpdate = when (this) {
        OverBudget -> NotificationSettingsUpdate(overBudgetEnabled = on)
        Reauth -> NotificationSettingsUpdate(reauthEnabled = on)
        CreditLimit -> NotificationSettingsUpdate(creditLimitEnabled = on)
        LowBalance -> NotificationSettingsUpdate(lowBalanceEnabled = on)
        Upcoming -> NotificationSettingsUpdate(upcomingEnabled = on)
        ReviewDigest -> NotificationSettingsUpdate(reviewDigestEnabled = on)
        QuietHours -> NotificationSettingsUpdate(quietHoursEnabled = on)
    }

    /** The Android channels this switch's notifications use. */
    val channels: List<NotificationChannelId>
        get() = when (this) {
            OverBudget -> listOf(NotificationChannelId.OverBudget)
            Reauth -> listOf(NotificationChannelId.BankStopped, NotificationChannelId.BankSoon)
            CreditLimit -> listOf(NotificationChannelId.CreditLimit)
            LowBalance -> listOf(NotificationChannelId.LowBalance)
            Upcoming -> listOf(NotificationChannelId.Upcoming)
            ReviewDigest -> listOf(NotificationChannelId.Review)
            QuietHours -> emptyList()
        }

    companion object {
        /** The event switches, in the sheet's order (quiet hours has its own card); the account events sit together. */
        val events: List<NotificationSwitch> = listOf(OverBudget, Reauth, CreditLimit, LowBalance, Upcoming, ReviewDigest)
    }
}

/** Quiet hours' two times ("HH:mm", half hours). */
enum class QuietEdge {
    Start, End;

    fun read(s: NotificationSettings): String = if (this == Start) s.quietStart else s.quietEnd
    fun write(s: NotificationSettings, time: String): NotificationSettings = if (this == Start) s.copy(quietStart = time) else s.copy(quietEnd = time)
    fun update(time: String): NotificationSettingsUpdate =
        if (this == Start) NotificationSettingsUpdate(quietStart = time) else NotificationSettingsUpdate(quietEnd = time)

    /** The other edge: quiet hours can't start and end at the same time. */
    val other: QuietEdge get() = if (this == Start) End else Start
}
