package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField

/** Why a rule can't be saved yet. Error words stay per platform. */
enum class RuleProblem {
    /** The "If" value is blank. */
    Value,
    /** An amount rule's value isn't a dollar amount ≥ 0. */
    Amount,
    /** "Then" has no category and no label. */
    Then,
}

/**
 * What Save would flag, in field order: at most one of [RuleProblem.Value] / [RuleProblem.Amount], then
 * [RuleProblem.Then]. Empty when the rule can be saved (the keyboard's Done saves only then). The value is trimmed.
 */
fun RuleDraft.problems(): List<RuleProblem> = buildList {
    val v = value.trim()
    when {
        v.isEmpty() -> add(RuleProblem.Value)
        field == RuleField.Amount && Money.parse(v)?.takeIf { !it.isNegative } == null -> add(RuleProblem.Amount)
    }
    if (categoryId == null && labelIds.isEmpty()) add(RuleProblem.Then)
}
