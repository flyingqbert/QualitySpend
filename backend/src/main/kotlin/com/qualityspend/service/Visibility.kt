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
