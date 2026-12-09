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

/** "Rule saved." / "Rule saved. 3 past transactions updated." */
fun ruleSavedMessage(updated: Int?): String = when (updated) {
    null -> "Rule saved."
    1 -> "Rule saved. 1 past transaction updated."
    else -> "Rule saved. $updated past transactions updated."
}

/** "Rules ran. 4 transactions updated." */
fun rulesRanMessage(updated: Int): String = if (updated == 1) "Rules ran. 1 transaction updated." else "Rules ran. $updated transactions updated."
