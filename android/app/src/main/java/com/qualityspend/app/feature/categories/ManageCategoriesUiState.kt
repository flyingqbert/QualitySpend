package com.qualityspend.app.feature.categories

import androidx.compose.runtime.Immutable
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Category

@Immutable
data class CategoryRowModel(
    val id: String,
    val name: String,
    /** "$900 a month · Rolls over", "No budget · track only". */
    val caption: UiText,
    val canMoveUp: Boolean = false,
    val canMoveDown: Boolean = false,
)

@Immutable
data class EditCategoryState(val id: String, val originalName: String, val form: CategoryForm)

@Immutable
data class MergePickerState(val sourceId: String, val sourceName: String, val options: List<CategoryOption>)

@Immutable
data class MergeConfirmState(val sourceId: String, val sourceName: String, val targetId: String, val targetName: String)

@Immutable
data class ManageCategoriesUiState(
    val active: List<CategoryRowModel> = emptyList(),
    val archived: List<CategoryRowModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    /** Reorder mode: rows show up/down buttons instead of opening the editor. */
    val reordering: Boolean = false,
    val editing: EditCategoryState? = null,
    val mergePicker: MergePickerState? = null,
    val confirmMerge: MergeConfirmState? = null,
    val message: UiMessage? = null,
)

sealed interface ManageCategoriesAction {
    data object Retry : ManageCategoriesAction
    data object ToggleReorder : ManageCategoriesAction
    data class Move(val id: String, val delta: Int) : ManageCategoriesAction
    data class Edit(val id: String) : ManageCategoriesAction
    data class EditForm(val form: CategoryForm) : ManageCategoriesAction
    data object SaveEdit : ManageCategoriesAction
    data object DismissEdit : ManageCategoriesAction
    data object ArchiveEditing : ManageCategoriesAction
    data class Restore(val id: String) : ManageCategoriesAction
    data object StartMerge : ManageCategoriesAction
    data class PickMergeTarget(val targetId: String) : ManageCategoriesAction
    data object ConfirmMerge : ManageCategoriesAction
    data object DismissMerge : ManageCategoriesAction
    data object MessageShown : ManageCategoriesAction
    data class Undo(val token: Any) : ManageCategoriesAction
}

/** Undo token for archiving. */
data class UndoArchive(val id: String)

fun Category.caption(): UiText {
    val b = monthlyBudget ?: return UiText.res(R.string.categories_caption_no_budget)
    return UiText.res(if (rollover) R.string.categories_caption_rolls_over else R.string.categories_caption_budget, b.formatShort())
}

/** Pure mapper (VM, previews, snapshots). Screen-local state comes in through [local]. */
fun manageCategoriesUiState(
    all: Loadable<List<Category>>,
    local: ManageCategoriesUiState = ManageCategoriesUiState(),
): ManageCategoriesUiState {
    val list = all.value
    val active = list.orEmpty().filterNot { it.archived }.sortedBy { it.position }
    val archived = list.orEmpty().filter { it.archived }.sortedBy { it.name.lowercase() }
    return local.copy(
        active = active.mapIndexed { i, c ->
            CategoryRowModel(c.id, c.name, c.caption(), canMoveUp = i > 0, canMoveDown = i < active.lastIndex)
        },
        archived = archived.map { CategoryRowModel(it.id, it.name, it.caption()) },
        loading = list == null && all.error == null,
        error = if (list == null) all.error?.readMessage else null,
        staleError = if (list != null) all.error?.readMessage else null,
    )
}
