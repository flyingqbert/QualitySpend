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
