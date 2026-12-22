package com.qualityspend.shared.display

import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Rule

/** One Rules row (Android and iOS). */
data class RuleRowModel(
    val id: String,
    val number: Int,
    /** `Merchant contains “Holiday”` ([Rule.conditionText]). */
    val condition: String,
    val categoryName: String?,
    val labels: List<String>,
    val enabled: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

/** Rules in the order they run, numbered from 1. */
fun ruleRows(rules: List<Rule>, categories: List<Category>, labels: List<Label>, accounts: List<Account>): List<RuleRowModel> {
    val names = categories.associate { it.id to it.name }
    val labelNames = labels.associate { it.id to it.name }
    val sorted = rules.sortedBy { it.position }
    return sorted.mapIndexed { i, r ->
        RuleRowModel(
            id = r.id,
            number = i + 1,
            condition = r.conditionText(accounts),
            categoryName = r.categoryId?.let { names[it] },
            labels = r.labelIds.mapNotNull { labelNames[it] },
            enabled = r.enabled,
            canMoveUp = i > 0,
            canMoveDown = i < sorted.lastIndex,
        )
    }
}

/** The Rules search box shows once there are this many rules (fewer fit on one screen without it). */
const val RULES_SEARCH_MIN: Int = 6

/** Whether Rules shows its search box: [RULES_SEARCH_MIN] rules or more, or a search is already typed. */
fun showsRuleSearch(ruleCount: Int, query: String): Boolean = ruleCount >= RULES_SEARCH_MIN || query.isNotBlank()

/**
 * The rows a Rules search shows: every word of [query] appears in the row's condition (`Merchant contains “Costco”`),
 * category or label names, ignoring case and quote marks. A blank query shows every row. Rows keep their run number
 * (the server still runs every rule, top to bottom).
 */
fun filterRuleRows(rows: List<RuleRowModel>, query: String): List<RuleRowModel> {
    val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return rows
    return rows.filter { r ->
        val text = searchKey(listOfNotNull(r.condition, r.categoryName).plus(r.labels).joinToString(" "))
        words.all { it in text }
    }
}

/** Lowercased, with straight and curly double quotes as spaces, so `"costco"` finds `Merchant contains “Costco”`. */
private fun searchKey(s: String): String = s.lowercase().replace(Regex("[\"“”]"), " ").replace(Regex("\\s+"), " ").trim()

/** "Rule saved." / "Rule saved. 3 past transactions updated." */
fun ruleSavedMessage(updated: Int?): String = when (updated) {
    null -> "Rule saved."
    1 -> "Rule saved. 1 past transaction updated."
    else -> "Rule saved. $updated past transactions updated."
}

/** "Rules ran. 4 transactions updated." */
fun rulesRanMessage(updated: Int): String = if (updated == 1) "Rules ran. 1 transaction updated." else "Rules ran. $updated transactions updated."
