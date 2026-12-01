package com.qualityspend.app.ui.designsystem.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Confirmation for consequential actions (sign a device out, unlink a bank, delete a rule).
 * Not for routine edits: those are optimistic and undoable.
 */
@Composable
fun QsConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "Cancel",
    /** The confirm action can't be undone (delete): danger color on the confirm button. */
    destructive: Boolean = false,
) {
    val c = QsTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        titleContentColor = c.ink,
        textContentColor = c.muted,
        shape = QsTheme.shapes.card,
        tonalElevation = androidx.compose.ui.unit.Dp(0f),
        title = { Text(title, style = QsTheme.type.cardTitle.copy(fontSize = QsTheme.type.monthTitle.fontSize)) },
        text = { Text(body, style = QsTheme.type.body) },
        confirmButton = { QsTextButton(confirmLabel, onConfirm, destructive = destructive) },
        dismissButton = { QsTextButton(dismissLabel, onDismiss, muted = true) },
    )
}
