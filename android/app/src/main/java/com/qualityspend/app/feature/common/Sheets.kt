package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.qualityspend.app.ui.designsystem.components.QsBottomSheet

/**
 * A feature sheet: a real [QsBottomSheet] in the app, and its content rendered inline in previews /
 * Paparazzi ([asSheet] = false), from the same code. Every feature sheet goes through this.
 */
@Composable
fun FeatureSheet(
    title: String,
    onDismiss: () -> Unit,
    asSheet: Boolean = true,
    subtitle: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    /** Messages about what this sheet just did show over it ([QsBottomSheet]'s `snackbar`). */
    snackbar: androidx.compose.material3.SnackbarHostState? = null,
    /** Content swapped to a sub-list: a back button before the title returns to the main content. */
    onBack: (() -> Unit)? = null,
    backLabel: String = "Back",
    /** A text button in place of × (a walkthrough's "Skip to alerts"). */
    headerAction: (@Composable () -> Unit)? = null,
    /** What TalkBack says for ×. */
    closeLabel: String = "Close",
    content: @Composable ColumnScope.() -> Unit,
) {
    QsBottomSheet(
        title = title, onDismiss = onDismiss, subtitle = subtitle, footer = footer, inline = !asSheet, snackbar = snackbar,
        onBack = onBack, backLabel = backLabel, headerAction = headerAction, closeLabel = closeLabel, content = content,
    )
}
