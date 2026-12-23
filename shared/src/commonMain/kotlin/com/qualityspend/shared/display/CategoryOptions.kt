package com.qualityspend.shared.display

import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Transaction

/** One choice in a pick-one list. [id] is whatever the caller picks by (a category id, a month, an account id). */
data class PickerOption<out T>(
    val id: T,
    val name: String,
    val selected: Boolean = false,
    val suggested: Boolean = false,
    /** A muted second line ("$1,700 saved"). */
    val subtitle: String? = null,
    /** False: shown but can't be picked (quiet hours' end time in the start list); [subtitle] says why. */
    val enabled: Boolean = true,
)

/**
 * Category picker options in display order: the suggested category first (so the likely answer is the first
 * thing under the thumb), then the rest in the person's own order. [PickerOption.id] null = Uncategorized.
 */
fun categoryOptions(
    categories: List<Category>,
    selectedId: String?,
    suggestedId: String? = null,
    includeUncategorized: Boolean = false,
): List<PickerOption<String?>> {
    val active = categories.filterNot { it.archived }.sortedBy { it.position }
    val ordered = active.filter { it.id == suggestedId } + active.filter { it.id != suggestedId }
    val opts = ordered.map { PickerOption<String?>(it.id, it.name, selected = it.id == selectedId, suggested = it.id == suggestedId) }
    return if (includeUncategorized) {
        opts + PickerOption<String?>(null, Category.UNCATEGORIZED_NAME, selected = selectedId == null)
    } else opts
}

/** How many inline categories the detail screen shows besides the suggested one. */
const val INLINE_MOST_USED = 5

/**
 * The detail screen's inline list: the suggested category, the [INLINE_MOST_USED] most-used others, and the
 * current category if it isn't one of those. Kept in the picker's order (suggested first, then the person's).
 */
fun inlineCategoryOptions(
    options: List<PickerOption<String?>>,
    usage: Map<String, Int>,
    categories: List<Category>,
): List<PickerOption<String?>> {
    val position = categories.associate { it.id to it.position }
    val mostUsed = options.filterNot { it.suggested }
        .sortedWith(compareByDescending<PickerOption<String?>> { usage[it.id] ?: 0 }.thenBy { position[it.id] ?: Int.MAX_VALUE })
        .take(INLINE_MOST_USED)
        .map { it.id }
        .toSet()
    return options.filter { it.suggested || it.selected || it.id in mostUsed }
}

/** Category id → number of transactions (or split lines) filed there. */
fun categoryUsage(transactions: List<Transaction>): Map<String, Int> =
    transactions.flatMap { t -> if (t.isSplit) t.splits.map { it.categoryId } else listOf(t.categoryId) }
        .filterNotNull()
        .groupingBy { it }
        .eachCount()
