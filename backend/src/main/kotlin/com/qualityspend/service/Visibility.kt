package com.qualityspend.service

/**
 * The one place "Show in QualitySpend" is enforced: transactions on accounts that are shown.
 * Use it in place of the `transactions` table wherever a read feeds what the user sees or what
 * gets counted (list, review queue, Overview, budgets, rule "apply to past"), e.g.
 * `FROM $VISIBLE_TRANSACTIONS t`. Hidden accounts keep syncing into `transactions` itself, so
 * turning one back on brings its history straight back.
 *
 * A subquery rather than a SQL view so it always carries every current column of `transactions`.
 */
internal const val VISIBLE_TRANSACTIONS =
    "(SELECT vt.* FROM transactions vt JOIN accounts va ON va.id = vt.account_id WHERE va.shown)"

/**
 * What Overview and budgets count: visible transactions on accounts with "Count in Overview & budgets"
 * on (spending totals go one step further: [SPENDING_TRANSACTIONS]). Accounts with it off stay in Transactions (list, search, review) through [VISIBLE_TRANSACTIONS].
 */
internal const val OVERVIEW_TRANSACTIONS =
    "(SELECT ot.* FROM transactions ot JOIN accounts oa ON oa.id = ot.account_id WHERE oa.shown AND oa.in_overview)"

/**
 * What budgets and spending totals count (budget lines, Overview's spent and uncategorized totals):
 * [OVERVIEW_TRANSACTIONS] minus purchases paid from savings (a `paid` savings entry that isn't removed).
 * Those are left out in full, even when they cost more than the goal had saved (Matt's call: the money was
 * set aside for them). They stay in Transactions, search and the review queue. Every budget or spending
 * read uses this, so "Paid from savings" is decided here and nowhere else.
 */
internal const val SPENDING_TRANSACTIONS =
    "(SELECT st.* FROM $OVERVIEW_TRANSACTIONS st WHERE NOT EXISTS " +
        "(SELECT 1 FROM savings_entries spe WHERE spe.transaction_id = st.id AND spe.kind = 'paid' AND spe.removed_at IS NULL))"

/**
 * "Uncategorized" as a WHERE condition on a transaction aliased `t`: no category, not excluded, not split.
 * Matches the shared `Transaction.isUncategorized`.
 */
internal const val IS_UNCATEGORIZED =
    "t.category_id IS NULL AND NOT t.excluded AND NOT EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id)"

/**
 * Plaid investment subtypes that are retirement accounts, lower-cased, with the label the apps show
 * ("401(k) ••3318"; Plaid's own account names run long). Offered first (design/retirement-balances/plan.md §2.1).
 * HSAs, 529s, taxable brokerage, annuities, insurance and non-US accounts are never offered: adding one is a line here.
 */
internal val RETIREMENT_SUBTYPES: Map<String, String> = linkedMapOf(
    "401a" to "401(a)",
    "401k" to "401(k)",
    "403b" to "403(b)",
    "457b" to "457(b)",
    "roth 401k" to "Roth 401(k)",
    "thrift savings plan" to "TSP",
    "profit sharing plan" to "Profit sharing",
    "ira" to "IRA",
    "roth" to "Roth IRA",
    "sep ira" to "SEP IRA",
    "simple ira" to "SIMPLE IRA",
    "sarsep" to "SARSEP",
    "keogh" to "Keogh",
    "pension" to "Pension",
    "retirement" to "Retirement",
)

/**
 * Investment subtypes that aren't marked as retirement but often are (recordkeepers send a 401(k) as `other` or with
 * no subtype): offered second, under "Not marked as retirement", labeled "Investment". A null subtype counts too.
 */
internal val UNMARKED_RETIREMENT_SUBTYPES: Set<String> = setOf("other", "non-taxable brokerage account")

private const val UNMARKED_LABEL = "Investment"

/** Plaid types an eligible account can have: `investment`, or the legacy `brokerage`. */
private val RETIREMENT_TYPES = listOf("investment", "brokerage")

/** The label for an eligible account's [subtype] ("401(k)", "Investment"), or null when it can't count toward retirement. */
internal fun retirementAccountLabel(type: String?, subtype: String?): String? {
    if (type?.lowercase() !in RETIREMENT_TYPES) return null
    val s = subtype?.lowercase() ?: return UNMARKED_LABEL
    return RETIREMENT_SUBTYPES[s] ?: UNMARKED_LABEL.takeIf { s in UNMARKED_RETIREMENT_SUBTYPES }
}

/** True for an eligible account offered under "Not marked as retirement". */
internal fun retirementAccountUnmarked(subtype: String?): Boolean = subtype == null || subtype.lowercase() !in RETIREMENT_SUBTYPES

/** "401(k) ••3318", or just the label without a mask. */
internal fun retirementAccountTitle(label: String, mask: String?): String = if (mask.isNullOrBlank()) label else "$label ••$mask"

private fun sqlList(values: Collection<String>) = values.joinToString(", ") { "'" + it.replace("'", "''") + "'" }

/** The eligibility rule [retirementAccountLabel] applies, as a WHERE condition on an `accounts` row aliased [alias] (shown or not). */
internal fun retirementEligible(alias: String): String =
    "(lower($alias.type) IN (${sqlList(RETIREMENT_TYPES)}) AND ($alias.subtype IS NULL OR lower($alias.subtype) IN " +
        "(${sqlList(RETIREMENT_SUBTYPES.keys + UNMARKED_RETIREMENT_SUBTYPES)})))"

/**
 * The accounts that can count toward a retirement person's balance: shown, of an eligible type and subtype. Every
 * link write and `eligibleAccounts` reads through this; a linked account hidden since then shows only as its person's
 * `paused` reason. Use it like the transaction views: `FROM $RETIREMENT_ACCOUNTS a`.
 */
internal val RETIREMENT_ACCOUNTS: String = "(SELECT ra.* FROM accounts ra WHERE ${accountShown("ra")} AND ${retirementEligible("ra")})"

/**
 * "Show in QualitySpend" as a condition on an `accounts` row aliased [alias]. Retirement reads use it rather than
 * spelling out the column: [RETIREMENT_ACCOUNTS] filters on it, and a linked account's `paused` reason (hidden) reads it
 * as a column (`${accountShown("a")} AS shown`), since a hidden link still counts at its last balance.
 */
internal fun accountShown(alias: String): String = "$alias.shown"

/**
 * Balance alerts (design/balance-alerts/plan.md §2.1) look only at accounts that are shown, still listed by Plaid, on a
 * connected bank, and in USD (a null currency counts as USD): a condition on an `accounts` row aliased [account]
 * joined to its `plaid_items` row aliased [item]. "Count in Overview" doesn't matter (a card left out of budget totals
 * can still max out). The episode writer reads it as a column (`… AS alert_eligible`), so a hidden account keeps its
 * episode as it is; the send-time re-check drops a row whose account fails it.
 */
internal fun balanceAlertEligible(account: String, item: String): String =
    "(${accountShown(account)} AND $account.missing_since IS NULL AND $item.status = '${ItemStatus.Connected.db}' " +
        "AND ($account.iso_currency_code IS NULL OR upper($account.iso_currency_code) = 'USD'))"
