package com.qualityspend.shared.model

/**
 * Balance alerts' amounts (design/balance-alerts/custom-amounts.md §0, §2.2, §3.3): the defaults, the allowed range
 * (the V34/V35 CHECKs; a backend test checks they agree), who gets which alert, and the PATCH and field errors.
 */
object BalanceAlertLevels {
    /** $0.01 to $1,000,000: what the server accepts for either alert's amount. */
    const val MIN_CENTS = 1L
    const val MAX_CENTS = 100_000_000L

    /** E6 Low balance: what the switch pre-fills when it's turned on ($500). Every account starts off. */
    const val LOW_DEFAULT_CENTS = 50_000L

    /** Both alerts re-arm a tenth of the amount past it, at least this much ($500 re-arms at $550, $100 at $125). */
    const val REARM_MIN_CENTS = 2_500L

    /** Plaid depository subtypes that get the Low balance alert (CDs, HSAs and 529s never do). */
    val lowBalanceSubtypes: Set<String> = setOf("checking", "savings", "money market", "cash management")

    fun amountAllowed(cents: Long): Boolean = cents in MIN_CENTS..MAX_CENTS

    /**
     * Cards, and credit lines (a HELOC: Plaid's `loan` with a limit) can have a near-limit alert. [effectiveLimitCents]
     * is the typed-in limit, else the bank's.
     */
    fun canHaveCreditAlert(type: String, effectiveLimitCents: Long?): Boolean =
        type == "credit" || (type == "loan" && effectiveLimitCents != null)

    /** Checking, savings, money market and cash management accounts can have a low balance alert. */
    fun canHaveLowBalanceAlert(type: String, subtype: String?): Boolean =
        type == "depository" && subtype?.lowercase() in lowBalanceSubtypes

    /**
     * A card's near-limit default: 10% of [limitCents], rounded half up to the nearest $10, at least $10 and always less
     * than the limit ($5,000 → $500, $7,350 → $740, $250 → $30). Limits of $10 or less: 10% in cents, at least 1¢ ($10 →
     * $1). Null when no amount fits (a limit of 1¢ or less). Capped at [MAX_CENTS].
     */
    fun defaultLeftCents(limitCents: Long): Long? {
        if (limitCents <= 1) return null
        val tens = maxOf((limitCents + 5_000) / 10_000 * 1_000, 1_000)
        val amount = if (tens < limitCents) tens else maxOf((limitCents + 5) / 10, 1)
        return minOf(amount, MAX_CENTS).takeIf { it < limitCents }
    }

    /** The account's amount is at or over its effective limit: the alert is Paused (kept, not measured; §2.2). */
    fun isPaused(amountCents: Long, effectiveLimitCents: Long?): Boolean =
        effectiveLimitCents != null && effectiveLimitCents > 0 && amountCents >= effectiveLimitCents

    /**
     * `PATCH /v1/accounts/{id}`'s messages and the sheet's field errors (§3.3, §5.2): the apps show the server's as
     * `AppError.message`, and the field shows the same words before anything is sent.
     */
    object Errors {
        const val BOTH = "Send an amount or clear it, not both."
        const val AMOUNT = "Enter an amount from $0.01 to $1,000,000."
        const val EMPTY = "Enter an amount, or turn the alert off."
        const val NOT_A_NUMBER = "Enter an amount like 500 or 500.50."
        const val NO_LIMIT = "Add a credit limit first."
        const val NOT_CREDIT = "Only cards and credit lines have this alert."
        const val NOT_DEPOSITORY = "Only checking and savings have this alert."

        /** "Enter an amount less than the $5,000.00 limit." */
        fun belowLimit(limitCents: Long): String = "Enter an amount less than the ${Money(limitCents).format()} limit."
    }
}

/**
 * What the alert amount field's text means (§3.3), `Money.parse` rules: `$` and commas allowed, up to 2 decimals, cents
 * kept (`300.50` is 30,050¢). [limitCents]: a card's effective limit (the amount must be less than it); null for
 * Low balance.
 */
object BalanceAlertInput {
    sealed interface Result {
        data class Ok(val cents: Long) : Result
        data class Error(val message: String) : Result
    }

    fun parse(text: String, limitCents: Long?): Result {
        if (text.isBlank()) return Result.Error(BalanceAlertLevels.Errors.EMPTY)
        val cents = Money.parse(text)?.cents ?: return Result.Error(BalanceAlertLevels.Errors.NOT_A_NUMBER)
        if (!BalanceAlertLevels.amountAllowed(cents)) return Result.Error(BalanceAlertLevels.Errors.AMOUNT)
        if (limitCents != null && cents >= limitCents) return Result.Error(BalanceAlertLevels.Errors.belowLimit(limitCents))
        return Result.Ok(cents)
    }

    /** The amount as the field shows it: "500", "300.50" (no grouping, whole dollars drop ".00"). */
    fun text(cents: Long): String = Money(cents).toPlainString().removeSuffix(".00")
}

/**
 * Balance alert math (§2.1), integer cents only: the server decides episodes with it, and [com.qualityspend
 * .shared.display.balanceDisplay] uses the same [creditLeftCents] and [spendableCents], so the alert and the row can't
 * disagree.
 */
