package com.qualityspend.shared.display

import com.qualityspend.shared.repo.TransactionFilter

/** The All / Needs review views (the first two filter chips are one choice). */
enum class TxnView { All, NeedsReview }

/** What the person has chosen on Transactions; maps 1:1 to a shared [TransactionFilter]. */
data class TxnFilters(
    val view: TxnView = TxnView.All,
    val pending: Boolean = false,
    /** A category id or [com.qualityspend.shared.model.Category.UNCATEGORIZED_ID]. */
    val categoryId: String? = null,
    val accountId: String? = null,
    val search: String = "",
    /** A month (also set when opened from a Budgets row), a year or a custom range; null = any time. */
    val dates: DateFilter? = null,
) {
    fun toFilter() = TransactionFilter(
        categoryId = categoryId,
        accountId = accountId,
        needsReview = if (view == TxnView.NeedsReview) true else null,
        pending = if (pending) true else null,
        search = search.trim().ifEmpty { null },
    ).withDates(dates)

    val narrowed: Boolean get() = pending || categoryId != null || accountId != null || search.isNotBlank() || dates != null
}
