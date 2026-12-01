package com.qualityspend.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.number
import kotlinx.datetime.onDay
import kotlinx.datetime.plusMonth
import kotlinx.datetime.yearMonth
import kotlin.time.Instant

/** [wire] is the API and database value. */
enum class GoalStatus(val wire: String) {
    /** Saving on schedule. */
    Active("active"),
    /** Saved the whole goal: scheduled contributions stop; the money stays set aside. */
    Reached("reached"),
    /** Spent from (phase 3): the money is released. */
    Paid("paid"),
    /** "Mark complete": the money is released. */
    Completed("completed");

    /**
     * The money is still set aside: the goal shows on Budgets › Saving, counts toward an account's
     * set-aside total, and its ledger can change. Every total must filter on this, never on a status list.
     */
    val holdsMoney: Boolean get() = this == Active || this == Reached

    companion object {
        /** Lenient, for the apps: an unknown status from a newer server reads as Active. */
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: Active
        /** Strict, for the server: an unknown value is a bug. */
        fun fromWire(s: String) = entries.firstOrNull { it.wire == s } ?: throw IllegalArgumentException("Unknown goal status $s")
    }
}

data class SavingsGoal(
    val id: String,
    val name: String,
    val position: Int,
    val goal: Money,
    /** Null when the account's bank was removed: saving pauses until another account is picked. */
    val accountId: String?,
    /** What each monthly contribution sets aside. */
    val contribution: Money,
    /** 1–28, or [GoalMath.LAST_DAY]. */
    val scheduleDay: Int,
    val status: GoalStatus,
    /** Sum of the ledger. */
    val saved: Money,
    /** Schedule bookkeeping for [GoalMath.nextScheduledDate]: don't show these. */
    val scheduleStart: LocalDate,
    val scheduledThrough: LocalDate?,
) {
    /** What's still to save, never below zero. */
    val left: Money get() = Money((goal.cents - saved.cents).coerceAtLeast(0))
}

/** [wire] is the API and database value. */
enum class EntryKind(val wire: String) {
    Scheduled("scheduled"), OneTime("one_time"), Withdrawal("withdrawal"), Paid("paid");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: OneTime
        fun fromWire(s: String) = entries.firstOrNull { it.wire == s } ?: throw IllegalArgumentException("Unknown entry kind $s")
    }
}

/** One ledger line: [amount] is positive for money added, negative for money taken out. */
data class SavingsEntry(
    val id: String,
    val goalId: String,
    val kind: EntryKind,
    val amount: Money,
    val onDate: LocalDate,
    val transactionId: String? = null,
    val note: String? = null,
    val createdAt: Instant,
) {
    /** Still being saved (optimistic): it can't be removed yet. */
    val isPending: Boolean get() = id.startsWith(PENDING_PREFIX)

    companion object {
        const val PENDING_PREFIX = "pending-"
    }
}

/**
 * What the goal editor saves. [accountId] is required to create a goal; null on an edit keeps the goal as
 * it is (a goal whose bank was removed can still be renamed before another account is picked).
 */
data class GoalDraft(
    val name: String,
    val goal: Money,
    val accountId: String?,
    val contribution: Money,
    val scheduleDay: Int,
)

/**
 * The schedule and ledger rules, shared by the server's contribution job and the apps' optimistic
 * updates and "Next: …" text, so they always agree.
 */
object GoalMath {
    /** `schedule_day` value for "the last day of the month". */
    const val LAST_DAY = 31
    /** The largest goal or single amount: $10 million. */
    const val MAX_CENTS = 1_000_000_000L
    const val NAME_MAX = 40
    const val NOTE_MAX = 200

    fun isValidDay(day: Int) = day in 1..28 || day == LAST_DAY
    fun isValidAmount(m: Money) = m.cents in 1..MAX_CENTS

    /** The day [day] falls on in [month]: "last day" (31) is clamped to the month's length. */
    fun scheduledDate(month: YearMonth, day: Int): LocalDate =
        month.onDay(minOf(day, month.lastDay.day))

    /**
     * The next scheduled contribution: the first scheduled date on or after [scheduleStart] in a month
     * after [scheduledThrough]'s. So there's one contribution per calendar month, changing the day
     * never adds a second one, and a goal that goes back to saving (new [scheduleStart] = today)
     * neither repeats a month nor catches up the months it was reached or completed.
     */
    fun nextScheduledDate(day: Int, scheduleStart: LocalDate, scheduledThrough: LocalDate?): LocalDate {
        var month = scheduleStart.yearMonth
        if (scheduledThrough != null && scheduledThrough.yearMonth >= month) month = scheduledThrough.yearMonth.plusMonth()
        val date = scheduledDate(month, day)
        return if (date >= scheduleStart) date else scheduledDate(month.plusMonth(), day)
    }

    /** The month key a monthly contribution is stored under ("2026-12"), unique per goal. */
    fun periodKey(date: LocalDate): String = "${date.year}-${date.month.number.toString().padStart(2, '0')}"

