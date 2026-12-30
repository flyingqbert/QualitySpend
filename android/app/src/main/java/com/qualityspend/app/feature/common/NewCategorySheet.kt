package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.categories.CategoryFormFields
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton

/** "New category" while filing (one purchase on its detail, several on Transactions): creates it, then files them. */
@Composable
fun NewCategorySheet(
    form: CategoryForm,
    onChange: (CategoryForm) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    /** "Use Groceries" under a duplicate name: files under that category (its id) instead. */
    onUseExisting: (String) -> Unit,
    asSheet: Boolean = true,
) {
    FeatureSheet(
        title = stringResource(R.string.detail_new_category_title),
        onDismiss = onDismiss,
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.categories_create_and_assign),
                onClick = onSave,
                loading = form.saving,
                enabled = form.canSubmit,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryFormFields(
                form,
                onChange = onChange,
                onSubmit = onSave,
                autoFocusName = asSheet,
                onUseExisting = { onUseExisting(it.id) },
            )
        }
    }
}
