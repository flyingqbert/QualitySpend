package com.qualityspend.shared.display

import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Transaction

/**
 * Everything a transaction row shows, already formatted (Android's `TransactionRow`, iOS's `TransactionRow`).
 * Shared by Overview, Transactions and the review queue so rows read the same everywhere, on both apps.
 */
data class TransactionRowModel(
    val id: String,
    val merchant: String,
    /** "$23.85" (`Money.format()`). */
    val amount: String,
    /** Category name, or "Uncategorized". Ignored when [splitCategories] is set. */
    val category: String,
    val uncategorized: Boolean = false,
    val pending: Boolean = false,
    val needsReview: Boolean = false,
    /** For split transactions: "Household · Kids & school", shown as a muted line; [splitCount] ≥ 2. */
    val splitCategories: String? = null,
    val splitCount: Int = 0,
    val labels: List<String> = emptyList(),
    /** "Paid from Couch" (`PaidFromGoal.text`) when paid from a savings goal. */
    val paidFrom: String? = null,
    /** The transaction's note: one muted line under the chips, ellipsized. */
    val note: String? = null,
)

fun Transaction.toRowModel(categoryName: (String?) -> String, labelName: (String) -> String?): TransactionRowModel =
    TransactionRowModel(
        id = id,
        merchant = merchant,
        amount = amount.format(),
        category = categoryName(categoryId),
        uncategorized = isUncategorized,
        pending = pending,
        needsReview = needsReview,
        splitCategories = if (isSplit) splits.joinToString(" · ") { categoryName(it.categoryId) } else null,
        splitCount = splits.size,
        labels = labelIds.mapNotNull(labelName),
        paidFrom = paidFromGoal?.text,
        note = note,
    )

/** Name lookup from a category list (falls back to "Uncategorized", like `CategoriesRepository.nameOf`). */
fun List<Category>.nameLookup(): (String?) -> String {
    val byId = associate { it.id to it.name }
    return { id -> id?.let { byId[it] } ?: Category.UNCATEGORIZED_NAME }
}

/** A day of rows under a header ("Today", "Fri, Nov 27"). */
data class TransactionDayRows(val header: String, val rows: List<TransactionRowModel>)

/** Rows grouped by day, newest first (Transactions list). */
fun transactionDayRows(
    items: List<Transaction>,
    categories: List<Category>,
    labels: List<com.qualityspend.shared.model.Label>,
    today: kotlinx.datetime.LocalDate,
): List<TransactionDayRows> {
    val names = categories.nameLookup()
    val labelNames = labels.associate { it.id to it.name }
    return groupByDay(items, today).map { g -> TransactionDayRows(g.header, g.items.map { it.toRowModel(names, labelNames::get) }) }
}
