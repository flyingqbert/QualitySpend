package com.qualityspend.app.feature.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryFormFields
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import androidx.compose.foundation.layout.size
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** "Pay from a goal": the goals that hold money; a tap pays (no Done button). */
@Composable
fun GoalPickerSheet(state: TransactionDetailUiState, onAction: (TransactionDetailAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = stringResource(R.string.detail_pay_sheet_title),
        subtitle = stringResource(R.string.detail_pay_sheet_subtitle),
        onDismiss = { onAction(TransactionDetailAction.DismissGoalPicker) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(state.goalOptions, onPick = { onAction(TransactionDetailAction.PayFromGoal(it.id)) })
        }
    }
}

/** Paid from a reached goal with money left: "Keep $150 in Couch" (primary) or "Take $150 out". Dismissing keeps it. */
@Composable
fun MoneyLeftSheet(prompt: MoneyLeftPrompt, onAction: (TransactionDetailAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = prompt.title,
        onDismiss = { onAction(TransactionDetailAction.KeepMoney) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(prompt.keepText, onClick = { onAction(TransactionDetailAction.KeepMoney) }, modifier = Modifier.fillMaxWidth())
            QsSecondaryButton(
                prompt.takeOutText,
                onClick = { onAction(TransactionDetailAction.ReleaseMoney) },
                size = QsButtonSize.Large,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Text(stringResource(R.string.detail_money_left_body), style = QsTheme.type.body, color = QsTheme.colors.muted)
    }
}

/** "More categories…": every category; a tap files it (and advances when reviewing), like the inline list. */
@Composable
fun AllCategoriesSheet(state: TransactionDetailUiState, onAction: (TransactionDetailAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = stringResource(R.string.detail_all_categories_title),
        onDismiss = { onAction(TransactionDetailAction.DismissCategoryPicker) },
        asSheet = asSheet,
    ) {
        val haptics = rememberQsHaptics()
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryPickerList(
                options = state.allCategoryOptions,
                onPick = {
                    haptics.tick()
                    onAction(TransactionDetailAction.PickCategory(it.id))
                },
                onNewCategory = { onAction(TransactionDetailAction.OpenNewCategory) },
            )
        }
    }
}

@Composable
fun NewCategorySheet(state: TransactionDetailUiState, onAction: (TransactionDetailAction) -> Unit, asSheet: Boolean = true) {
    val form = state.newCategory ?: return
    FeatureSheet(
        title = stringResource(R.string.detail_new_category_title),
        onDismiss = { onAction(TransactionDetailAction.DismissNewCategory) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.categories_create_and_assign),
                onClick = { onAction(TransactionDetailAction.SaveNewCategory) },
                loading = form.saving,
                enabled = form.canSubmit,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryFormFields(
                form,
                onChange = { onAction(TransactionDetailAction.EditNewCategory(it)) },
                onSubmit = { onAction(TransactionDetailAction.SaveNewCategory) },
                autoFocusName = asSheet,
                // "Use Groceries": file this transaction under the existing category instead.
                onUseExisting = { onAction(TransactionDetailAction.PickCategory(it.id)) },
            )
        }
    }
}

@Composable
fun NewLabelSheet(text: String, onAction: (TransactionDetailAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = stringResource(R.string.detail_new_label),
        onDismiss = { onAction(TransactionDetailAction.DismissNewLabel) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.detail_label_create),
                onClick = { onAction(TransactionDetailAction.SaveNewLabel) },
                enabled = text.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        QsTextField(
            value = text,
            onValueChange = { onAction(TransactionDetailAction.NewLabelText(it)) },
            label = stringResource(R.string.detail_label_name),
            placeholder = stringResource(R.string.detail_label_placeholder),
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Done,
            // Same rule as Create: a blank name only hides the keyboard.
            onImeAction = { if (text.isNotBlank()) onAction(TransactionDetailAction.SaveNewLabel) },
            autoFocus = asSheet,
        )
    }
}
