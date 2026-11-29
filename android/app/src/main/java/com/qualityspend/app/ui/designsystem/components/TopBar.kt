package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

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
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = QsTheme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) {
            QsIconButton(
                icon = QsIcons.ChevronLeft,
                contentDescription = backLabel,
                onClick = onBack,
                modifier = Modifier.offset(x = (-12).dp),
            )
        }
        Text(
            title,
            modifier = Modifier
                .weight(1f)
                .then(if (onBack != null) Modifier.offset(x = (-16).dp) else Modifier)
                .semantics { heading() },
            style = QsTheme.type.screenTitle,
            color = QsTheme.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}
