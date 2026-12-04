package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp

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

/** The value Save sends: trimmed, an amount rule's as "50.00". Null when [problems] isn't empty (Save is refused). */
fun RuleDraft.saveValue(): String? {
    if (problems().isNotEmpty()) return null
    val v = value.trim()
    return if (field == RuleField.Amount) Money.parse(v)?.toPlainString() else v
}

/** The operators that make sense for each field, in picker order (amount gets more/less than). */
fun RuleField.operators(): List<RuleOp> = when (this) {
    RuleField.Merchant, RuleField.PlaidCategory -> listOf(RuleOp.Contains, RuleOp.Is, RuleOp.StartsWith)
    RuleField.Amount -> listOf(RuleOp.GreaterThan, RuleOp.LessThan, RuleOp.Is)
    RuleField.Account -> listOf(RuleOp.Is)
}

/**
 * The editor after a change, when it was on [previousField] before (null: just opened): the operator stays one that
 * makes sense for [RuleDraft.field] (else its first), and a new field clears the value (a merchant isn't an amount).
 */
fun RuleDraft.normalized(previousField: RuleField?): RuleDraft {
    val ops = field.operators()
    return copy(op = if (op in ops) op else ops.first(), value = if (previousField != null && previousField != field) "" else value)
}
