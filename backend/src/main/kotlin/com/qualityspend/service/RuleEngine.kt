package com.qualityspend.service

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
    val fields = setOf("merchant", "amount", "account", "plaid_category")
    private val textOps = setOf("contains", "is", "starts_with")
    private val amountOps = setOf("is", "gt", "lt")

    /** Throws a 400 if the rule can't be evaluated. Returns the value normalized for storage. */
    fun validate(field: String, op: String, value: String): String {
        if (field !in fields) throw badRequest("field must be one of $fields")
        val trimmed = value.trim()
        if (trimmed.isEmpty()) throw badRequest("value is required")
        return if (field == "amount") {
            if (op !in amountOps) throw badRequest("amount rules use is, gt or lt")
            dollarsToCents(trimmed) ?: throw badRequest("amount value must be a dollar amount like 50.00")
            trimmed
        } else {
            if (op !in textOps) throw badRequest("$field rules use contains, is or starts_with")
            trimmed
        }
    }

    fun firstMatch(rules: List<Rule>, facts: RuleFacts): Rule? =
        rules.asSequence().filter { it.enabled }.sortedBy { it.position }.firstOrNull { matches(it, facts) }

    fun matches(rule: Rule, f: RuleFacts): Boolean = when (rule.field) {
        "merchant" -> text(rule.op, rule.value, listOf(f.merchant))
        "account" -> text(rule.op, rule.value, listOfNotNull(f.accountName, f.accountMask))
        "plaid_category" -> text(rule.op, rule.value, listOfNotNull(f.plaidPrimary, f.plaidDetailed))
        "amount" -> {
            val target = dollarsToCents(rule.value)
            target != null && when (rule.op) {
                "is" -> f.amountCents == target
                "gt" -> f.amountCents > target
                "lt" -> f.amountCents < target
                else -> false
            }
        }
        else -> false
    }

    private fun text(op: String, value: String, candidates: List<String>): Boolean {
        val v = value.trim().lowercase()
        return candidates.any { raw ->
            val c = raw.lowercase()
            when (op) {
                "contains" -> c.contains(v)
                "is" -> c == v
                "starts_with" -> c.startsWith(v)
                else -> false
            }
        }
    }

    fun dollarsToCents(s: String): Long? = runCatching {
        BigDecimal(s.removePrefix("$").replace(",", "")).movePointRight(2).longValueExact()
    }.getOrNull()
}
