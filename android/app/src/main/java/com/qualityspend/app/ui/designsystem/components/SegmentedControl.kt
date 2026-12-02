package com.qualityspend.app.ui.designsystem.components

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Two or three views of one screen (Budgets: Spending / Saving). A hairline pill track on surface; the selected
 * segment is accent-soft with accent text (selection, not state). Tapping another segment slides that highlight
 * over instead of jumping (instant when the system's animations are off). Each segment is a 48dp tab: TalkBack
 * says "Saving, tab, 2 of 2, selected".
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
        BoxWithConstraints {
            val cell = maxWidth / options.size.coerceAtLeast(1)
            val x by animateDpAsState(cell * selectedIndex, animationSpec = spring(stiffness = Spring.StiffnessMediumLow), label = "segment highlight")
            // The highlight, as tall as the row and inset 4dp in its cell, drawn under the labels.
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .offset(x = x)
                        .width(cell)
                        .fillMaxHeight()
                        .padding(4.dp)
                        .clip(QsTheme.shapes.pill)
                        .background(c.accentSoft),
                )
            }
            Row(Modifier.selectableGroup()) {
                options.forEachIndexed { i, label ->
                    val selected = i == selectedIndex
                    val color by animateColorAsState(if (selected) c.accent else c.muted, label = "segment text")
                    // The whole 48dp cell is the tap target, but the press shows as a pill the shape of the highlight
                    // (inset 4dp, rounded at both ends) instead of the default square ripple.
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    Box(
                        Modifier
                            .width(cell)
                            .heightIn(min = 48.dp)
                            .selectable(selected = selected, onClick = { onSelect(i) }, role = Role.Tab, interactionSource = interaction, indication = null),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .padding(4.dp)
                                .clip(QsTheme.shapes.pill)
                                .background(if (pressed) c.ink.copy(alpha = 0.08f) else Color.Transparent),
                        )
                        Text(
                            label,
                            style = if (selected) QsTheme.type.labelStrong else QsTheme.type.label,
                            color = color,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
