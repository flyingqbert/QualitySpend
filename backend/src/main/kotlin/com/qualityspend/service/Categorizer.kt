package com.qualityspend.service

import com.qualityspend.shared.model.CategorySource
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
        /** Plaid, Rule or None: never Manual (a hand-picked category isn't re-decided). */
        val source: CategorySource,
        val ruleId: UUID?,
        val labelIds: List<UUID>,
    )

    fun decide(rules: List<Rule>, facts: RuleFacts, starterIds: Map<String, UUID>): Decision {
        val rule = RuleEngine.firstMatch(rules, facts)
        if (rule?.categoryId != null) return Decision(rule.categoryId, CategorySource.Rule, rule.id, rule.labelIds)

        val mapped = when (val m = StarterCategories.map(facts.plaidPrimary, facts.plaidDetailed)) {
            is StarterCategories.Mapping.Starter -> starterIds[m.key]
            else -> null
        }
        // A label-only rule still adds its labels; the category then comes from Plaid.
        return Decision(mapped, if (mapped != null) CategorySource.Plaid else CategorySource.None, rule?.id, rule?.labelIds.orEmpty())
    }

    /** Starter-category key → id, for categories that still exist and aren't archived. */
    fun starterIds(tx: Tx, userId: UUID): Map<String, UUID> =
        tx.query(
            "SELECT default_key, id FROM categories WHERE user_id = ? AND default_key IS NOT NULL AND NOT archived",
            userId,
        ) { it.getString("default_key") to it.uuid("id") }.toMap()

    /** Stores a [decide] result on a transaction (never called for hand-picked categories). */
    private fun Tx.setAutoCategory(transactionId: UUID, d: Decision) {
        update(
            "UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?, updated_at = now() WHERE id = ?",
            d.categoryId, d.source.wire, d.ruleId, transactionId,
        )
    }

    private data class Row(val id: UUID, val facts: RuleFacts, val categoryId: UUID?, val source: CategorySource, val ruleId: UUID?, val needsReview: Boolean)

    /**
     * Forgets a hand-picked category on one transaction and decides again from rules and Plaid's
     * category ("Undo" after categorizing). Labels are left alone.
     */
    fun recategorizeOne(tx: Tx, userId: UUID, transactionId: UUID) {
        val row = rows(tx, userId, "t.id = ?", transactionId).singleOrNull() ?: return
        tx.setAutoCategory(row.id, decide(tx.loadRules(userId), row.facts, starterIds(tx, userId)))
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
                source = CategorySource.parse(it.getString("category_source")),
                ruleId = it.uuidOrNull("rule_id"),
                needsReview = it.getBoolean("needs_review"),
            )
        }

    /**
     * Re-runs categorization over every transaction not categorized by hand (hidden accounts are left alone).
     * A transaction a rule files is trusted, so it leaves Needs review. [matched] counts rows filed or
     * labeled by [onlyRuleId], or by any rule when it's null ("Run all rules"). [touched] collects the category-months
     * whose spending a new category moved between (for the E1 notification evaluator).
     */
    fun recategorizeAll(tx: Tx, userId: UUID, onlyRuleId: UUID? = null, touched: MutableSet<SpendingKey>? = null): ApplyRuleResult {
        val rules = tx.loadRules(userId)
        val starters = starterIds(tx, userId)
        val rows = rows(tx, userId, "t.category_source <> '${CategorySource.Manual.wire}'", visibleOnly = true)

        // Decide everything in memory, then write in a few set-based statements instead of one per row.
        var matched = 0
        val clearReview = mutableListOf<UUID>()
        val recategorize = mutableListOf<Pair<UUID, Decision>>()
        val labelPairs = mutableListOf<Pair<UUID, UUID>>()
        val changed = HashSet<UUID>()
        for (row in rows) {
            val d = decide(rules, row.facts, starters)
            if (if (onlyRuleId != null) d.ruleId == onlyRuleId else d.ruleId != null) matched++
            if (d.source == CategorySource.Rule && row.needsReview) {
                clearReview += row.id
                changed += row.id
            }
            if (d.categoryId != row.categoryId || d.source != row.source || d.ruleId != row.ruleId) {
                recategorize += row.id to d
                changed += row.id
            }
            d.labelIds.forEach { labelId -> labelPairs += row.id to labelId }
        }
        if (clearReview.isNotEmpty()) {
            tx.update(
                "UPDATE transactions SET needs_review = false, reviewed_at = now(), updated_at = now() WHERE id = ANY(?)",
                tx.uuids(clearReview),
            )
        }
        val before = rows.associate { it.id to it.categoryId }
        val moved = recategorize.filter { (id, d) -> before[id] != d.categoryId }.map { it.first }
        touched?.addAll(tx.spendingKeys(moved))
        tx.batch(
            "UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?, updated_at = now() WHERE id = ?",
            recategorize.map { (id, d) -> listOf(d.categoryId, d.source.wire, d.ruleId, id) },
        )
        touched?.addAll(tx.spendingKeys(moved))
        changed += tx.addTransactionLabels(labelPairs)
        val updated = changed.size
        return ApplyRuleResult(matched = matched, updated = updated)
    }
}
