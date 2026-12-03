package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.isPaused
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalFigures
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.GoalStatusKey
import com.qualityspend.shared.model.canPayFrom
import com.qualityspend.shared.model.GoalsSummary
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.yearMonth
import kotlin.math.roundToInt

/**
 * The Overview Saving card's total line from the server's (or optimistically recomputed) totals:
 * "$1,240 saved of $8,000"; null without goals.
 */
fun GoalsSummary.totalText(): String? = if (count == 0) null else savingTotalText(totalSaved, totalGoal)

/** "$1,240 saved of $8,000" ([GoalsSummary.totalText]; apps count [saved] up through it). */
fun savingTotalText(saved: Money, goal: Money): String = "${saved.formatShort()} saved of ${goal.formatShort()}"

/** "1st", "2nd", "3rd", "4th", "11th", "21st", "22nd". */
fun ordinal(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suffix"
}

/** "on the 1st", "on the last day". */
fun scheduleDayText(day: Int): String = if (day == GoalMath.LAST_DAY) "on the last day" else "on the ${ordinal(day)}"

/** "every paycheck", "every other paycheck", "every 3 paychecks". */
fun paycheckEveryText(every: Int): String = when {
    every <= 1 -> "every paycheck"
    every == 2 -> "every other paycheck"
    else -> "every $every paychecks"
}

/** "$200 on the 1st", "$200 on the last day", "$100 every other paycheck" (the contribution as of today, increases applied). */
fun SavingsGoal.scheduleText(today: LocalDate? = null): String {
    val amount = (today?.let { GoalMath.effectiveIncrease(this, it)?.first } ?: contribution).formatShort()
    return paycheck?.let { "$amount ${paycheckEveryText(it.every)}" } ?: "$amount ${scheduleDayText(scheduleDay)}"
}

/**
 * The next scheduled contribution: how much (already cut to what's left of the goal, increases applied) and when.
 * [date] is null for a paycheck whose payer's cadence isn't known yet; [paychecksAway] (1 = the next one) is set for paychecks.
 */
data class NextContribution(val date: LocalDate?, val amount: Money, val paychecksAway: Int? = null, val today: LocalDate? = null) {
    private val dateText: String get() = date?.let { d -> today?.let { aheadDateText(d, it) } ?: Formatters.shortDate(d) }.orEmpty()
    private val whenText: String get() = when {
        // A paycheck's date is an estimate from the payer's usual cadence.
        date != null && paychecksAway != null -> "around $dateText"
        date != null -> "on $dateText"
        paychecksAway == null || paychecksAway <= 1 -> "on the next paycheck"
        else -> "in $paychecksAway paychecks"
    }
    /** "Next: $210 on Mar 1", "Next: $100 around Dec 11", "Next: $100 in 2 paychecks" */
    val text: String get() = "Next: ${amount.formatShort()} $whenText"
    /** "next $210 on Mar 1", for joining after "$3,300 to go · ". */
    val inlineText: String get() = "next ${amount.formatShort()} $whenText"
}

/**
 * The next contribution on or after [today], or null when nothing more is scheduled: reached,
 * paid, completed, or paused ([isPaused] against [accounts]; null = accounts unknown, judged on the account id alone).
 */
fun SavingsGoal.nextContribution(today: LocalDate, accounts: List<Account>? = null): NextContribution? {
    serverFigures(today, accounts)?.let { return it.next }
    return localNextContribution(today, paused(accounts))
}

/** [nextContribution] worked out here, [paused] per [isPaused]. */
internal fun SavingsGoal.localNextContribution(today: LocalDate, paused: Boolean): NextContribution? {
    if (status != GoalStatus.Active || !autoSave || savingPaused || paused) return null
    val p = paycheck
    val (date, raw) = GoalMath.upcoming(this, today).firstOrNull()
        ?: (null to (GoalMath.effectiveIncrease(this, today)?.first ?: contribution))
    val amount = GoalMath.cappedContribution(raw, saved, goal)
    if (amount.isZero) return null
    return NextContribution(date, amount, p?.let { GoalMath.paychecksUntilNext(it.counted, it.every) }, today)
}

