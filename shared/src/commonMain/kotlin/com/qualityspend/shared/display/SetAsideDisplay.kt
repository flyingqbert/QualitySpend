package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertMath
import com.qualityspend.shared.model.BreakdownAmount
import com.qualityspend.shared.model.BreakdownRole
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.sum

/**
 * What the bank says can be spent from a checking or savings account: "available" (the balance minus
 * pending charges) when it reports one, else the balance. Free to spend starts from this. Null for cards
 * and loans, which can't hold savings goals.
 */
val Account.spendable: Money? get() = serverFreeToSpend?.spendable ?: localSpendable

/** [spendable] worked out here (what the server sends as `spendableCents`). */
internal val Account.localSpendable: Money? get() = BalanceAlertMath.spendableCents(type, balance?.cents, available?.cents)?.let(::Money)

/** The goals whose money sits in this account (active and reached; paused ones too: the money is still set aside). */
fun Account.goalsIn(goals: List<SavingsGoal>): List<SavingsGoal> = goals.filter { it.accountId == id && it.status.holdsMoney }

/**
 * What's set aside in this account: from [goals] when they're loaded (so goal edits show at once), else
 * the server's [Account.setAside].
 */
fun Account.setAsideIn(goals: List<SavingsGoal>?): Money = goals?.let { goalsIn(it).map { g -> g.saved }.sum() } ?: setAside

/**
 * "Free to spend" = [spendable] − set aside; null when the bank hasn't reported a balance. The server's
 * (`freeToSpendCents`) when [setAside] is the total it used, else worked out here (a goal edit not yet refreshed).
 */
fun Account.freeToSpend(setAside: Money): Money? =
    serverFreeToSpend?.takeIf { it.setAside == setAside }?.freeToSpend ?: spendable?.let { it - setAside }

const val FREE_TO_SPEND = "Free to spend"

/** Money with a true minus sign ("−$120.00"): a computed amount that can go below zero, set in tabular figures. */
fun Money.formatSigned(): String = if (isNegative) "−" + abs.format() else format()

/**
 * "$120.00 more set aside than in the account": the words that go with the warning style below $0. Hidden: "More set
 * aside than in the account" (the warning stays, the amount goes).
 */
fun overSetAsideText(free: Money, visibility: AmountVisibility): String =
    if (visibility.isHidden) "More set aside than in the account" else "${free.abs.format()} more set aside than in the account"

enum class BreakdownLineKind {
    /** The bank's balance: the number on the account row (ink). */
    Balance,
    /** Taken off the balance (muted, in parentheses): pending charges, a goal, or the set-aside total. */
    Subtraction,
    /** The bank's own difference that adds to it ("Bank adjustment +$20.00"): muted, either sign. */
    Adjustment,
}

/** One line above the hairline: "Balance  $2,184.07", "Pending  ($50.00)", "Couch  ($1,700.00)". */
data class BreakdownLine(val label: String, val amountText: String, val kind: BreakdownLineKind)

/**
 * The account settings sheet's breakdown. It starts from the row's headline number (the balance) and every
 * line takes something off it, so the lines add up to Free to spend: Balance − Pending − each goal.
 */
data class SetAsideBreakdown(
    val lines: List<BreakdownLine>,
    /** "Free to spend" */
    val freeLabel: String = FREE_TO_SPEND,
    /** "$434.07", "−$120.00" below zero, or "Not reported yet" without a balance. */
    val freeText: String,
    /** Null when the bank hasn't reported a balance, or while amounts are hidden (no real number in a masked model). */
    val free: Money?,
    /** Below $0: shown in the warning style, with [overText]. */
    val over: Boolean,
    /** "$120.00 more set aside than in the account", or null. */
    val overText: String?,
    /** "Balance $2,184.07, pending $50.00, Couch $1,700.00 set aside, free to spend $434.07". */
    val accessibilityText: String,
)

/**
 * The breakdown for this account's settings sheet, or null when nothing is set aside here. The server's lines
 * (`breakdown`) while they name the same goals and amounts as [goals] (or [goals] aren't loaded); else worked out
 * here, so a goal edit shows at once. Without either: one "Set aside" line with the server's total, so the sheet
 * always explains a row that says "set aside".
 */
