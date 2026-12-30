package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

/**
 * The wireframes' header: 56dp, 16dp gutters, Space Grotesk 26 title on the ground color (no bar
 * fill, no elevation). Optional back arrow (pulls 12dp into the gutter like the wireframe) and a
 * trailing [actions] slot ("Edit budgets", the month picker, a status chip).
 *
 * Applies the status-bar inset itself, so put it first in a screen's Column.
 */
@Composable
fun QsTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    /** [QsIcons.Close] for the first step of a flow (it leaves instead of going back). */
    backIcon: ImageVector = QsIcons.ChevronLeft,
    /** On the title itself: a TalkBack focus target, a live region ("3 selected"). */
    titleModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    // At large text the actions (status chip, "Reorder", "Edit budgets") drop below the title, so the
    // title gets the full width and wraps instead of truncating ("Transac…").
    val stacked = isLargeFontScale()
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = QsTheme.spacing.gutter)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onBack != null) {
                QsIconButton(
                    icon = backIcon,
                    contentDescription = backLabel,
                    onClick = onBack,
                    modifier = Modifier.offset(x = (-12).dp),
                )
            }
            Text(
                title,
                modifier = titleModifier
                    .weight(1f)
                    .then(if (onBack != null) Modifier.offset(x = (-16).dp) else Modifier)
                    .semantics { heading() },
                style = QsTheme.type.screenTitle,
                color = QsTheme.colors.ink,
                maxLines = if (stacked) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!stacked) actions()
        }
        if (stacked) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // 8dp of air under the title, but only when there are actions (an empty Row stays 0 high).
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        val gap = if (p.height == 0) 0 else 8.dp.roundToPx()
                        layout(p.width, p.height + gap) { p.place(0, 0) }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { actions() }
        }
    }
}

