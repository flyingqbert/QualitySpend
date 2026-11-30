package com.qualityspend.app.feature.categories

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.shared.model.Category

/** One choice in a category picker. [id] null = Uncategorized (or "Any" in a filter). */
@Immutable
data class CategoryOption(
    val id: String?,
    val name: String,
    val selected: Boolean = false,
    val suggested: Boolean = false,
    val uncategorized: Boolean = false,
)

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
        opts + CategoryOption(null, Category.UNCATEGORIZED_NAME, selected = selectedId == null, uncategorized = true)
    } else opts
}

/**
 * Picker as a list (bottom sheets: split lines, filters, rule category, merge target), built on the
 * design system's [OptionRow]: a tap commits (no Done button), the selected row shows a check, the
 * suggested one a neutral "Suggested" chip. "+ New category" is the last row.
 */
@Composable
fun CategoryPickerList(
    options: List<CategoryOption>,
    onPick: (CategoryOption) -> Unit,
    modifier: Modifier = Modifier,
    onNewCategory: (() -> Unit)? = null,
    /** A capped inline list: a "More categories…" row (before "+ New category") opens the full picker. */
    onMoreCategories: (() -> Unit)? = null,
) {
    QsListCard(modifier.selectableGroup()) {
        options.forEachIndexed { i, o ->
            OptionRow(title = o.name, selected = o.selected, onClick = { onPick(o) }, suggested = o.suggested, modifier = Modifier.heightIn(min = 52.dp))
            if (i < options.lastIndex || onNewCategory != null || onMoreCategories != null) QsDivider()
        }
        if (onMoreCategories != null) {
            NavigationRow(title = stringResource(R.string.categories_more), onClick = onMoreCategories)
            if (onNewCategory != null) QsDivider()
        }
        if (onNewCategory != null) {
            NavigationRow(
                title = stringResource(R.string.categories_new),
                onClick = onNewCategory,
                icon = QsIcons.Plus,
                showChevron = false,
            )
        }
    }
}
