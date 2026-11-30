package com.qualityspend.shared.model

/**
 * What a person typed in a monthly-budget field. A blank field is "no budget (track only)" everywhere
 * (Edit budgets, New category), never an error; a non-blank value must be a non-negative amount.
 */
sealed interface BudgetInput {
    data class Amount(val value: Money) : BudgetInput
    /** Blank: the category is tracked but has no budget. */
    data object NoBudget : BudgetInput
    /** Not an amount, or negative. */
    data object Invalid : BudgetInput

    /** The amount to save: null for [NoBudget] and [Invalid]. */
    val moneyOrNull: Money? get() = (this as? Amount)?.value

    companion object {
        fun parse(text: String): BudgetInput {
            if (text.isBlank()) return NoBudget
            val m = Money.parse(text)?.takeIf { !it.isNegative } ?: return Invalid
            return Amount(m)
        }
    }
}