/** "Mar 1", or "Nov 28, 2027" for a date 300 or more days off, so a date a year out never reads as this year's. */
fun aheadDateText(date: LocalDate, today: LocalDate): String =
    Formatters.shortDate(date) + if (today.daysUntil(date) >= 300) ", ${date.year}" else ""

/** "5%", "2.5%", "0.25%" from basis points. */
fun percentText(basisPoints: Long): String {
    val whole = basisPoints / 100
    val frac = (basisPoints % 100).toString().padStart(2, '0').trimEnd('0')
    return if (frac.isEmpty()) "$whole%" else "$whole.$frac%"
}

/** "every month", "every 3 months" */
fun everyMonthsText(months: Int): String = if (months <= 1) "every month" else "every $months months"

/** "Increases 5% every 3 months", "Increases $25 every month". */
fun IncreasePlan.text(): String {
    val by = when (kind) {
        IncreaseKind.Percent -> percentText(value)
        IncreaseKind.Amount -> Money(value).formatShort()
    }
    return "Increases $by ${everyMonthsText(everyMonths)}"
}

/** "Increases 5% every 3 months · next on Mar 1"; null without an auto increase, or once the goal stopped saving. */
fun SavingsGoal.increaseText(today: LocalDate): String? {
    if (status != GoalStatus.Active || savingPaused) return null
    val (_, inc) = GoalMath.effectiveIncrease(this, today) ?: return null
    return "${inc.plan.text()} · next on ${aheadDateText(inc.nextOn, today)}"
}

/** "Every 2 weeks", "Every month", "Every 10 days"; null without a steady cadence. */
fun cadenceText(days: Int?): String? = when (days) {
    null -> null
    in 6..8 -> "Every week"
    in 13..16 -> "Every 2 weeks"
    in 26..35 -> "Every month"
    in 84..98 -> "Every 3 months"
    in 350..380 -> "Every year"
    else -> "Every $days days"
}

/** The paycheck picker's second line: "Every 2 weeks · last $2,150 on Nov 28", or "2 deposits · last $40 on Nov 3". */
fun PaycheckCandidate.subtitle(): String {
    val last = recent.maxByOrNull { it.date }
    val lastText = last?.let { "last ${it.amount.formatShort()} on ${Formatters.shortDate(it.date)}" }
    val cadence = cadenceText(cadenceDays) ?: "${recent.size} deposit${if (recent.size == 1) "" else "s"}"
    return listOfNotNull(cadence, lastText).joinToString(" · ")
}

/** "Reaches $1,200 by Nov 2027" from the scheduled contributions (and any auto increase); null once reached or not known. */
fun SavingsGoal.projectionText(today: LocalDate): String? =
    GoalMath.projectedReachDate(this, today)?.let { "Reaches ${goal.formatShort()} by ${Formatters.monthShort(it.yearMonth)}" }

/** Text for one goal row and the goal sheet, so Android and iOS say the same thing. */
data class GoalDisplay(
    val name: String,
    /** "$1,700" */
    val savedText: String,
    /** "of $5,000" */
    val ofText: String,
    /** Row status: the schedule ("$200 on the 1st"), "Paused: pick an account", "Goal reached", "Completed", "Paid". */
    val statusText: String,
    /**
     * The goal sheet's line under the bar: "$3,300 to go · next $200 on Dec 1", "$3,300 to go" (paused),
     * "Goal reached", "Completed".
     */
    val progressLine: String,
    /** Bar fill, 0..1. */
    val progress: Float,
    /** Saved as a share of the goal, capped at 100. */
    val percent: Int,
    val reached: Boolean,
    /** Active, but saving is paused until another account is picked. */
    val paused: Boolean,
    /** "Couch, $1,700 of $5,000 saved, 34%, $200 on the 1st". */
    val accessibilityText: String,
    /** The bar's TalkBack name and state: "Couch goal", "34% saved". */
    val barLabel: String,
    val barState: String,
    /** "Increases 5% every 3 months · next on Mar 1" while saving with an auto increase, else null. */
    val increaseText: String? = null,
    /** "Pause saving" is on (the person's own pause): "Paused" with a pause icon, the bar in gray. */
    val savingPaused: Boolean = false,
    /** What [statusText] says, as a stable key. */
    val statusKey: GoalStatusKey = GoalStatusKey.Schedule,
    /** Offer "Pause saving" / "Resume saving" (saving on its own, and its account can hold it). */
    val canPause: Boolean = false,
    /** Offer "Take money out" (it holds money, and has some). */
    val canWithdraw: Boolean = false,
    /** It can pay for a purchase ("Paid from savings"). */
    val canPayFrom: Boolean = false,
)