    /** A scheduled contribution that would pass the goal is cut to what's left (zero once reached). */
    fun cappedContribution(contribution: Money, saved: Money, goal: Money): Money =
        Money(minOf(contribution.cents, (goal.cents - saved.cents).coerceAtLeast(0)))

    /**
     * The status after the saved amount (or the goal) changes: reaching the goal turns an active goal
     * Reached; dropping below it (a withdrawal, a removed entry, a bigger goal) turns a reached goal
     * Active again. Paid and Completed goals keep their status: their money is released and their
     * ledger is closed (the server refuses new or removed entries with `goal_closed`).
     */
    fun statusFor(current: GoalStatus, saved: Money, goal: Money): GoalStatus = when (current) {
        GoalStatus.Active -> if (saved >= goal) GoalStatus.Reached else GoalStatus.Active
        GoalStatus.Reached -> if (saved < goal) GoalStatus.Active else GoalStatus.Reached
        else -> current
    }

    /**
     * "Paid from savings" takes the purchase's amount from the goal, at most what's saved (never below $0).
     * The purchase leaves budgets in full either way.
     */
    fun paidAmount(purchase: Money, saved: Money): Money = Money(minOf(purchase.cents, saved.cents).coerceAtLeast(0))

    /** Withdrawals never go below $0 saved. */
    fun canWithdraw(amount: Money, saved: Money): Boolean = amount.cents in 1..saved.cents

    /**
     * The day the monthly contributions alone would reach the goal, starting from the next one, or null
     * when it's already reached or would take more than 50 years.
     */
    fun projectedReachDate(goal: SavingsGoal, today: LocalDate): LocalDate? {
        if (goal.saved >= goal.goal || goal.contribution.cents <= 0) return null
        var saved = goal.saved
        var through = goal.scheduledThrough
        repeat(600) {
            val next = maxOf(nextScheduledDate(goal.scheduleDay, goal.scheduleStart, through), today)
            saved += cappedContribution(goal.contribution, saved, goal.goal)
            if (saved >= goal.goal) return next
            through = next
        }
        return null
    }
}

/**
 * The goal after its saved amount changes by [delta] (optimistic add / take out / remove). A goal that
 * goes back to saving restarts its schedule from [today], so missed months aren't caught up.
 */
fun SavingsGoal.withSaved(delta: Money, today: LocalDate): SavingsGoal {
    val saved = this.saved + delta
    val status = GoalMath.statusFor(status, saved, goal)
    return if (status == GoalStatus.Active && this.status != GoalStatus.Active) {
        copy(saved = saved, status = status, scheduleStart = today)
    } else {
        copy(saved = saved, status = status)
    }
}

/** A goal a purchase can be paid from: it still holds money, and has some. The "Paid from savings" picker lists these. */
val SavingsGoal.canPayFrom: Boolean get() = status.holdsMoney && saved.cents > 0

/**
 * The purchase and its goal after "Paid from savings" (or undoing it). [reachedBefore]: the goal had reached its
 * target before paying (only then is the person asked what to do with what's left).
 */
data class GoalPayment(val transaction: Transaction, val goal: SavingsGoal, val reachedBefore: Boolean = false) {
    /** The goal still holds money (emptied goals close on their own). */
    val moneyLeft: Boolean get() = goal.status.holdsMoney && goal.saved.cents > 0

    /**
     * Ask "Keep $150 in Couch" / "Take $150 out": a reached goal paid for its purchase with money left over. A goal
     * still saving just keeps what's left (it's still saving toward its target).
     */
    val asksKeepOrTakeOut: Boolean get() = reachedBefore && moneyLeft
}

/**
 * The goal after paying [amount] (from [GoalMath.paidAmount]) for a purchase: emptied, it becomes [GoalStatus.Paid]
 * (closed, drops off Saving); with money left it settles like a take-out. Same rule as the server.
 */
fun SavingsGoal.afterPaying(amount: Money, today: LocalDate): SavingsGoal =
    if (saved.cents - amount.cents <= 0) copy(saved = Money.ZERO, status = GoalStatus.Paid) else withSaved(-amount, today)

/** The goal after a purchase's payment of [amount] is undone: a paid goal reopens, others settle. Same rule as the server. */
fun SavingsGoal.afterUnpaying(amount: Money, today: LocalDate): SavingsGoal = when (status) {
    GoalStatus.Paid -> copy(saved = saved + amount).reopened(today)
    GoalStatus.Completed -> copy(saved = saved + amount)
    else -> withSaved(amount, today)
}

/**
 * Saving is paused: an active goal whose account was removed (null), is unknown, or can't hold a goal
 * ([Account.canHoldGoal]: hidden, or not a checking/savings account). The server's job skips exactly these.
 */
fun SavingsGoal.isPaused(accounts: List<Account>): Boolean =
    status == GoalStatus.Active && (accountId == null || accounts.none { it.id == accountId && it.canHoldGoal })

/** Reopened after Mark complete: Reached when the goal is already met, else saving again from [today]. */
fun SavingsGoal.reopened(today: LocalDate): SavingsGoal =
    if (saved >= goal) copy(status = GoalStatus.Reached)
    else copy(status = GoalStatus.Active, scheduleStart = today)
