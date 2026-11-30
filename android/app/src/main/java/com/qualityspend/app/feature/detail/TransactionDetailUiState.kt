package com.qualityspend.app.feature.detail

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.categories.CategoryOption
import com.qualityspend.app.feature.categories.categoryOptions
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.overBudgetNote
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Transaction

@Immutable
data class LabelToggle(val id: String, val name: String, val checked: Boolean)

@Immutable
data class TransactionDetailUiState(
    val id: String = "",
    val merchant: String = "",
    val amount: String = "",
    /** "Fri, Nov 27 · BCU Visa Signature ••4417 · Posted" */
    val meta: String = "",
    val pending: Boolean = false,
    val needsReview: Boolean = false,
    /** Inline list: the suggested category plus the 5 most-used (and the current one), so Labels stays on screen. */
    val categoryOptions: List<CategoryOption> = emptyList(),
    /** Every category, for the "More categories…" sheet. */
    val allCategoryOptions: List<CategoryOption> = emptyList(),
    /** The full category picker sheet is open. */
    val categoryPickerOpen: Boolean = false,
    /** "Suggested from bank data" / "Set by a rule" / "Not categorized yet". */
    val categorySource: UiText? = null,
    /** "Dining out is over by $39.40 this month". */
    val overBudgetNote: String? = null,
    val labels: List<LabelToggle> = emptyList(),
    /** Split lines ("Household · $38.20"); empty when not split. */
    val splitLines: List<Pair<String, String>> = emptyList(),
    val note: String = "",
    /** "Always categorize Chipotle as Dining out" checkbox (null when not offered, e.g. split). */
    val ruleText: UiText? = null,
    val alwaysRule: Boolean = false,
    /** Items left in the queue after this one ("Next: 5 more to review"). */
    val remainingAfter: Int = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val newCategory: CategoryForm? = null,
    /** Non-null = the "New label" sheet is open with this text. */
    val newLabel: String? = null,
    /** Nothing left to review: the Route pops back. */
    val finished: Boolean = false,
    val message: UiMessage? = null,
) {
    val isSplit: Boolean get() = splitLines.isNotEmpty()
    /** Some categories aren't in the inline list: show "More categories…". */
    val hasMoreCategories: Boolean get() = allCategoryOptions.size > categoryOptions.size
}

sealed interface TransactionDetailAction {
    data class PickCategory(val categoryId: String?) : TransactionDetailAction
    data object MarkReviewed : TransactionDetailAction
    data class ToggleLabel(val id: String) : TransactionDetailAction
    data object OpenNewLabel : TransactionDetailAction
    data class NewLabelText(val text: String) : TransactionDetailAction
    data object SaveNewLabel : TransactionDetailAction
    data object DismissNewLabel : TransactionDetailAction
    data class NoteChanged(val text: String) : TransactionDetailAction
    data object SaveNote : TransactionDetailAction
    data class SetAlwaysRule(val on: Boolean) : TransactionDetailAction
    data object OpenNewCategory : TransactionDetailAction
    data object OpenCategoryPicker : TransactionDetailAction
    data object DismissCategoryPicker : TransactionDetailAction
    data class EditNewCategory(val form: CategoryForm) : TransactionDetailAction
    data object SaveNewCategory : TransactionDetailAction
    data object DismissNewCategory : TransactionDetailAction
    data object Retry : TransactionDetailAction
    data object MessageShown : TransactionDetailAction
    data class Undo(val token: Any) : TransactionDetailAction
}

/** Undo for categorize / mark reviewed: puts the transaction back as it was and reopens it. */
data class UndoReview(val previous: Transaction)

/** Screen-local bits the mapper needs besides repository data. */
data class DetailLocal(
    val noteDraft: String? = null,
    val alwaysRule: Boolean = false,
    val newCategory: CategoryForm? = null,
    val newLabel: String? = null,
    val categoryPickerOpen: Boolean = false,
    val finished: Boolean = false,
    val loadError: String? = null,
    val message: UiMessage? = null,
)

/** Pure mapper. */
fun transactionDetailUiState(
    t: Transaction?,
    categories: List<Category>,
    labels: List<Label>,
    queueCount: Int,
    accounts: List<Account>,
    budget: BudgetMonth?,
    local: DetailLocal = DetailLocal(),
    /** Category id → how many recent transactions are filed there (see [categoryUsage]). */
    usage: Map<String, Int> = emptyMap(),
): TransactionDetailUiState {
    val base = TransactionDetailUiState(
        loading = t == null && local.loadError == null && !local.finished,
        error = if (t == null) local.loadError else null,
        newCategory = local.newCategory,
        newLabel = local.newLabel,
        categoryPickerOpen = local.categoryPickerOpen,
        finished = local.finished,
        message = local.message,
    )
    t ?: return base
    val names = categories.associate { it.id to it.name }
    val categoryName = names[t.categoryId]
    val allOptions = categoryOptions(categories, selectedId = t.categoryId, suggestedId = t.suggestedCategoryId)
    val account = accounts.firstOrNull { it.id == t.accountId }?.displayName
    return base.copy(
        id = t.id,
        merchant = t.merchant,
        amount = t.amount.format(),
        meta = listOfNotNull(Formatters.weekdayDate(t.date), account).joinToString(" · "),
        pending = t.pending,
        needsReview = t.needsReview,
        categoryOptions = allOptions.capInline(usage, categories),
        allCategoryOptions = allOptions,
        categorySource = when (t.categorySource) {
            CategorySource.Plaid -> UiText.res(R.string.detail_source_plaid)
            CategorySource.Rule -> UiText.res(R.string.detail_source_rule)
            CategorySource.None -> UiText.res(R.string.detail_source_none)
            CategorySource.Manual -> null
        },
        overBudgetNote = budget?.lines?.firstOrNull { it.categoryId == t.categoryId }?.overBudgetNote(),
        labels = labels.map { LabelToggle(it.id, it.name, it.id in t.labelIds) },
        splitLines = t.splits.map { (names[it.categoryId] ?: Category.UNCATEGORIZED_NAME) to it.amount.format() },
        note = local.noteDraft ?: t.note.orEmpty(),
        ruleText = when {
            t.isSplit -> null
            categoryName != null -> UiText.res(R.string.detail_rule, t.merchant, categoryName)
            else -> UiText.res(R.string.detail_rule_pick, t.merchant)
        },
        alwaysRule = local.alwaysRule,
        remainingAfter = if (t.needsReview) (queueCount - 1).coerceAtLeast(0) else 0,
    )
}

/** How many inline categories besides the suggested one. */
const val INLINE_MOST_USED = 5

/**
 * The inline list: the suggested category, the [INLINE_MOST_USED] most-used others, and the current
 * category if it isn't one of those. Kept in the picker's order (suggested first, then the person's).
 */
private fun List<CategoryOption>.capInline(usage: Map<String, Int>, categories: List<Category>): List<CategoryOption> {
    val position = categories.associate { it.id to it.position }
    val mostUsed = filterNot { it.suggested }
        .sortedWith(compareByDescending<CategoryOption> { usage[it.id] ?: 0 }.thenBy { position[it.id] ?: Int.MAX_VALUE })
        .take(INLINE_MOST_USED)
        .map { it.id }
        .toSet()
    return filter { it.suggested || it.selected || it.id in mostUsed }
}

/** Category id → number of transactions (or split lines) filed there. */
fun categoryUsage(transactions: List<Transaction>): Map<String, Int> =
    transactions.flatMap { t -> if (t.isSplit) t.splits.map { it.categoryId } else listOf(t.categoryId) }
        .filterNotNull()
        .groupingBy { it }
        .eachCount()
