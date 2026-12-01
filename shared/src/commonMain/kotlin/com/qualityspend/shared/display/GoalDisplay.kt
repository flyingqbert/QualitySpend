package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.isPaused
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.datetime.LocalDate
import kotlinx.datetime.yearMonth
import kotlin.math.roundToInt

/** "1st", "2nd", "3rd", "4th", "11th", "21st", "22nd". */
fun ordinal(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$suffix"
}

/** "on the 1st", "on the last day". */
fun scheduleDayText(day: Int): String = if (day == GoalMath.LAST_DAY) "on the last day" else "on the ${ordinal(day)}"

/** "$200 on the 1st", "$200 on the last day". */
fun SavingsGoal.scheduleText(): String = "${contribution.formatShort()} ${scheduleDayText(scheduleDay)}"

/** The next scheduled contribution: when, and how much (already cut to what's left of the goal). */
data class NextContribution(val date: LocalDate, val amount: Money) {
    /** "Next: $210 on Mar 1" */
    val text: String get() = "Next: ${amount.formatShort()} on ${Formatters.shortDate(date)}"
    /** "next $210 on Mar 1", for joining after "$3,300 to go · ". */
    val inlineText: String get() = "next ${amount.formatShort()} on ${Formatters.shortDate(date)}"
}

/**
 * The next monthly contribution on or after [today], or null when nothing more is scheduled: reached,
 * paid, completed, or paused ([isPaused] against [accounts]; null = accounts unknown, judged on the account id alone).
 */
fun SavingsGoal.nextContribution(today: LocalDate, accounts: List<Account>? = null): NextContribution? {
    if (status != GoalStatus.Active || paused(accounts)) return null
    val amount = GoalMath.cappedContribution(contribution, saved, goal)
    if (amount.isZero) return null
    val date = GoalMath.nextScheduledDate(scheduleDay, scheduleStart, scheduledThrough)
    return NextContribution(maxOf(date, today), amount)
}

/** "Reaches $1,200 by Nov 2027" from the monthly contributions alone; null once reached. */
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
)

/** Paused per [isPaused]; without [accounts], only a goal with no account at all counts as paused. */
private fun SavingsGoal.paused(accounts: List<Account>?): Boolean =
    if (accounts != null) isPaused(accounts) else status == GoalStatus.Active && accountId == null

/** [accounts]: the person's accounts, to tell whether saving is paused ([isPaused]). */
fun SavingsGoal.display(today: LocalDate, accounts: List<Account>? = null): GoalDisplay {
    val pct = if (goal.cents <= 0) 100 else (saved.cents * 100.0 / goal.cents).roundToInt().coerceIn(0, 100)
    val progress = if (goal.cents <= 0) 1f else (saved.cents.toFloat() / goal.cents).coerceIn(0f, 1f)
    val paused = paused(accounts)
    val status = when (status) {
        GoalStatus.Active -> if (paused) "Paused: pick an account" else scheduleText()
        GoalStatus.Reached -> "Goal reached"
        GoalStatus.Paid -> "Paid"
        GoalStatus.Completed -> "Completed"
    }
    val toGo = "${left.formatShort()} to go"
    val line = when {
        this.status != GoalStatus.Active -> status
        paused -> toGo
        else -> listOfNotNull(toGo, nextContribution(today, accounts)?.inlineText).joinToString(" · ")
    }
    return GoalDisplay(
        name = name,
        savedText = saved.formatShort(),
        ofText = "of ${goal.formatShort()}",
        statusText = status,
        progressLine = line,
        progress = progress,
        percent = pct,
        reached = this.status == GoalStatus.Reached,
        paused = paused,
        accessibilityText = "$name, ${saved.formatShort()} of ${goal.formatShort()} saved, $pct%, ${status.replaceFirstChar { it.lowercase() }}",
        barLabel = "$name goal",
        barState = "$pct% saved",
    )
}

/** One history line in the goal sheet. */
data class EntryDisplay(
    /** "Monthly", "Added", "Taken out", "Paid" */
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
        EntryKind.Scheduled -> "Monthly"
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