/** Paused per [isPaused]; without [accounts], only a goal with no account at all counts as paused. */
private fun SavingsGoal.paused(accounts: List<Account>?): Boolean =
    if (accounts != null) isPaused(accounts) else status == GoalStatus.Active && autoSave && accountId == null

/**
 * The server's figures, while they still describe this goal: it equals their basis, it's still their day, and the
 * [accounts] on screen (when loaded) give the same paused-by-account answer. Null otherwise (work it out here).
 */
internal fun SavingsGoal.serverFigures(today: LocalDate, accounts: List<Account>?): GoalFigures? {
    val f = figures ?: return null
    if (f.asOf != today || f.basis != copy(figures = null)) return null
    if (accounts != null && isPaused(accounts) != f.pausedByAccount) return null
    return f
}

/**
 * [accounts]: the person's accounts, to tell whether saving is paused ([isPaused]). Uses the server's figures while
 * they describe this goal ([GoalFigures]); a goal edited here (optimistic) or an older server's is worked out locally.
 */
fun SavingsGoal.display(today: LocalDate, accounts: List<Account>? = null): GoalDisplay {
    val f = serverFigures(today, accounts) ?: return localDisplay(today, paused(accounts))
    return goalDisplay(f.statusKey, f.statusText, f.progressText, f.percent, f.pausedByAccount, f.increaseText, f.canPause, f.canWithdraw, f.canPayFrom)
}

/** The status line's key: [paused] per [isPaused]. */
internal fun SavingsGoal.statusKey(paused: Boolean): GoalStatusKey = when (status) {
    GoalStatus.Active -> when {
        paused -> GoalStatusKey.NeedsAccount
        !autoSave -> GoalStatusKey.AutoSaveOff
        savingPaused -> GoalStatusKey.SavingPaused
        else -> GoalStatusKey.Schedule
    }
    GoalStatus.Reached -> if (kept) GoalStatusKey.Kept else GoalStatusKey.Reached
    GoalStatus.Paid -> GoalStatusKey.Paid
    GoalStatus.Completed -> GoalStatusKey.Completed
}

/** [display] worked out here (the server runs this too), [paused] per [isPaused]. */
internal fun SavingsGoal.localDisplay(today: LocalDate, paused: Boolean): GoalDisplay {
    val pct = if (goal.cents <= 0) 100 else (saved.cents * 100.0 / goal.cents).roundToInt().coerceIn(0, 100)
    val key = statusKey(paused)
    val status = when (key) {
        GoalStatusKey.NeedsAccount -> "Paused: pick an account"
        GoalStatusKey.AutoSaveOff -> "Auto save off"
        GoalStatusKey.SavingPaused -> "Paused"
        GoalStatusKey.Schedule -> scheduleText(today)
        GoalStatusKey.Kept -> "Kept · not saving"
        GoalStatusKey.Reached -> "Goal reached"
        GoalStatusKey.Paid -> "Paid"
        GoalStatusKey.Completed -> "Completed"
    }
    val toGo = "${left.formatShort()} to go"
    val line = when {
        this.status != GoalStatus.Active -> status
        paused -> toGo
        else -> listOfNotNull(toGo, localNextContribution(today, paused)?.inlineText).joinToString(" · ")
    }
    return goalDisplay(
        key, status, line, pct, paused, if (paused) null else increaseText(today),
        canPause = canPause && !paused, canWithdraw = canTakeOut, canPayFrom = canPayFrom,
    )
}

