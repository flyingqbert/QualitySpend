package com.qualityspend.shared.model

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus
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
    /** What each contribution sets aside (auto increase raises it over time). */
    val contribution: Money,
    /** 1–28, or [GoalMath.LAST_DAY]. Only used on the day-of-the-month schedule. */
    val scheduleDay: Int,
    val status: GoalStatus,
    /** Sum of the ledger. */
    val saved: Money,
    /** Schedule bookkeeping for [GoalMath.nextScheduledDate]: don't show these. */
    val scheduleStart: LocalDate,
    val scheduledThrough: LocalDate?,
    /** Set: saves on paychecks from this payer instead of on [scheduleDay]. */
    val paycheck: PaycheckSchedule? = null,
    /** Set: the contribution goes up on its own. */
    val increase: AutoIncrease? = null,
    /**
     * "Keep $150 in Couch" after paying from a reached goal: it stays [GoalStatus.Reached] below its target (holds what's
     * left, saves nothing more) until it's met again, its goal amount is raised, or it's reopened.
     */
    val kept: Boolean = false,
    /** Off: nothing is set aside on its own; it grows only by money added by hand (a bonus). No paycheck or increase then. */
    val autoSave: Boolean = true,
    /**
     * "Pause saving" (the person's choice; not [isPaused], which is a missing account): nothing is set aside until it's
     * resumed, which saves again from that day.
     */
    val savingPaused: Boolean = false,
    /** The server's derived values (see [GoalFigures]); null from the fakes or an older server. A copy keeps them, but they're used only while the goal equals their basis. */
    val figures: GoalFigures? = null,
) {
    /** Shows "Pause saving" / "Resume saving": saving on its own (or paused by the person). */
    val canPause: Boolean get() = status == GoalStatus.Active && autoSave
    /** What's still to save, never below zero. */
    val left: Money get() = Money((goal.cents - saved.cents).coerceAtLeast(0))
    val schedule: GoalSchedule get() = if (paycheck != null) GoalSchedule.Paycheck else GoalSchedule.DayOfMonth
}

/** [wire] is the API and database value. */
enum class GoalSchedule(val wire: String) {
    /** On a day of the month ([SavingsGoal.scheduleDay]). */
    DayOfMonth("day_of_month"),
    /** On every Nth paycheck from one payer, deposited into the goal's account. */
    Paycheck("paycheck");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: DayOfMonth
    }
}

/**
 * Saving on paychecks: every [every]th posted deposit from [payer] into the goal's account sets the contribution
 * aside (the first one after the schedule starts does, then every [every]th after it).
 */
data class PaycheckSchedule(
    /** The payer's key (the server's merchant key, e.g. "acme corp payroll"): what deposits are matched on. */
    val payer: String,
    /** How the payer reads ("ACME Corp Payroll"). */
    val payerName: String,
    /** 1 = every paycheck, 2 = every other, … */
    val every: Int = 1,
    /** Paychecks counted since the schedule started (bookkeeping for [GoalMath.paychecksUntilNext]). */
    val counted: Int = 0,
    /** The payer's latest deposit and usual gap in days, for the expected next paycheck (null = not known). */
    val lastOn: LocalDate? = null,
    val cadenceDays: Int? = null,
)

/** [wire] is the API and database value. */
enum class IncreaseKind(val wire: String) {
    /** [IncreasePlan.value] is basis points: 500 = 5%. */
    Percent("percent"),
    /** [IncreasePlan.value] is cents. */
    Amount("amount");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s }
    }
}

/** "Increase by 5% every 3 months": [value] is basis points ([IncreaseKind.Percent]) or cents ([IncreaseKind.Amount]). */
data class IncreasePlan(val kind: IncreaseKind, val value: Long, val everyMonths: Int)

/**
 * An auto increase that's on: the plan, the day it next applies, and its [anchor] (the first increase date): every
 * increase falls on anchor + k × everyMonths, so a 31st stays the month's last day instead of drifting to the 28th.
 */
