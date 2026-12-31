package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.core.applock.RegisterAppLockWindow
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Confirmation for consequential actions (sign a device out, unlink a bank, delete a rule).
 * Not for routine edits: those are optimistic and undoable.
 *
 * [inline] = true renders the dialog's card in place (previews / Paparazzi can't draw a dialog window), from the same code.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    inline: Boolean = false,
) {
    if (inline) {
        QsConfirmDialogCard(title, body, confirmLabel, onConfirm, onDismiss, dismissLabel, destructive)
        return
    }
    BasicAlertDialog(onDismissRequest = onDismiss) {
        RegisterAppLockWindow()
        QsConfirmDialogCard(title, body, confirmLabel, onConfirm, onDismiss, dismissLabel, destructive)
    }
}

/** Material's date picker window with our colors passed in: a wrapper only so that App lock can hide it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QsDatePickerDialog(
    onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    colors: DatePickerColors,
    content: @Composable ColumnScope.() -> Unit,
) {
    DatePickerDialog(onDismissRequest = onDismiss, confirmButton = confirmButton, dismissButton = dismissButton, colors = colors) {
        RegisterAppLockWindow()
        content()
    }
}

/** The dialog's card: surface, 12dp radius, no elevation; title, muted body, then Cancel and the confirm button at the end. */
@Composable
private fun QsConfirmDialogCard(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String,
    destructive: Boolean,
) {
    val c = QsTheme.colors
    Surface(
        modifier = Modifier.widthIn(min = 280.dp, max = 560.dp).semantics { paneTitle = title },
        shape = QsTheme.shapes.card,
        color = c.surface,
        contentColor = c.ink,
    ) {
        Column(Modifier.padding(start = 24.dp, end = 12.dp, top = 24.dp, bottom = 8.dp)) {
            Text(
                title,
                style = QsTheme.type.cardTitle.copy(fontSize = QsTheme.type.monthTitle.fontSize),
                color = c.ink,
                modifier = Modifier.padding(end = 12.dp).semantics { heading() },
            )
            Text(body, style = QsTheme.type.body, color = c.muted, modifier = Modifier.padding(top = 16.dp, end = 12.dp))
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End)) {
                QsTextButton(dismissLabel, onDismiss, muted = true)
                QsTextButton(confirmLabel, onConfirm, destructive = destructive)
            }
        }
    }
}
