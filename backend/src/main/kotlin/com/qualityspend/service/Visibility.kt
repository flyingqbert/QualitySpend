package com.qualityspend.service

/**
 * The one place "Show in QualitySpend" is enforced: transactions on accounts the user hasn't hidden.
 * Use it in place of the `transactions` table wherever a read feeds what the user sees or what
 * gets counted (list, review queue, Overview, budgets, rule "apply to past"), e.g.
 * `FROM $VISIBLE_TRANSACTIONS t`. Hidden accounts keep syncing into `transactions` itself, so
 * turning one back on brings its history straight back.
 *
 * A subquery rather than a SQL view so it always carries every current column of `transactions`.
 */
internal const val VISIBLE_TRANSACTIONS =
    "(SELECT vt.* FROM transactions vt JOIN accounts va ON va.id = vt.account_id WHERE NOT va.hidden)"

/**
 * What Overview and budgets count: visible transactions on accounts with "Count in Overview & budgets"
 * on. Accounts with it off stay in Transactions (list, search, review) through [VISIBLE_TRANSACTIONS].
 */
internal const val OVERVIEW_TRANSACTIONS =
    "(SELECT ot.* FROM transactions ot JOIN accounts oa ON oa.id = ot.account_id WHERE NOT oa.hidden AND oa.in_overview)"

/**
 * "Uncategorized" as a WHERE condition on a transaction aliased `t`: no category, not excluded, not split.
 * Matches the shared `Transaction.isUncategorized`.
 */
internal const val IS_UNCATEGORIZED =
    "t.category_id IS NULL AND NOT t.excluded AND NOT EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id)"
