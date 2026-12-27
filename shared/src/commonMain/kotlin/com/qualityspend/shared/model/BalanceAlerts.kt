package com.qualityspend.shared.model

/**
 * Balance alerts' levels (design/balance-alerts/plan.md §0, §3.2, §8): the only home of the choice lists, the
 * defaults, the allowed ranges (the V34 CHECKs; a backend test checks they agree) and the PATCH error messages.
 */
object BalanceAlertLevels {
    /** E5 Near credit limit: every credit card starts at this percent (HELOCs start Off). */
    const val CREDIT_DEFAULT = 90

    /** The level list, Off (null) first. */
    val creditChoices: List<Int?> = listOf(null, 50, 75, 80, 90, 95)

    /** Every percent the server accepts (a level saved elsewhere may be any of these). */
    val creditRange: IntProgression = 50..95 step 5

    /** E5 re-arms this many points under the level (90% re-arms under 85%). */
    const val CREDIT_REARM_POINTS = 5

    /** E6 Low balance: the level list in cents, Off (null) first. Every account starts Off. */
    val lowChoices: List<Long?> = listOf(null, 5_000L, 10_000L, 25_000L, 50_000L, 100_000L, 250_000L)

    /** $0.01 to $1,000,000: what the server accepts. */
    const val LOW_MIN_CENTS = 1L
    const val LOW_MAX_CENTS = 100_000_000L

    /** E6 re-arms at the level plus a tenth of it, at least this much ($500 re-arms at $550, $50 at $75). */
    const val LOW_REARM_MIN_CENTS = 2_500L

    /** Plaid depository subtypes that get the Low balance row (CDs, HSAs and 529s never do). */
    val lowBalanceSubtypes: Set<String> = setOf("checking", "savings", "money market", "cash management")

    fun creditAllowed(percent: Int): Boolean = percent in creditRange
    fun lowAllowed(cents: Long): Boolean = cents in LOW_MIN_CENTS..LOW_MAX_CENTS

    /**
     * Cards, and credit lines (a HELOC: Plaid's `loan` with a limit) can have a near-limit alert. [effectiveLimitCents]
     * is the typed-in limit, else the bank's.
     */
    fun canHaveCreditAlert(type: String, effectiveLimitCents: Long?): Boolean =
        type == "credit" || (type == "loan" && effectiveLimitCents != null)

    /** Checking, savings, money market and cash management accounts can have a low balance alert. */
    fun canHaveLowBalanceAlert(type: String, subtype: String?): Boolean =
        type == "depository" && subtype?.lowercase() in lowBalanceSubtypes

    /** The level a newly linked account starts with. */
    fun defaultCreditPercent(type: String): Int? = if (type == "credit") CREDIT_DEFAULT else null

    /** `PATCH /v1/accounts/{id}`'s messages (plan §8): the apps show them as `AppError.message`. */
    object Errors {
        const val BOTH = "Send a level or clear it, not both."
        const val PERCENT = "Pick 50 to 95%, in steps of 5."
        const val AMOUNT = "Pick an amount from $0.01 to $1,000,000."
        const val NOT_CREDIT = "Only cards and credit lines have this alert."
        const val NOT_DEPOSITORY = "Only checking and savings have this alert."
    }
}

/**
 * Balance alert math (plan §2.1), integer cents only: the server decides episodes with it, and [com.qualityspend
 * .shared.display.balanceDisplay] uses the same [creditLeftCents] and [spendableCents], so the alert and the row can't
 * disagree. Nothing here is a float; "past 90%" is `used × 100 ≥ 90 × limit`, so 89.99% is not 90.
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

    /** At or past [percent] of [limitCents]. */
    fun creditPast(usedCents: Long, limitCents: Long, percent: Int): Boolean = usedCents * 100 >= percent.toLong() * limitCents

    /** Back under the re-arm line ([BalanceAlertLevels.CREDIT_REARM_POINTS] under the level): the episode can end. */
    fun creditRearmed(usedCents: Long, limitCents: Long, percent: Int): Boolean =
        usedCents * 100 < (percent - BalanceAlertLevels.CREDIT_REARM_POINTS).toLong() * limitCents

    /** At or past the whole limit (the "is at its limit" wording at send time). */
    fun creditAtLimit(usedCents: Long, limitCents: Long): Boolean = usedCents >= limitCents

    /**
     * What the bank says can be spent from a checking or savings account: `available` when reported, else the balance.
     * Null for anything that isn't `depository`. (The server's `spendableCents`; Free to spend starts from it.)
     */
    fun spendableCents(type: String, currentCents: Long?, availableCents: Long?): Long? =
        if (type == "depository") availableCents ?: currentCents else null

    /** Below the level. */
    fun lowPast(spendableCents: Long, levelCents: Long): Boolean = spendableCents < levelCents

    /** Where a low balance episode ends: the level plus a tenth of it, at least [BalanceAlertLevels.LOW_REARM_MIN_CENTS]. */
    fun lowRearmCents(levelCents: Long): Long = levelCents + maxOf(levelCents / 10, BalanceAlertLevels.LOW_REARM_MIN_CENTS)

    fun lowRearmed(spendableCents: Long, levelCents: Long): Boolean = spendableCents >= lowRearmCents(levelCents)

    /** One account's balances and levels, as the server reads them for an evaluation. */
    data class Inputs(
        val type: String,
        val subtype: String?,
        val currentCents: Long?,
        val availableCents: Long?,
        val plaidLimitCents: Long?,
        val manualLimitCents: Long?,
        val creditAlertPercent: Int?,
        val lowBalanceCents: Long?,
    ) {
        val effectiveLimitCents: Long? get() = effectiveLimitCents(plaidLimitCents, manualLimitCents)
    }

    /** Where one account stands against one level: [past] it, or [rearmed] (far enough back to end an episode). */
    data class Reading(val past: Boolean, val rearmed: Boolean)

    /** E5, or null when it can't be measured (not a card or credit line, no balance, no limit, limit ≤ 0) or it's Off. */
    fun credit(i: Inputs): Reading? {
        val percent = i.creditAlertPercent ?: return null
        if (!BalanceAlertLevels.canHaveCreditAlert(i.type, i.effectiveLimitCents)) return null
        val limit = i.effectiveLimitCents?.takeIf { it > 0 } ?: return null
        val used = creditUsedCents(i.currentCents, i.availableCents, i.plaidLimitCents, i.manualLimitCents) ?: return null
        return Reading(creditPast(used, limit, percent), creditRearmed(used, limit, percent))
    }

    /** E6, or null when it can't be measured (not checking or savings, no balance) or it's Off. */
    fun low(i: Inputs): Reading? {
        val level = i.lowBalanceCents ?: return null
        if (!BalanceAlertLevels.canHaveLowBalanceAlert(i.type, i.subtype)) return null
        val spendable = spendableCents(i.type, i.currentCents, i.availableCents) ?: return null
        return Reading(lowPast(spendable, level), lowRearmed(spendable, level))
    }
}
