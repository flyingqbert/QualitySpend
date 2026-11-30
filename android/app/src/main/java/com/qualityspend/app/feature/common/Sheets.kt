package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import com.qualityspend.app.ui.designsystem.components.QsBottomSheet
import com.qualityspend.app.ui.designsystem.components.QsSheetContent

/**
 * A feature sheet that renders as a real [QsBottomSheet] in the app and as plain [QsSheetContent]
 * in previews / Paparazzi ([asSheet] = false), from the same code.
 */
@Composable
fun FeatureSheet(
    title: String,
    onDismiss: () -> Unit,
    asSheet: Boolean = true,
    subtitle: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (asSheet) {
        QsBottomSheet(title = title, onDismiss = onDismiss, subtitle = subtitle, footer = footer, content = content)
    } else {
        QsSheetContent(title = title, onClose = onDismiss, subtitle = subtitle, footer = footer, content = content)
    }
}