object BalanceAlertMath {
    /** The limit to measure against: the typed-in one, else the bank's. */
    fun effectiveLimitCents(plaidLimitCents: Long?, manualLimitCents: Long?): Long? = manualLimitCents ?: plaidLimitCents

    /**
     * What's left on a card or credit line, or null when it can't be told (no balance, or no limit and no reported
     * available). A typed-in limit wins: `manual − current`. Else Plaid's `available` when reported (BCU sends
     * `available = 0` with no limit: that's "not reported", not $0 left), else `limit − current`.
     */
    fun creditLeftCents(currentCents: Long?, availableCents: Long?, plaidLimitCents: Long?, manualLimitCents: Long?): Long? {
        val current = currentCents ?: return null
        if (manualLimitCents != null) return manualLimitCents - current
        val reported = availableCents?.takeUnless { it == 0L && plaidLimitCents == null }
        return reported ?: plaidLimitCents?.let { it - current }
    }

    /** `max(0, limit − left)`: an overpaid card or `available` above the limit uses 0. Null without a limit > 0 or a left. */
    fun creditUsedCents(currentCents: Long?, availableCents: Long?, plaidLimitCents: Long?, manualLimitCents: Long?): Long? {
        val limit = effectiveLimitCents(plaidLimitCents, manualLimitCents)?.takeIf { it > 0 } ?: return null
        val left = creditLeftCents(currentCents, availableCents, plaidLimitCents, manualLimitCents) ?: return null
        return maxOf(0L, limit - left)
    }

    /** At or under the amount left: `left ≤ amount`. */
    fun creditPast(leftCents: Long, amountCents: Long): Boolean = leftCents <= amountCents

    /**
     * Where a near-limit episode ends: the amount plus a tenth of it (at least [BalanceAlertLevels.REARM_MIN_CENTS]),
     * capped at the limit, so paying the card off always ends one ($500 → $550; $9 on a $10 line → $10).
     */
    fun creditRearmCents(amountCents: Long, limitCents: Long): Long = minOf(lowRearmCents(amountCents), limitCents)

    fun creditRearmed(leftCents: Long, amountCents: Long, limitCents: Long): Boolean = leftCents >= creditRearmCents(amountCents, limitCents)

    /** Nothing left (the "is at its limit" wording at send time). */
    fun creditAtLimit(leftCents: Long): Boolean = leftCents <= 0

    /**
     * What the bank says can be spent from a checking or savings account: `available` when reported, else the balance.
     * Null for anything that isn't `depository`. (The server's `spendableCents`; Free to spend starts from it.)
     */
    fun spendableCents(type: String, currentCents: Long?, availableCents: Long?): Long? =
        if (type == "depository") availableCents ?: currentCents else null

    /** Below the amount. */
    fun lowPast(spendableCents: Long, levelCents: Long): Boolean = spendableCents < levelCents

    /** Where a low balance episode ends: the amount plus a tenth of it, at least [BalanceAlertLevels.REARM_MIN_CENTS]. */
    fun lowRearmCents(levelCents: Long): Long = levelCents + maxOf(levelCents / 10, BalanceAlertLevels.REARM_MIN_CENTS)

    fun lowRearmed(spendableCents: Long, levelCents: Long): Boolean = spendableCents >= lowRearmCents(levelCents)

    /** One account's balances and amounts, as the server reads them for an evaluation. */
    data class Inputs(
        val type: String,
        val subtype: String?,
        val currentCents: Long?,
        val availableCents: Long?,
        val plaidLimitCents: Long?,
        val manualLimitCents: Long?,
        val creditAlertLeftCents: Long?,
        val lowBalanceCents: Long?,
    ) {
        val effectiveLimitCents: Long? get() = effectiveLimitCents(plaidLimitCents, manualLimitCents)
    }

    /** Where one account stands against one amount: [past] it, or [rearmed] (far enough back to end an episode). */
    data class Reading(val past: Boolean, val rearmed: Boolean)

    /**
     * E5, or null when it can't be measured (not a card or credit line, no balance, no limit, limit ≤ 0, Paused: the
     * amount isn't less than the limit) or it's off.
     */
    fun credit(i: Inputs): Reading? {
        val amount = i.creditAlertLeftCents ?: return null
        if (!BalanceAlertLevels.canHaveCreditAlert(i.type, i.effectiveLimitCents)) return null
        val limit = i.effectiveLimitCents?.takeIf { it > 0 } ?: return null
        if (amount >= limit) return null
        val left = creditLeftCents(i.currentCents, i.availableCents, i.plaidLimitCents, i.manualLimitCents) ?: return null
        return Reading(creditPast(left, amount), creditRearmed(left, amount, limit))
    }

    /** E6, or null when it can't be measured (not checking or savings, no balance) or it's off. */
    fun low(i: Inputs): Reading? {
        val level = i.lowBalanceCents ?: return null
        if (!BalanceAlertLevels.canHaveLowBalanceAlert(i.type, i.subtype)) return null
        val spendable = spendableCents(i.type, i.currentCents, i.availableCents) ?: return null
        return Reading(lowPast(spendable, level), lowRearmed(spendable, level))
    }
}
