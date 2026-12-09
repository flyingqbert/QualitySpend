package com.qualityspend.shared.display

import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.nameClash

/** "$900 a month · Rolls over", "$900 a month", "No budget · track only" (Manage categories rows). */
val Category.budgetCaption: String get() {
    val b = monthlyBudget ?: return "No budget · track only"
    return if (rollover) "${b.formatShort()} a month · Rolls over" else "${b.formatShort()} a month"
}

/** One Manage categories row (iOS; Android keeps its string resources). */
data class ManageCategoryRow(
    val id: String,
    val name: String,
    val caption: String,
    val canMoveUp: Boolean = false,
    val canMoveDown: Boolean = false,
)

/** Active categories in the person's order (they can be moved), then archived ones by name. */
data class ManageCategoryRows(val active: List<ManageCategoryRow>, val archived: List<ManageCategoryRow>)

fun manageCategoryRows(all: List<Category>): ManageCategoryRows {
    val active = all.filterNot { it.archived }.sortedBy { it.position }
    val archived = all.filter { it.archived }.sortedBy { it.name.lowercase() }
    return ManageCategoryRows(
        active = active.mapIndexed { i, c -> ManageCategoryRow(c.id, c.name, c.budgetCaption, canMoveUp = i > 0, canMoveDown = i < active.lastIndex) },
        archived = archived.map { ManageCategoryRow(it.id, it.name, it.budgetCaption) },
    )
}

/** [ids] with [id] moved by [delta] places; null when it can't move that way. */
fun movedIds(ids: List<String>, id: String, delta: Int): List<String>? {
    val from = ids.indexOf(id)
    val to = from + delta
    if (from < 0 || to !in ids.indices) return null
    return ids.toMutableList().apply { add(to, removeAt(from)) }
}

/** The active category a typed name collides with (for "Use Groceries"), if any. */
fun List<Category>.activeNameClash(name: String, exceptId: String? = null): Category? = filterNot { it.archived }.nameClash(name, exceptId)

/** The Edit category form's amount ("900.00"; "" for no budget). */
val Category.budgetInputText: String get() = monthlyBudget?.toPlainString().orEmpty()

/** Whether saving [budget] would change this category's monthly budget (Swift sees `Money` only as `Any`). */
fun Category.budgetChangedTo(budget: Money?): Boolean = monthlyBudget != budget