data class AutoIncrease(val plan: IncreasePlan, val nextOn: LocalDate, val anchor: LocalDate = nextOn)

/** One side of an edit, as far as the schedule rules care: the payer (null = day of the month), "every", the increase's months. */
data class ScheduleSide(val payer: String?, val every: Int = 1, val increaseMonths: Int? = null)

/**
 * What an edit resets ([GoalMath.scheduleEdit]): [restart] = the schedule starts again today (paychecks before it don't
 * count); [resetCount] = paychecks counted back to 0 (the next one saves); [moveIncrease] = the next increase (and its
 * anchor) moves to everyMonths from today.
 */
data class ScheduleEdit(val restart: Boolean, val resetCount: Boolean, val moveIncrease: Boolean)

/** A repeating deposit into an account, offered as a paycheck to save on. [recent] is newest first. */
data class PaycheckCandidate(
    val payer: String,
    val name: String,
    /** Typical days between deposits, or null when they don't repeat steadily yet. */
    val cadenceDays: Int?,
    val recent: List<Deposit>,
) {
    data class Deposit(val date: LocalDate, val amount: Money)

    /** What a goal saving on this payer stores. */
    fun schedule(every: Int = 1) = PaycheckSchedule(payer, name, every, 0, recent.maxOfOrNull { it.date }, cadenceDays)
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
    /** A scheduled line set aside on a paycheck (not a month). */
    val fromPaycheck: Boolean = false,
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
    /** Set: save on paychecks ([PaycheckSchedule.counted] is ignored); null: on [scheduleDay]. */
    val paycheck: PaycheckSchedule? = null,
    /** Null: no auto increase. The server sets the first increase [IncreasePlan.everyMonths] months from today. */
    val increase: IncreasePlan? = null,
    /** Off: no amount, paycheck or increase ([contribution] is ignored); money is added by hand. */
    val autoSave: Boolean = true,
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
    // NAME_MAX is a <limits.h> macro, so the ObjC header needs another name; Swift still sees NAME_MAX.
    @OptIn(ExperimentalObjCName::class)
    @ObjCName(name = "nameMaxLength", swiftName = "NAME_MAX")
    const val NAME_MAX = 40
    const val NOTE_MAX = 200
    /** "Every N paychecks": 1–26 (a year of every-2-weeks paychecks). */
    const val PAYCHECK_EVERY_MAX = 26
    /** "Every N months" for an auto increase: 1–120. */
    const val INCREASE_MONTHS_MAX = 120
    /** A percent increase is at most 100% (10,000 basis points). */
    const val PERCENT_MAX_BP = 10_000L

    fun isValidPaycheckEvery(n: Int) = n in 1..PAYCHECK_EVERY_MAX
    fun isValidIncrease(p: IncreasePlan) = p.everyMonths in 1..INCREASE_MONTHS_MAX && when (p.kind) {
        IncreaseKind.Percent -> p.value in 1..PERCENT_MAX_BP
        IncreaseKind.Amount -> p.value in 1..MAX_CENTS
    }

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
     * Active again, unless it's [kept] ([SavingsGoal.kept]: it stays Reached). Paid and Completed goals keep their
     * status: their money is released and their ledger is closed (the server refuses new or removed entries with `goal_closed`).
     */
    fun statusFor(current: GoalStatus, saved: Money, goal: Money, kept: Boolean = false): GoalStatus = when (current) {
        GoalStatus.Active -> if (saved >= goal) GoalStatus.Reached else GoalStatus.Active
        GoalStatus.Reached -> if (saved < goal && !kept) GoalStatus.Active else GoalStatus.Reached
        else -> current
    }

    /** A kept goal stays kept while it's Reached below its target; met again (or no longer reached), it's an ordinary goal. */
    fun staysKept(status: GoalStatus, saved: Money, goal: Money): Boolean = status == GoalStatus.Reached && saved < goal

    /**
     * "Paid from savings" takes the purchase's amount from the goal, at most what's saved (never below $0).
     * The purchase leaves budgets in full either way.
     */
    fun paidAmount(purchase: Money, saved: Money): Money = Money(minOf(purchase.cents, saved.cents).coerceAtLeast(0))

    /** Withdrawals never go below $0 saved. */
    fun canWithdraw(amount: Money, saved: Money): Boolean = amount.cents in 1..saved.cents

    /** [contribution] after one increase: + the amount, or + the percent rounded to the cent (half up); at most [MAX_CENTS]. */
    fun increased(contribution: Money, plan: IncreasePlan): Money {
        val by = when (plan.kind) {
            IncreaseKind.Percent -> (contribution.cents * plan.value + 5_000) / 10_000
            IncreaseKind.Amount -> plan.value
        }
        return Money((contribution.cents + by).coerceAtMost(MAX_CENTS))
    }

    /** [date] plus [months] (the 31st becomes the month's last day). */
    fun plusMonths(date: LocalDate, months: Int): LocalDate = date.plus(months, DateTimeUnit.MONTH)

    /** Whole calendar months from [from] to [to] (days ignored). */
    fun monthsBetween(from: LocalDate, to: LocalDate): Int = (to.year * 12 + to.month.number) - (from.year * 12 + from.month.number)

    /** An increase turned on (or re-timed) [today]: the first one is everyMonths from today. */
    fun startIncrease(plan: IncreasePlan, today: LocalDate): AutoIncrease =
        plusMonths(today, plan.everyMonths).let { AutoIncrease(plan, it, it) }

    /**
     * The one rule for what an edit resets, used by the server's PATCH and the apps' optimistic copy:
     * - switching between a day of the month and paychecks, picking another payer, or moving a paycheck goal to another
     *   account restarts it from today (no catch-up) and resets the count;
     * - a new "every" resets the count (the next paycheck saves);
     * - turning the increase on, or a new everyMonths, moves the next increase to everyMonths from today (a new amount keeps it).
     */
    fun scheduleEdit(before: ScheduleSide, after: ScheduleSide, accountChanged: Boolean): ScheduleEdit {
        val switched = (before.payer == null) != (after.payer == null)
        val restart = switched || (after.payer != null && (after.payer != before.payer || accountChanged))
        return ScheduleEdit(
            restart = restart,
            resetCount = after.payer != null && (restart || after.every != before.every),
            moveIncrease = after.increaseMonths != null && after.increaseMonths != before.increaseMonths,
        )
    }

    /**
     * Applies every increase due on or before [upTo]: returns the contribution and the next increase date. Increases
     * due before [scheduleStart] (while the goal was reached, completed or paused) are skipped, not caught up, the same
     * way missed contributions aren't. The server's job and the apps' "Next: …" text both use this.
     */
    fun applyIncreases(contribution: Money, increase: AutoIncrease, scheduleStart: LocalDate, upTo: LocalDate): Pair<Money, LocalDate> {
        var amount = contribution
        var next = increase.nextOn
        val every = increase.plan.everyMonths.coerceAtLeast(1)
        var k = (monthsBetween(increase.anchor, next) / every).coerceAtLeast(0)
        var guard = 0
        while (next <= upTo && guard++ < 2_400) {
            if (next >= scheduleStart) amount = increased(amount, increase.plan)
            next = plusMonths(increase.anchor, ++k * every)
        }
        return amount to next
    }

    /**
     * Whether the paycheck after [counted] counted ones sets money aside: the first one does, then every [every]th
     * ([every] 2: the 1st, 3rd, 5th…).
     */
    fun paycheckSaves(counted: Int, every: Int): Boolean = counted % every.coerceAtLeast(1) == 0

    /** How many paychecks from now the next contribution comes: 1 = the next one. */
    fun paychecksUntilNext(counted: Int, every: Int): Int {
        val n = every.coerceAtLeast(1)
        val r = counted % n
        return if (r == 0) 1 else n - r + 1
    }

    /**
     * When the [k]th paycheck from now is expected, from the payer's latest deposit and usual gap: the next one is
     * the first expected date on or after [today]. Null when the cadence isn't known.
     */
    fun expectedPaycheck(p: PaycheckSchedule, today: LocalDate, k: Int = 1): LocalDate? {
        val last = p.lastOn ?: return null
        val gap = p.cadenceDays?.takeIf { it > 0 } ?: return null
        var next = last.plus(gap, DateTimeUnit.DAY)
        var guard = 0
        while (next < today && guard++ < 10_000) next = next.plus(gap, DateTimeUnit.DAY)
        return next.plus(gap * (k - 1), DateTimeUnit.DAY)
    }

    /**
     * The coming contributions in order: (date, amount before capping at the goal), with increases applied as they
     * fall due. Monthly: each scheduled date (today at the earliest). Paychecks: each expected paycheck that saves;
     * empty when the payer's cadence isn't known.
     */
    fun upcoming(goal: SavingsGoal, today: LocalDate): Sequence<Pair<LocalDate, Money>> = sequence {
        if (!goal.autoSave || goal.savingPaused) return@sequence
        var contribution = goal.contribution
        var increase = goal.increase
        fun amountOn(date: LocalDate): Money {
            increase?.let { inc ->
                val (amount, next) = applyIncreases(contribution, inc, goal.scheduleStart, date)
                contribution = amount
                increase = inc.copy(nextOn = next)
            }
            return contribution
        }
        val p = goal.paycheck
        if (p == null) {
            var through = goal.scheduledThrough
            while (true) {
                val scheduled = nextScheduledDate(goal.scheduleDay, goal.scheduleStart, through)
                val date = maxOf(scheduled, today)
                yield(date to amountOn(date))
                through = scheduled
            }
        } else {
            val first = expectedPaycheck(p, today, paychecksUntilNext(p.counted, p.every)) ?: return@sequence
            val step = (p.cadenceDays ?: return@sequence) * p.every.coerceAtLeast(1)
            var date = first
            while (true) {
                yield(date to amountOn(date))
                date = date.plus(step, DateTimeUnit.DAY)
            }
        }
    }

    /**
     * The day the scheduled contributions alone (with any auto increase) would reach the goal, starting from the
     * next one, or null when it's already reached, the paycheck cadence isn't known, or it would take more than 50 years.
     */
    fun projectedReachDate(goal: SavingsGoal, today: LocalDate): LocalDate? {
        if (!goal.autoSave || goal.savingPaused || goal.saved >= goal.goal || goal.contribution.cents <= 0) return null
        var saved = goal.saved
        val limit = today.plus(50, DateTimeUnit.YEAR)
        for ((date, amount) in upcoming(goal, today)) {
            if (date > limit) return null
            saved += cappedContribution(amount, saved, goal.goal)
            if (saved >= goal.goal) return date
        }
        return null
    }

    /** The current contribution and next increase date once the increases due by [today] are applied. */
    fun effectiveIncrease(goal: SavingsGoal, today: LocalDate): Pair<Money, AutoIncrease>? {
        val inc = goal.increase ?: return null
        // Due today counts as applied (the job applies it on its first run today), so the apps and the job agree.
        val (amount, next) = applyIncreases(goal.contribution, inc, goal.scheduleStart, today)
        return amount to inc.copy(nextOn = next)
    }
}

