package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Pick-one rows are a little taller than the 48dp minimum, so a list of them is easy to hit with a thumb. */
val PickerRowMinHeight = 52.dp

/** One choice in a [PickerList]. [id] is whatever the caller picks by (a category id, a month, an account id). */
@Immutable
data class PickerOption<out T>(
    val id: T,
    val name: String,
    val selected: Boolean = false,
    val suggested: Boolean = false,
    /** A muted second line ("$1,700 saved"). */
    val subtitle: String? = null,
)

/**
 * A pick-one list in a card (categories, months, accounts): [OptionRow]s with hairlines between them. A tap
 * commits (no Done button); the selected row shows a check, a suggested one a neutral "Suggested" chip.
 * [footer] adds action rows after the options ("More categories…", "+ New category"), after a hairline.
 */
@Composable
fun <T> PickerList(
    options: List<PickerOption<T>>,
    onPick: (PickerOption<T>) -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    QsListCard(modifier.selectableGroup()) {
        options.forEachIndexed { i, o ->
            OptionRow(title = o.name, selected = o.selected, onClick = { onPick(o) }, suggested = o.suggested, subtitle = o.subtitle, modifier = Modifier.heightIn(min = PickerRowMinHeight))
            if (i < options.lastIndex || footer != null) QsDivider()
        }
        footer?.invoke(this)
    }
}