fun Account.setAsideBreakdown(goals: List<SavingsGoal>?, visibility: AmountVisibility): SetAsideBreakdown? {
    val live = goals?.let { goalLines(it) }
    serverFreeToSpend?.breakdown?.let { server ->
        if (live == null || live == server.filter { it.role == BreakdownRole.Goal }) return formatBreakdown(server, visibility)
    }
    val goalLines = live ?: listOfNotNull(setAside.takeIf { it.cents != 0L }?.let { BreakdownAmount(BreakdownRole.SetAside, "Set aside", it) })
    if (goalLines.isEmpty()) return null
    return formatBreakdown(breakdownAmounts(goalLines), visibility)
}

/** One line per goal in this account that holds money (none at $0), in [goals]' order. */
internal fun Account.goalLines(goals: List<SavingsGoal>): List<BreakdownAmount> =
    goalsIn(goals).filter { it.saved.cents != 0L }.map { BreakdownAmount(BreakdownRole.Goal, it.name, it.saved, it.id) }

/**
 * The breakdown's numbers: from the row's headline (the balance; "Available (balance not reported)" when only that's
 * reported), the bank's pending difference, then [goalLines]. What the server sends as `breakdown`.
 */
internal fun Account.breakdownAmounts(goalLines: List<BreakdownAmount>): List<BreakdownAmount> {
    val lines = mutableListOf<BreakdownAmount>()
    val bal = balance
    val avail = available
    when {
        bal != null -> {
            lines += BreakdownAmount(BreakdownRole.Balance, "Balance", bal)
            // The row shows the balance; Free to spend starts from "available": show the difference so the lines add up.
            val pending = if (avail != null) bal - avail else Money.ZERO
            if (pending.cents > 0) lines += BreakdownAmount(BreakdownRole.Pending, "Pending", pending)
            else if (pending.cents < 0) lines += BreakdownAmount(BreakdownRole.Adjustment, "Bank adjustment", pending.abs)
        }
        avail != null -> lines += BreakdownAmount(BreakdownRole.Available, "Available (balance not reported)", avail)
    }
    return lines + goalLines
}

/** Hidden: every line's amount is "$••••" (no parentheses or sign), spoken "hidden"; the over warning keeps its words. */
private fun Account.formatBreakdown(amounts: List<BreakdownAmount>, v: AmountVisibility): SetAsideBreakdown {
    val lines = amounts.map { a ->
        when (a.role) {
            BreakdownRole.Balance, BreakdownRole.Available -> BreakdownLine(a.label, v.text { a.amount.format() }, BreakdownLineKind.Balance)
            BreakdownRole.Pending, BreakdownRole.Goal, BreakdownRole.SetAside -> BreakdownLine(a.label, v.text { "(${a.amount.format()})" }, BreakdownLineKind.Subtraction)
            BreakdownRole.Adjustment -> BreakdownLine(a.label, v.text { "+${a.amount.format()}" }, BreakdownLineKind.Adjustment)
        }
    }
    val spoken = amounts.map { a ->
        val amount = v.spoken { a.amount.format() }
        when (a.role) {
            BreakdownRole.Balance -> "Balance $amount"
            BreakdownRole.Available -> "Available $amount"
            BreakdownRole.Pending -> "pending $amount"
            BreakdownRole.Adjustment -> if (v.isHidden) "bank adjustment $amount" else "bank adjustment plus $amount"
            BreakdownRole.Goal, BreakdownRole.SetAside -> "${a.label} $amount set aside"
        }
    }.toMutableList()
    val free = freeToSpend(amounts.filter { it.role.isSetAside }.map { it.amount }.sum())
    val over = free?.isNegative == true
    spoken += "free to spend " + (free?.let { f -> v.spoken { f.formatSigned() } } ?: "not reported yet")
    if (over) spoken += overSetAsideText(free, v).let { if (v.isHidden) it.lowercase() else it }
    return SetAsideBreakdown(
        lines = lines,
        freeText = free?.let { f -> v.text { f.formatSigned() } } ?: "Not reported yet",
        free = free?.takeUnless { v.isHidden },
        over = over,
        overText = if (over) overSetAsideText(free, v) else null,
        accessibilityText = spoken.joinToString(", "),
    )
}
