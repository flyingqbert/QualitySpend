package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.sum

/**
 * What the bank says can be spent from a checking or savings account: "available" (the balance minus
 * pending charges) when it reports one, else the balance. Free to spend starts from this. Null for cards
 * and loans, which can't hold savings goals.
 */
val Account.spendable: Money? get() = if (type == "depository") available ?: balance else null

/** The goals whose money sits in this account (active and reached; paused ones too: the money is still set aside). */
fun Account.goalsIn(goals: List<SavingsGoal>): List<SavingsGoal> = goals.filter { it.accountId == id && it.status.holdsMoney }

/**
 * What's set aside in this account: from [goals] when they're loaded (so goal edits show at once), else
 * the server's [Account.setAside].
 */
fun Account.setAsideIn(goals: List<SavingsGoal>?): Money = goals?.let { goalsIn(it).map { g -> g.saved }.sum() } ?: setAside

/** "Free to spend" = [spendable] − set aside; null when the bank hasn't reported a balance. */
fun Account.freeToSpend(setAside: Money): Money? = spendable?.let { it - setAside }

const val FREE_TO_SPEND = "Free to spend"

/** Money with a true minus sign ("−$120.00"): a computed amount that can go below zero, set in tabular figures. */
fun Money.formatSigned(): String = if (isNegative) "−" + abs.format() else format()

/** "$120.00 more set aside than in the account": the words that go with the warning style below $0. */
fun overSetAsideText(free: Money): String = "${free.abs.format()} more set aside than in the account"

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
    /** Null when the bank hasn't reported a balance. */
    val free: Money?,
    /** Below $0: shown in the warning style, with [overText]. */
    val over: Boolean,
    /** "$120.00 more set aside than in the account", or null. */
    val overText: String?,
    /** "Balance $2,184.07, pending $50.00, Couch $1,700.00 set aside, free to spend $434.07". */
    val accessibilityText: String,
)

/**
 * The breakdown for this account's settings sheet, or null when nothing is set aside here. [goals] null
 * (not loaded, or failed): one "Set aside" line with the server's total, so the sheet always explains a row
 * that says "set aside".
 */
fun Account.setAsideBreakdown(goals: List<SavingsGoal>?): SetAsideBreakdown? {
    val goalLines: List<Pair<String, Money>> = if (goals != null) {
        goalsIn(goals).filter { it.saved.cents != 0L }.map { it.name to it.saved }
    } else {
        listOfNotNull(setAside.takeIf { it.cents != 0L }?.let { "Set aside" to it })
    }
    if (goalLines.isEmpty()) return null
    val setAside = goalLines.map { it.second }.sum()
    val spoken = mutableListOf<String>()
    val lines = mutableListOf<BreakdownLine>()
    val bal = balance
    val avail = available
    when {
        bal != null -> {
            lines += BreakdownLine("Balance", bal.format(), BreakdownLineKind.Balance)
            spoken += "Balance ${bal.format()}"
            // The row shows the balance; Free to spend starts from "available": show the difference so the lines add up.
            val pending = if (avail != null) bal - avail else Money.ZERO
            if (pending.cents > 0) {
                lines += BreakdownLine("Pending", "(${pending.format()})", BreakdownLineKind.Subtraction)
                spoken += "pending ${pending.format()}"
            } else if (pending.cents < 0) {
                lines += BreakdownLine("Bank adjustment", "+${pending.abs.format()}", BreakdownLineKind.Adjustment)
                spoken += "bank adjustment plus ${pending.abs.format()}"
            }
        }
        avail != null -> {
            lines += BreakdownLine("Available (balance not reported)", avail.format(), BreakdownLineKind.Balance)
            spoken += "Available ${avail.format()}"
        }
    }
    goalLines.forEach { (name, saved) ->
        lines += BreakdownLine(name, "(${saved.format()})", BreakdownLineKind.Subtraction)
        spoken += "$name ${saved.format()} set aside"
    }
    val free = freeToSpend(setAside)
    val over = free?.isNegative == true
    spoken += "free to spend " + (free?.formatSigned() ?: "not reported yet")
    if (over) spoken += overSetAsideText(free!!)
    return SetAsideBreakdown(
        lines = lines,
        freeText = free?.formatSigned() ?: "Not reported yet",
        free = free,
        over = over,
        overText = if (over) overSetAsideText(free!!) else null,
        accessibilityText = spoken.joinToString(", "),
    )
}
