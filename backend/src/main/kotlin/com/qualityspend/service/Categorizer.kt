package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.shared.api.ApplyRuleResult
import java.util.UUID

/**
 * Decides a transaction's category, in this order:
 *  1. a category picked by hand (never overwritten — callers skip manual transactions),
 *  2. the first matching rule,
 *  3. Plaid's category mapped onto a starter category,
 *  4. otherwise Uncategorized.
 */
class Categorizer {

    data class Decision(
        val categoryId: UUID?,
        /** plaid | rule | none */
        val source: String,
        val ruleId: UUID?,
        val labelIds: List<UUID>,
    )

    fun decide(rules: List<Rule>, facts: RuleFacts, starterIds: Map<String, UUID>): Decision {
        val rule = RuleEngine.firstMatch(rules, facts)
        if (rule?.categoryId != null) return Decision(rule.categoryId, "rule", rule.id, rule.labelIds)

        val mapped = when (val m = StarterCategories.map(facts.plaidPrimary, facts.plaidDetailed)) {
            is StarterCategories.Mapping.Starter -> starterIds[m.key]
            else -> null
        }
        // A label-only rule still adds its labels; the category then comes from Plaid.
        return Decision(mapped, if (mapped != null) "plaid" else "none", rule?.id, rule?.labelIds.orEmpty())
    }

    /** Starter-category key → id, for categories that still exist and aren't archived. */
    fun starterIds(tx: Tx, userId: UUID): Map<String, UUID> =
        tx.query(
            "SELECT default_key, id FROM categories WHERE user_id = ? AND default_key IS NOT NULL AND NOT archived",
            userId,
        ) { it.getString("default_key") to it.uuid("id") }.toMap()

    private data class Row(val id: UUID, val facts: RuleFacts, val categoryId: UUID?, val source: String, val ruleId: UUID?, val needsReview: Boolean)

    /**
     * Forgets a hand-picked category on one transaction and decides again from rules and Plaid's
     * category ("Undo" after categorizing). Labels are left alone.
     */
    fun recategorizeOne(tx: Tx, userId: UUID, transactionId: UUID) {
        val row = rows(tx, userId, "t.id = ?", transactionId).singleOrNull() ?: return
        val d = decide(tx.loadRules(userId), row.facts, starterIds(tx, userId))
        tx.update(
            "UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?, updated_at = now() WHERE id = ?",
            d.categoryId, d.source, d.ruleId, row.id,
        )
    }

    private fun rows(tx: Tx, userId: UUID, where: String, vararg params: Any?, visibleOnly: Boolean = false): List<Row> =
        tx.query(
            """SELECT t.id, t.merchant, t.amount_cents, t.plaid_category_primary, t.plaid_category_detailed,
                      t.category_id, t.category_source, t.rule_id, t.needs_review, a.name AS account_name, a.mask
               FROM ${if (visibleOnly) VISIBLE_TRANSACTIONS else "transactions"} t JOIN accounts a ON a.id = t.account_id
               WHERE t.user_id = ? AND $where""",
            userId, *params,
        ) {
            Row(
                id = it.uuid("id"),
                facts = RuleFacts(
                    merchant = it.getString("merchant"),
                    amountCents = it.getLong("amount_cents"),
                    accountName = it.getString("account_name"),
                    accountMask = it.getString("mask"),
                    plaidPrimary = it.getString("plaid_category_primary"),
                    plaidDetailed = it.getString("plaid_category_detailed"),
                ),
                categoryId = it.uuidOrNull("category_id"),
                source = it.getString("category_source"),
                ruleId = it.uuidOrNull("rule_id"),
                needsReview = it.getBoolean("needs_review"),
            )
        }

    /**
     * Re-runs categorization over every transaction not categorized by hand (hidden accounts are left alone).
     * A transaction a rule files is trusted, so it leaves Needs review. [matched] counts rows filed or
     * labeled by [onlyRuleId], or by any rule when it's null ("Run all rules").
     */
    fun recategorizeAll(tx: Tx, userId: UUID, onlyRuleId: UUID? = null): ApplyRuleResult {
        val rules = tx.loadRules(userId)
        val starters = starterIds(tx, userId)
        val rows = rows(tx, userId, "t.category_source <> 'manual'", visibleOnly = true)

        var matched = 0
        var updated = 0
        for (row in rows) {
            val d = decide(rules, row.facts, starters)
            if (if (onlyRuleId != null) d.ruleId == onlyRuleId else d.ruleId != null) matched++
            var changed = false
            if (d.source == "rule" && row.needsReview) {
                tx.update("UPDATE transactions SET needs_review = false, reviewed_at = now(), updated_at = now() WHERE id = ?", row.id)
                changed = true
            }
            if (d.categoryId != row.categoryId || d.source != row.source || d.ruleId != row.ruleId) {
                tx.update(
                    "UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?, updated_at = now() WHERE id = ?",
                    d.categoryId, d.source, d.ruleId, row.id,
                )
                changed = true
            }
            d.labelIds.forEach { labelId ->
                if (tx.update(
                        "INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                        row.id, labelId,
                    ) > 0
                ) changed = true
            }
            if (changed) updated++
        }
        return ApplyRuleResult(matched = matched, updated = updated)
    }
}
