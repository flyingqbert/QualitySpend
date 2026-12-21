package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField

/** "New label": a name and "Add label" (a purchase's labels, a bill card's label). [savingText]: the button while [saving]. */
@Composable
fun NewLabelSheet(
    text: String,
    onText: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    asSheet: Boolean = true,
    saving: Boolean = false,
    savingText: String? = null,
    snackbar: SnackbarHostState? = null,
    /** The longest name that can be typed. */
    maxLength: Int = Int.MAX_VALUE,
) {
    FeatureSheet(
        title = stringResource(R.string.detail_new_label),
        onDismiss = onDismiss,
        asSheet = asSheet,
        snackbar = snackbar,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.detail_label_create),
                onClick = onSave,
                enabled = text.isNotBlank(),
                loading = saving,
                loadingText = savingText,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        QsTextField(
            value = text,
            onValueChange = onText,
            clean = { it.take(maxLength) },
            label = stringResource(R.string.detail_label_name),
            placeholder = stringResource(R.string.detail_label_placeholder),
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Done,
            // Same rule as the button: a blank name only hides the keyboard.
            onImeAction = { if (text.isNotBlank()) onSave() },
            autoFocus = asSheet,
        )
    }
}
