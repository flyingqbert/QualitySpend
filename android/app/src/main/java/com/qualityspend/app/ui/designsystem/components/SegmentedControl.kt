package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Two or three views of one screen (Budgets: Spending / Saving). A hairline pill track on surface; the selected
 * segment is accent-soft with accent text (selection, not state). Each segment is a 48dp tab: TalkBack says
 * "Saving, tab, 2 of 2, selected".
 */
@Composable
fun QsSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = QsTheme.shapes.pill,
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
    ) {
        Row(Modifier.selectableGroup()) {
            options.forEachIndexed { i, label ->
                val selected = i == selectedIndex
                // The whole 48dp cell is the tap target; the pill inside is inset by 4dp from the track.
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .selectable(selected = selected, onClick = { onSelect(i) }, role = Role.Tab)
                        .padding(4.dp),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        shape = QsTheme.shapes.pill,
                        color = if (selected) c.accentSoft else c.surface,
                        contentColor = if (selected) c.accent else c.muted,
                    ) {
                        Box(Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                style = if (selected) QsTheme.type.labelStrong else QsTheme.type.label,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
            }
        }
    }
}
}
