package com.qualityspend.service

/**
 * The categories every new account starts with, and how Plaid's personal_finance_category
 * values map onto them. People can rename, add, archive and merge categories afterwards;
 * the mapping follows the starter category by its key even after a rename.
 */
object StarterCategories {
    data class Starter(val key: String, val name: String)

    val all = listOf(
        Starter("groceries", "Groceries"),
        Starter("dining", "Dining out"),
        Starter("transport", "Gas & transit"),
        Starter("household", "Household"),
        Starter("kids", "Kids & school"),
        Starter("entertainment", "Entertainment"),
        Starter("shopping", "Shopping"),
    )

    /** Plaid primaries that aren't spending: card payments, transfers, income. */
    private val notSpending = setOf("INCOME", "TRANSFER_IN", "TRANSFER_OUT", "LOAN_PAYMENTS")

    sealed interface Mapping {
        /** Not spending; left out of budgets and review. */
        data object Excluded : Mapping
        data class Starter(val key: String) : Mapping
        /** Spending Plaid can't place in a starter category: stays Uncategorized. */
        data object Unmapped : Mapping
    }

    fun map(primary: String?, detailed: String?): Mapping {
        if (primary == null) return Mapping.Unmapped
        if (primary in notSpending) return Mapping.Excluded
        val key = when {
            detailed == "FOOD_AND_DRINK_GROCERIES" -> "groceries"
            primary == "FOOD_AND_DRINK" -> "dining"
            primary == "TRANSPORTATION" -> "transport"
            primary == "HOME_IMPROVEMENT" || primary == "RENT_AND_UTILITIES" -> "household"
            detailed == "GENERAL_SERVICES_EDUCATION" || detailed == "GENERAL_SERVICES_CHILDCARE" -> "kids"
            primary == "ENTERTAINMENT" -> "entertainment"
            primary == "GENERAL_MERCHANDISE" -> "shopping"
            else -> null
        }
        return key?.let { Mapping.Starter(it) } ?: Mapping.Unmapped
    }
}