/**
 * The goal after its saved amount changes by [delta] (optimistic add / take out / remove). A goal that
 * goes back to saving restarts its schedule from [today], so missed months aren't caught up.
 */
fun SavingsGoal.withSaved(delta: Money, today: LocalDate): SavingsGoal {
    val saved = this.saved + delta
    val status = GoalMath.statusFor(status, saved, goal, kept)
    val kept = kept && GoalMath.staysKept(status, saved, goal)
    return if (status == GoalStatus.Active && this.status != GoalStatus.Active) {
        copy(saved = saved, status = status, kept = kept, scheduleStart = today)
    } else {
        copy(saved = saved, status = status, kept = kept)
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
 * (closed, drops off Saving); with money left, a reached goal is [SavingsGoal.kept] (stays reached, saves nothing
 * more) and one still saving keeps saving. Same rule as the server.
 */
fun SavingsGoal.afterPaying(amount: Money, today: LocalDate): SavingsGoal = when {
    saved.cents - amount.cents <= 0 -> copy(saved = Money.ZERO, status = GoalStatus.Paid)
    status == GoalStatus.Reached -> copy(saved = saved - amount, kept = true)
    else -> withSaved(-amount, today)
}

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
    isPaused(accountCanHold = accountId != null && accounts.any { it.id == accountId && it.canHoldGoal })

/** [isPaused] when it's known whether the goal's account can hold a goal ([accountCanHold]; false without an account). */
fun SavingsGoal.isPaused(accountCanHold: Boolean): Boolean = status == GoalStatus.Active && autoSave && (accountId == null || !accountCanHold)

/** Reopened after Mark complete: Reached when the goal is already met, else saving again from [today]. */
fun SavingsGoal.reopened(today: LocalDate): SavingsGoal =
    if (saved >= goal) copy(status = GoalStatus.Reached, kept = false)
    else copy(status = GoalStatus.Active, kept = false, scheduleStart = today)

/** The goal after an edit saves [draft] (the optimistic copy): resets per [GoalMath.scheduleEdit], the server's rule. */
fun SavingsGoal.edited(draft: GoalDraft, today: LocalDate): SavingsGoal {
    val after = draft.paycheck
    val plan = draft.increase
    val e = GoalMath.scheduleEdit(
        ScheduleSide(paycheck?.payer, paycheck?.every ?: 1, increase?.plan?.everyMonths),
        ScheduleSide(after?.payer, after?.every ?: 1, plan?.everyMonths),
        accountChanged = draft.accountId != null && draft.accountId != accountId,
    )
    val paycheck = after?.let { a ->
        val kept = if (e.restart) a else (paycheck ?: a).copy(every = a.every)
        if (e.resetCount) kept.copy(counted = 0) else kept
    }
    val increase = plan?.let { p -> if (e.moveIncrease || increase == null) GoalMath.startIncrease(p, today) else increase.copy(plan = p) }
    return copy(
        name = draft.name.trim(), goal = draft.goal, accountId = draft.accountId ?: accountId, contribution = draft.contribution,
        scheduleDay = draft.scheduleDay, scheduleStart = if (e.restart) maxOf(scheduleStart, today) else scheduleStart,
        paycheck = paycheck, increase = increase,
        kept = kept && draft.goal <= goal, // a bigger goal amount restarts saving
    ).let { g ->
        when {
            // Auto save off keeps the last amount (for turning it back on); back on, it saves from today.
            !draft.autoSave -> g.copy(autoSave = false, savingPaused = false, contribution = contribution, paycheck = null, increase = null)
            !autoSave -> g.copy(autoSave = true, scheduleStart = maxOf(g.scheduleStart, today))
            else -> g
        }
    }.withSaved(Money.ZERO, today)
}

/** A goal made from [draft] today, as the server would start it (used for the editor's preview). */
fun GoalDraft.newGoal(today: LocalDate, id: String = "new"): SavingsGoal = SavingsGoal(
    id, name.trim(), 0, goal, accountId, contribution, scheduleDay, GoalStatus.Active, Money.ZERO, today, null,
    paycheck = paycheck?.copy(counted = 0),
    increase = increase?.let { GoalMath.startIncrease(it, today) },
    autoSave = autoSave,
)

/** The goal after "Pause saving" ([paused]) or "Resume saving": resuming saves again from [today] (no catch-up). Same rule as the server. */
fun SavingsGoal.withSavingPaused(paused: Boolean, today: LocalDate): SavingsGoal =
    if (paused) copy(savingPaused = true) else copy(savingPaused = false, scheduleStart = if (savingPaused) maxOf(scheduleStart, today) else scheduleStart)