private fun SavingsGoal.goalDisplay(
    key: GoalStatusKey, status: String, line: String, pct: Int, paused: Boolean, increase: String?,
    canPause: Boolean, canWithdraw: Boolean, canPayFrom: Boolean,
): GoalDisplay = GoalDisplay(
    name = name,
    savedText = saved.formatShort(),
    ofText = "of ${goal.formatShort()}",
    statusText = status,
    progressLine = line,
    progress = if (goal.cents <= 0) 1f else (saved.cents.toFloat() / goal.cents).coerceIn(0f, 1f),
    percent = pct,
    reached = this.status == GoalStatus.Reached,
    paused = paused,
    savingPaused = this.status == GoalStatus.Active && savingPaused,
    accessibilityText = "$name, ${saved.formatShort()} of ${goal.formatShort()} saved, $pct%, ${status.replaceFirstChar { it.lowercase() }}",
    barLabel = "$name goal",
    barState = "$pct% saved",
    increaseText = increase,
    statusKey = key,
    canPause = canPause,
    canWithdraw = canWithdraw,
    canPayFrom = canPayFrom,
)

/** One history line in the goal sheet. */
data class EntryDisplay(
    /** "Monthly" (or "Paycheck"), "Added", "Taken out", "Paid" */
    val title: String,
    /** "+$200.00", "-$50.00" */
    val amountText: String,
    /** "Dec 1", or "Dec 1, 2025" in another year. */
    val dateText: String,
    val note: String?,
    val added: Boolean,
    /** "Taken out, -$50.00, Dec 1, new tires" */
    val accessibilityText: String,
)

fun SavingsEntry.display(today: LocalDate): EntryDisplay {
    val title = when (kind) {
        EntryKind.Scheduled -> if (fromPaycheck) "Paycheck" else "Monthly"
        EntryKind.OneTime -> "Added"
        EntryKind.Withdrawal -> "Taken out"
        EntryKind.Paid -> "Paid"
    }
    val amountText = (if (amount.cents > 0) "+" else "") + amount.format()
    val date = Formatters.shortDate(onDate) + if (onDate.year != today.year) ", ${onDate.year}" else ""
    val n = note?.trim()?.takeIf { it.isNotEmpty() }
    return EntryDisplay(
        title = title,
        amountText = amountText,
        dateText = date,
        note = n,
        added = amount.cents > 0,
        accessibilityText = listOfNotNull(title, amountText, date, n).joinToString(", "),
    )
}

/** "Paid from Couch": the purchase's chip and its detail row. */
val PaidFromGoal.text: String get() = "Paid from $goalName"

/** "$212.63": what the goal gave (the detail row's caption adds "Left out of budgets"). */
val PaidFromGoal.amountText: String get() = amount.format()

/** "Paid from Couch, $212.63 from savings, left out of budgets" (TalkBack, detail row). */
val PaidFromGoal.accessibilityText: String get() = "Paid from $goalName, ${amount.format()} from savings, left out of budgets"

/**
 * A goal in the "Pay from savings" picker for a [purchase]: "$1,700 saved", or when it has less than the purchase
 * "$100 saved · covers $100 of $212.63" (the purchase still leaves budgets in full).
 */
fun SavingsGoal.pickerSubtitle(purchase: Money): String =
    if (saved >= purchase) "${saved.formatShort()} saved"
    else "${saved.formatShort()} saved · covers ${saved.formatShort()} of ${purchase.formatShort()}"

/**
 * After paying with money left. Asked only for a goal that had reached its target ([GoalPayment.asksKeepOrTakeOut]):
 * [title] "$150 left in Couch", [keepText] "Keep $150 in Couch", [takeOutText] "Take $150 out". Otherwise the money
 * stays and the snackbar says [stillInText] "$150 still in Couch".
 */
data class MoneyLeftDisplay(val title: String, val keepText: String, val takeOutText: String, val stillInText: String)

fun GoalPayment.moneyLeftDisplay(): MoneyLeftDisplay {
    val left = goal.saved.formatShort()
    return MoneyLeftDisplay("$left left in ${goal.name}", "Keep $left in ${goal.name}", "Take $left out", "$left still in ${goal.name}")
}
