package com.qualityspend.service

import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.RuleField
import com.qualityspend.badRequest
import java.math.BigDecimal
import java.util.UUID

/** A rule as the engine sees it. Rules run top to bottom; the first enabled match wins. */
data class Rule(
    val id: UUID,
    val field: String,
    val op: String,
    val value: String,
    val categoryId: UUID?,
    val labelIds: List<UUID>,
    val position: Int,
    val enabled: Boolean,
)

/** The facts about a transaction that rules can match on. */
data class RuleFacts(
    val merchant: String,
    val amountCents: Long,
    val accountName: String,
    val accountMask: String?,
    val plaidPrimary: String?,
    val plaidDetailed: String?,
)

object RuleEngine {
    private const val MAX_VALUE_LENGTH = 200
    private val textOps = setOf(RuleOp.Contains, RuleOp.Is, RuleOp.StartsWith)
    private val amountOps = setOf(RuleOp.Is, RuleOp.GreaterThan, RuleOp.LessThan)

    /** Throws a 400 if the rule can't be evaluated. Returns the value normalized for storage. */
    fun validate(field: String, op: String, value: String): String {
        val f = RuleField.parseOrNull(field) ?: throw badRequest("field must be one of ${RuleField.entries.map { it.wire }}")
        val o = RuleOp.parseOrNull(op)
        val trimmed = value.trim()
        if (trimmed.isEmpty()) throw badRequest("value is required")
        if (trimmed.length > MAX_VALUE_LENGTH) throw badRequest("value must be at most $MAX_VALUE_LENGTH characters")
        return if (f == RuleField.Amount) {
            if (o !in amountOps) throw badRequest("amount rules use is, gt or lt")
            dollarsToCents(trimmed) ?: throw badRequest("amount value must be a dollar amount like 50.00")
            trimmed
        } else {
            if (o !in textOps) throw badRequest("$field rules use contains, is or starts_with")
            trimmed
        }
    }

    fun firstMatch(rules: List<Rule>, facts: RuleFacts): Rule? =
        rules.asSequence().filter { it.enabled }.sortedBy { it.position }.firstOrNull { matches(it, facts) }

    fun matches(rule: Rule, f: RuleFacts): Boolean {
        val op = RuleOp.parseOrNull(rule.op) ?: return false
        return when (RuleField.parseOrNull(rule.field)) {
            RuleField.Merchant -> text(op, rule.value, listOf(f.merchant))
            RuleField.Account -> text(op, rule.value, listOfNotNull(f.accountName, f.accountMask))
            RuleField.PlaidCategory -> text(op, rule.value, listOfNotNull(f.plaidPrimary, f.plaidDetailed))
            RuleField.Amount -> {
                val target = dollarsToCents(rule.value)
                target != null && when (op) {
                    RuleOp.Is -> f.amountCents == target
                    RuleOp.GreaterThan -> f.amountCents > target
                    RuleOp.LessThan -> f.amountCents < target
                    else -> false
                }
            }
            null -> false
        }
    }

    private fun text(op: RuleOp, value: String, candidates: List<String>): Boolean {
        val v = value.trim().lowercase()
        return candidates.any { raw ->
            val c = raw.lowercase()
            when (op) {
                RuleOp.Contains -> c.contains(v)
                RuleOp.Is -> c == v
                RuleOp.StartsWith -> c.startsWith(v)
                else -> false
            }
        }
    }

    fun dollarsToCents(s: String): Long? = runCatching {
        BigDecimal(s.removePrefix("$").replace(",", "")).movePointRight(2).longValueExact()
    }.getOrNull()
}
