package com.qualityspend.app.feature.categories

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.shared.model.Category

/** One choice in a category picker. [PickerOption.id] null = Uncategorized (or "Any" in a filter). */
typealias CategoryOption = PickerOption<String?>

/**
 * Picker options in display order: the suggested category first (so the likely answer is the first
 * thing under the thumb), then the rest in the person's own order.
 */
fun categoryOptions(
    categories: List<Category>,
    selectedId: String?,
    suggestedId: String? = null,
    includeUncategorized: Boolean = false,
): List<CategoryOption> {
    val active = categories.filterNot { it.archived }.sortedBy { it.position }
    val ordered = active.filter { it.id == suggestedId } + active.filter { it.id != suggestedId }
    val opts = ordered.map { CategoryOption(it.id, it.name, selected = it.id == selectedId, suggested = it.id == suggestedId) }
    return if (includeUncategorized) {
        opts + CategoryOption(null, Category.UNCATEGORIZED_NAME, selected = selectedId == null)
    } else opts
}

/**
 * Category picker (bottom sheets: split lines, filters, rule category, merge target): a [PickerList], plus
 * "More categories…" (a capped inline list opens the full picker) and "+ New category" as the last rows.
 */
@Composable
fun CategoryPickerList(
    options: List<CategoryOption>,
    onPick: (CategoryOption) -> Unit,
    modifier: Modifier = Modifier,
    onNewCategory: (() -> Unit)? = null,
    onMoreCategories: (() -> Unit)? = null,
) {
    val footer: (@Composable ColumnScope.() -> Unit)? = if (onNewCategory == null && onMoreCategories == null) null else {
        {
            if (onMoreCategories != null) {
                NavigationRow(title = stringResource(R.string.categories_more), onClick = onMoreCategories)
                if (onNewCategory != null) QsDivider()
            }
            if (onNewCategory != null) {
                NavigationRow(title = stringResource(R.string.categories_new), onClick = onNewCategory, icon = QsIcons.Plus, showChevron = false)
            }
        }
    }
    PickerList(options, onPick, modifier, footer)
}
