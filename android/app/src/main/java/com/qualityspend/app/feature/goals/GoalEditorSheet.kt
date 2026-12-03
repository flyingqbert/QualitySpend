package com.qualityspend.app.feature.goals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.model.GoalSchedule

/** New / Edit goal: name, goal amount, account, amount + day of the month. One Save. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalEditorSheet(editor: GoalEditorState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true, linkPreparing: Boolean = false) {
    val form = editor.form
    val isNew = editor.goalId == null
    val change = { f: GoalForm -> onAction(GoalsAction.EditForm(f)) }
    // The keyboard's Done on the last field saves like the button when the form is valid; otherwise it only hides the keyboard.
    val saveIfValid = { if (editor.canSave) onAction(GoalsAction.SaveGoal) }
    val c = QsTheme.colors
    if (isNew && editor.accounts.isEmpty()) {
        // Nowhere to put the money yet: no form that can't be saved, just the way forward.
        FeatureSheet(stringResource(R.string.goal_editor_new_title), onDismiss = { onAction(GoalsAction.DismissEditor) }, asSheet = asSheet) {
            EmptyState(
                title = stringResource(R.string.goal_no_accounts_title),
                body = stringResource(R.string.goal_no_accounts),
                icon = QsIcons.Bank,
                actionLabel = stringResource(if (linkPreparing) R.string.goal_opening_plaid else R.string.goal_link_account),
                onAction = { if (!linkPreparing) onAction(GoalsAction.LinkAccount) },
            )
        }
        return
    }
    FeatureSheet(
        title = stringResource(if (isNew) R.string.goal_editor_new_title else R.string.goal_editor_edit_title),
        subtitle = editor.originalName,
        onDismiss = { onAction(GoalsAction.DismissEditor) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(if (isNew) R.string.goal_create else R.string.goal_save),
                onClick = { onAction(GoalsAction.SaveGoal) },
                loading = form.saving,
                loadingText = stringResource(R.string.goal_saving),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            QsTextField(
                value = form.name,
                onValueChange = { change(form.copy(name = it, nameError = null)) },
                label = stringResource(R.string.goal_name),
                placeholder = stringResource(R.string.goal_name_placeholder),
                error = form.nameError?.asString(),
                imeAction = ImeAction.Next,
                capitalization = KeyboardCapitalization.Words,
                autoFocus = asSheet && isNew,
            )
            QsTextField(
                value = form.goalText,
                onValueChange = { change(form.copy(goalText = it, goalError = null)) },
                label = stringResource(R.string.goal_amount),
                prefix = "$",
                numeric = true,
                error = form.goalError?.asString(),
                // Without auto-save this is the last field.
                imeAction = if (form.autoSave) ImeAction.Next else ImeAction.Done,
                onImeAction = { if (!form.autoSave) saveIfValid() },
            )
            AccountField(editor, change, onLink = { onAction(GoalsAction.LinkAccount) })
            QsLabeledSwitch(
                label = stringResource(R.string.goal_auto_save),
                description = stringResource(if (form.autoSave) R.string.goal_auto_save_on else R.string.goal_auto_save_off),
                checked = form.autoSave,
                onCheckedChange = { change(form.copy(autoSave = it, amountError = null, paycheckError = null, everyError = null)) },
            )
            if (form.autoSave) {
                val onPaychecks = form.schedule == GoalSchedule.Paycheck
                QsTextField(
                    value = form.amountText,
                    onValueChange = { change(form.copy(amountText = it, amountError = null)) },
                    label = stringResource(if (onPaychecks) R.string.goal_contribution_paycheck else R.string.goal_contribution),
                    prefix = "$",
                    numeric = true,
                    error = form.amountError?.asString(),
                    imeAction = ImeAction.Next,
                )
                ScheduleField(form, change, onAction, onDone = saveIfValid)
                IncreaseField(form, change, onDone = saveIfValid)
                EditorPreview(editor)
            }
            if (!isNew) {
                QsDivider()
                QsTextButton(
                    stringResource(R.string.goal_delete),
                    onClick = { onAction(GoalsAction.AskDelete) },
                    icon = QsIcons.Trash,
                    muted = true,
                    modifier = Modifier.offset(x = (-12).dp),
                )
            }
        }
    }
}

/** The live preview under the form: what it would do, as typed (next contribution, increase, projection). */
@Composable
internal fun EditorPreview(editor: GoalEditorState) {
    if (editor.nextText == null && editor.projectionText == null && editor.increasePreview == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        editor.nextText?.let { InfoNote(it, QsIcons.Calendar) }
        editor.increasePreview?.let { InfoNote(it, QsIcons.Sync) }
        editor.projectionText?.let { InfoNote(it, QsIcons.CheckCircle) }
    }
}

/** "Pick a paycheck": the account's repeating deposits. A tap picks it and goes back to the editor. */
@Composable
fun PaycheckPickerSheet(picker: PaycheckPickerState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(stringResource(R.string.goal_paycheck_picker_title), onDismiss = { onAction(GoalsAction.DismissPaycheckPicker) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                picker.loading -> SkeletonList(rows = 3)
                picker.error != null -> InlineErrorBanner(picker.error, onRetry = { onAction(GoalsAction.RetryPaychecks) })
                picker.empty -> EmptyState(
                    title = stringResource(R.string.goal_paycheck_none_title),
                    body = stringResource(R.string.goal_paycheck_none),
                    icon = QsIcons.Bank,
                    actionLabel = stringResource(R.string.goal_paycheck_none_action),
                    // Closing without a payer goes back to a day of the month.
                    onAction = { onAction(GoalsAction.DismissPaycheckPicker) },
                )
                else -> {
                    Text(stringResource(R.string.goal_paycheck_picker_hint), style = QsTheme.type.caption, color = QsTheme.colors.muted)
                    PickerList(picker.options, onPick = { onAction(GoalsAction.PickPaycheck(it.id)) })
                }
            }
        }
    }
}
