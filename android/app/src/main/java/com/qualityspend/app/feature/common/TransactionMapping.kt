package com.qualityspend.app.feature.common

import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.YearMonth
import kotlinx.datetime.number

/**
 * Domain → row model for [com.qualityspend.app.ui.designsystem.components.TransactionRow], shared by
 * Overview, Transactions and the review queue so rows read the same everywhere.
 */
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
        note = note,
    )

/** Name lookup from a category list (falls back to "Uncategorized", like `CategoriesRepository.nameOf`). */
fun List<Category>.nameLookup(): (String?) -> String {
    val byId = associate { it.id to it.name }
    return { id -> id?.let { byId[it] } ?: Category.UNCATEGORIZED_NAME }
}

/** "2026-11" ↔ [YearMonth] (BudgetEditRoute's month argument). */
fun YearMonth.toArg(): String = "$year-${month.number.toString().padStart(2, '0')}"

fun parseMonthArg(s: String?): YearMonth? = s?.split('-')?.takeIf { it.size == 2 }?.let { (y, m) ->
    val yy = y.toIntOrNull() ?: return null
    val mm = m.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    YearMonth(yy, mm)
}
