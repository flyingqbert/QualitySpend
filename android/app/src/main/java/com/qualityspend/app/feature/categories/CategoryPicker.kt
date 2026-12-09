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
