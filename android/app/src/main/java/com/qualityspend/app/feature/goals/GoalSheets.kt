package com.qualityspend.app.feature.goals

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import com.qualityspend.shared.display.AccountBalanceDisplay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.FieldError
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsSelectField
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCheckboxRow
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.IncreaseKind

/** Budgets › Saving: one progress row per active / reached goal, "Completed  N", then "+ New goal". */
@Composable
fun SavingSection(
    state: GoalsUiState,
    onAction: (GoalsAction) -> Unit,
    modifier: Modifier = Modifier,
    /** False under Budgets' Saving switch, which already names it. */
    showHeader: Boolean = true,
) {
    val listLabel = stringResource(R.string.goals_list)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showHeader) SectionHeader(stringResource(R.string.goals_section), Modifier.padding(top = 4.dp))
        when {
            state.error != null -> InlineErrorBanner(state.error, onRetry = { onAction(GoalsAction.Retry) })
            !state.loaded -> SkeletonList(rows = 1)
            else -> {
                QsListCard(Modifier.semantics { contentDescription = listLabel }) {
                    state.rows.forEach { row ->
                        GoalProgressRow(row, onAction)
                        QsDivider()
                    }
                    if (state.completed.isNotEmpty()) {
                        NavigationRow(
                            stringResource(R.string.goals_completed_title),
                            onClick = { onAction(GoalsAction.ShowCompleted) },
                            icon = QsIcons.CheckCircle,
                            trailing = state.completed.size.toString(),
                        )
                        QsDivider()
                    }
                    NavigationRow(stringResource(R.string.goals_new), onClick = { onAction(GoalsAction.NewGoal) }, icon = QsIcons.Plus, accent = true, showChevron = false)
                }
                if (state.rows.isEmpty()) HelperText(stringResource(R.string.goals_empty, stringResource(R.string.goal_on_paper)))
            }
        }
    }
}

/**
 * Budgets › Saving's summary: per account, "piggy $4,700.00 set aside" over the account's name, with
 * "$2,434.07 free to spend" on the right (warning icon and color below $0). Stacks at large text.
 */
@Composable
fun SetAsideSummary(accounts: List<AccountBalanceDisplay>, modifier: Modifier = Modifier) {
    if (accounts.isEmpty()) return
    val c = QsTheme.colors
    val stacked = isLargeFontScale()
    QsListCard(modifier) {
        accounts.forEachIndexed { i, a ->
            val spoken = listOfNotNull(a.title, a.setAsideText, a.detailText).joinToString(", ")
            val free = @Composable {
                a.detailText?.let { text ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (a.freeOver) Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(14.dp))
                        Text(text, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = if (a.freeOver) c.warning else c.muted)
                    }
                }
            }
            val left = @Composable { m: Modifier ->
                Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(QsIcons.Savings, contentDescription = null, tint = c.accent, modifier = Modifier.size(with(LocalDensity.current) { 16.sp.toDp() }))
                        Text(a.setAsideText.orEmpty(), style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
                    }
                    Text(a.title, style = QsTheme.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val rowModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .clearAndSetSemantics { contentDescription = spoken }
            if (stacked) {
                Column(rowModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) { left(Modifier); free() }
            } else {
                Row(rowModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    left(Modifier.weight(1f)); free()
                }
            }
            if (i < accounts.lastIndex) QsDivider()
        }
    }
}

@Composable
private fun GoalProgressRow(row: GoalRow, onAction: (GoalsAction) -> Unit) {
    BudgetProgressRow(
        row.model,
        onClick = { onAction(GoalsAction.Open(row.id)) },
        onClickLabel = stringResource(R.string.goals_open, row.model.categoryName),
    )
}

/** Every goal sheet and dialog; at most one sheet shows at a time. */
@Composable
fun GoalSheets(state: GoalsUiState, onAction: (GoalsAction) -> Unit) {
    state.detail?.let { GoalDetailSheet(it, onAction) }
    state.editor?.let { e ->
        // The paycheck list opens over the editor and hands back to it when it closes.
        val picker = state.paycheckPicker
        if (picker != null) PaycheckPickerSheet(picker, onAction) else GoalEditorSheet(e, onAction, linkPreparing = state.linkPreparing)
    }
    state.money?.let { GoalMoneySheet(it, onAction) }
    state.entry?.let { GoalEntrySheet(it, onAction) }
    if (state.showCompleted) CompletedGoalsSheet(state.completed, onAction)
    state.confirmDelete?.let { c ->
        QsConfirmDialog(
            title = stringResource(R.string.goal_delete_title, c.name),
            body = if (c.paidPurchases > 0) pluralStringResource(R.plurals.goal_delete_body_paid, c.paidPurchases, c.paidPurchases) else stringResource(R.string.goal_delete_body),
            confirmLabel = stringResource(R.string.goal_delete_confirm),
            onConfirm = { onAction(GoalsAction.ConfirmDelete) },
            onDismiss = { onAction(GoalsAction.DismissDelete) },
            destructive = true,
        )
    }
}

/** Completed goals: tap one for its sheet (and Reopen). */
@Composable
fun CompletedGoalsSheet(rows: List<GoalRow>, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(stringResource(R.string.goals_completed_title), onDismiss = { onAction(GoalsAction.DismissCompleted) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            QsListCard(rows) { GoalProgressRow(it, onAction) }
        }
    }
}

/** New / Edit goal: name, goal amount, account, amount + day of the month. One Save. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalEditorSheet(editor: GoalEditorState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true, linkPreparing: Boolean = false) {
    val form = editor.form
    val isNew = editor.goalId == null
    val change = { f: GoalForm -> onAction(GoalsAction.EditForm(f)) }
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
            )
            QsTextField(
                value = form.goalText,
                onValueChange = { change(form.copy(goalText = it, goalError = null)) },
                label = stringResource(R.string.goal_amount),
                prefix = "$",
                numeric = true,
                error = form.goalError?.asString(),
                imeAction = ImeAction.Next,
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
                ScheduleField(form, change, onAction)
                IncreaseField(form, change)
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

/** "When": a day of the month, or every N paychecks from a payer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleField(form: GoalForm, change: (GoalForm) -> Unit, onAction: (GoalsAction) -> Unit) {
    val c = QsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(stringResource(R.string.goal_when))
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QsFilterChip(
                stringResource(R.string.goal_schedule_day),
                selected = form.schedule == GoalSchedule.DayOfMonth,
                onClick = { onAction(GoalsAction.SetSchedule(GoalSchedule.DayOfMonth)) },
                role = Role.RadioButton,
            )
            QsFilterChip(
                stringResource(R.string.goal_schedule_paycheck),
                selected = form.schedule == GoalSchedule.Paycheck,
                onClick = { onAction(GoalsAction.SetSchedule(GoalSchedule.Paycheck)) },
                role = Role.RadioButton,
            )
        }
        if (form.schedule == GoalSchedule.DayOfMonth) {
            if (!form.lastDay) {
                val dayError = form.dayError?.asString()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.goal_on_day), style = QsTheme.type.body, color = c.ink)
                    QsTextField(
                        value = form.dayText,
                        onValueChange = { t -> change(form.copy(dayText = t.filter(Char::isDigit).take(2), dayError = null)) },
                        label = stringResource(R.string.goal_day_a11y),
                        showLabel = false,
                        numeric = true,
                        keyboardType = KeyboardType.Number,
                        error = dayError,
                        showErrorText = false,
                        onImeAction = { onAction(GoalsAction.SaveGoal) },
                        modifier = Modifier.width(76.dp),
                    )
                    Text(stringResource(R.string.goal_of_month), style = QsTheme.type.body, color = c.ink)
                }
                dayError?.let { FieldError(it) }
            }
            // The checkbox's own 12dp inset is pulled back so it lines up with the fields' edge.
            QsCheckboxRow(
                text = stringResource(R.string.goal_last_day),
                checked = form.lastDay,
                onCheckedChange = { change(form.withLastDay(it)) },
                modifier = Modifier.offset(x = (-12).dp),
            )
        } else {
            val paycheckLabel = stringResource(R.string.goal_paycheck)
            QsSelectField(
                label = paycheckLabel,
                value = form.paycheck?.payerName ?: stringResource(R.string.goal_paycheck_pick),
                onClick = { onAction(GoalsAction.OpenPaycheckPicker) },
                placeholder = form.paycheck == null,
                error = form.paycheckError?.asString(),
            )
            form.paycheckError?.let { FieldError(it.asString()) }
            val everyError = form.everyError?.asString()
            val every = form.everyText.trim().toIntOrNull() ?: 1
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.goal_every), style = QsTheme.type.body, color = c.ink)
                QsTextField(
                    value = form.everyText,
                    onValueChange = { t -> change(form.copy(everyText = t.filter(Char::isDigit).take(2), everyError = null)) },
                    label = stringResource(R.string.goal_every_a11y),
                    showLabel = false,
                    numeric = true,
                    keyboardType = KeyboardType.Number,
                    error = everyError,
                    showErrorText = false,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.width(76.dp),
                )
                Text(pluralStringResource(R.plurals.goal_paychecks_word, every), style = QsTheme.type.body, color = c.ink)
            }
            everyError?.let { FieldError(it) }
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

/** "Increase automatically": by a percent or a dollar amount, every N months. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IncreaseField(form: GoalForm, change: (GoalForm) -> Unit) {
    val c = QsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QsLabeledSwitch(
            label = stringResource(R.string.goal_increase),
            description = stringResource(R.string.goal_increase_description),
            checked = form.increaseOn,
            onCheckedChange = { change(form.copy(increaseOn = it, increaseError = null, increaseMonthsError = null)) },
        )
        if (!form.increaseOn) return@Column
        val percent = form.increaseKind == IncreaseKind.Percent
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QsFilterChip(
                stringResource(R.string.goal_increase_percent),
                selected = percent,
                onClick = { change(form.copy(increaseKind = IncreaseKind.Percent, increaseError = null)) },
                role = Role.RadioButton,
            )
            QsFilterChip(
                stringResource(R.string.goal_increase_amount),
                selected = !percent,
                onClick = { change(form.copy(increaseKind = IncreaseKind.Amount, increaseError = null)) },
                role = Role.RadioButton,
            )
        }
        val valueError = form.increaseError?.asString()
        val monthsError = form.increaseMonthsError?.asString()
        val months = form.increaseMonthsText.trim().toIntOrNull() ?: 1
        // Two groups that wrap as units ("By [5] %" / "every [12] months"), so a unit never leaves its field at large font.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.goal_increase_by), style = QsTheme.type.body, color = c.ink)
                QsTextField(
                    value = form.increaseText,
                    onValueChange = { change(form.copy(increaseText = it, increaseError = null)) },
                    label = stringResource(if (percent) R.string.goal_increase_by_percent_a11y else R.string.goal_increase_by_amount_a11y),
                    showLabel = false,
                    prefix = if (percent) null else "$",
                    numeric = true,
                    error = valueError,
                    showErrorText = false,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.width(if (percent) 76.dp else 112.dp),
                )
                if (percent) Text("%", style = QsTheme.type.body, color = c.ink)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.goal_increase_every), style = QsTheme.type.body, color = c.ink)
                QsTextField(
                    value = form.increaseMonthsText,
                    onValueChange = { t -> change(form.copy(increaseMonthsText = t.filter(Char::isDigit).take(3), increaseMonthsError = null)) },
                    label = stringResource(R.string.goal_increase_months_a11y),
                    showLabel = false,
                    numeric = true,
                    keyboardType = KeyboardType.Number,
                    error = monthsError,
                    showErrorText = false,
                    modifier = Modifier.width(76.dp),
                )
                Text(pluralStringResource(R.plurals.goal_months_word, months), style = QsTheme.type.body, color = c.ink)
            }
        }
        valueError?.let { FieldError(it) }
        monthsError?.let { FieldError(it) }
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

/** "From account": plain text when there's one choice, a pick-one list otherwise. */
@Composable
private fun AccountField(editor: GoalEditorState, change: (GoalForm) -> Unit, onLink: () -> Unit) {
    val form = editor.form
    val accounts = editor.accounts
    val single = accounts.singleOrNull()?.takeIf { it.id == form.accountId && !it.unavailable }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel(stringResource(R.string.goal_account))
        when {
            // Editing a goal whose bank was removed, with nothing else to pick: it can still be renamed.
            accounts.isEmpty() -> {
                InfoNote(stringResource(R.string.goal_no_accounts), QsIcons.Bank)
                QsTextButton(stringResource(R.string.goal_link_account), onLink, icon = QsIcons.Plus, modifier = Modifier.offset(x = (-12).dp))
            }
            single != null -> Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(single.title, style = QsTheme.type.bodyMedium, color = QsTheme.colors.ink)
                single.subtitle?.let { Text(it, style = QsTheme.type.caption, color = QsTheme.colors.muted) }
            }
            else -> QsListCard(accounts) { a ->
                OptionRow(
                    title = a.title,
                    subtitle = if (a.unavailable) stringResource(R.string.goal_account_unavailable) else a.subtitle,
                    selected = a.id == form.accountId,
                    onClick = { change(form.withAccount(a.id)) },
                )
            }
        }
        when {
            form.accountError != null -> FieldError(form.accountError.asString())
            // Flush with the label and the account text above (HelperText's inset is for text under a field).
            accounts.isNotEmpty() -> Text(stringResource(R.string.goal_on_paper), style = QsTheme.type.caption, color = QsTheme.colors.muted)
        }
    }
}

/** The goal sheet: progress, what's next, the main actions, history. */
@Composable
fun GoalDetailSheet(detail: GoalDetailState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = detail.name,
        subtitle = when {
            detail.paused -> stringResource(R.string.goal_saving_paused)
            else -> detail.accountText?.let { stringResource(R.string.goal_in_account, it) } ?: stringResource(R.string.goal_no_account)
        },
        onDismiss = { onAction(GoalsAction.DismissDetail) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Progress(detail)
            detail.increaseText?.let { InfoNote(it, QsIcons.Sync) }
            Actions(detail, onAction)
            History(detail, onAction)
        }
    }
}

@Composable
private fun Progress(detail: GoalDetailState) {
    val c = QsTheme.colors
    // One TalkBack stop.
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = detail.accessibilityText },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(detail.savedText) }
                withStyle(SpanStyle(color = c.muted)) { append(" ${detail.ofText}") }
            },
            style = QsTheme.type.monthTitle.copy(fontFeatureSettings = TabularNumbers),
        )
        BudgetProgressBar(progress = detail.progress, over = false, label = detail.barLabel, stateDescription = detail.barState, height = 8.dp)
        if (detail.reached) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(QsIcons.CheckCircle, contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                Text(detail.progressLine, style = QsTheme.type.bodyStrong, color = c.accent)
            }
        } else {
            Text(detail.progressLine, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = c.muted)
        }
    }
}

/**
 * Saving: Add money (primary) + Take money out, then Edit / Mark complete. Reached: Mark complete is the
 * next step (primary) + Take money out, then Edit / Add money. Completed: Reopen, then Edit.
 */
@Composable
private fun Actions(detail: GoalDetailState, onAction: (GoalsAction) -> Unit) {
    val large = isLargeFontScale()
    val markComplete = stringResource(R.string.goal_mark_complete)
    val takeOut = stringResource(R.string.goal_take_out)
    val addMoney = stringResource(R.string.goal_add_money)
    val completeNote = detail.freesText?.let { stringResource(R.string.goal_mark_complete_note, it) } ?: stringResource(R.string.goal_mark_complete_note_empty)
    val pair = @Composable { primary: @Composable (Modifier) -> Unit, secondary: (@Composable (Modifier) -> Unit)? ->
        if (large || secondary == null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { primary(Modifier.fillMaxWidth()); secondary?.invoke(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { primary(Modifier.weight(1f)); secondary(Modifier.weight(1f)) }
        }
    }
    val takeOutButton = @Composable { m: Modifier ->
        QsSecondaryButton(takeOut, { onAction(GoalsAction.TakeOut) }, m, icon = FeatureIcons.Minus, enabled = detail.canTakeOut)
    }
    when {
        detail.completed -> pair({ m -> QsPrimaryButton(stringResource(R.string.goal_reopen), { onAction(GoalsAction.Reopen) }, m, icon = QsIcons.Sync, size = QsButtonSize.Medium) }, null)
        detail.reached -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            pair({ m -> QsPrimaryButton(markComplete, { onAction(GoalsAction.MarkComplete) }, m, icon = QsIcons.Check, size = QsButtonSize.Medium) }, takeOutButton)
            HelperText(completeNote)
            // Spent it? Paying for the purchase from this goal leaves it out of budgets (Transactions › purchase).
            HelperText(stringResource(R.string.goal_reached_pay_hint), Modifier.padding(top = 4.dp))
        }
        else -> pair({ m -> QsPrimaryButton(addMoney, { onAction(GoalsAction.AddMoney) }, m, icon = QsIcons.Plus, size = QsButtonSize.Medium) }, takeOutButton)
    }
    QsListCard {
        if (detail.paused) {
            NavigationRow(stringResource(R.string.goal_pick_account), onClick = { onAction(GoalsAction.Edit) }, icon = QsIcons.Bank, accent = true)
            QsDivider()
        }
        NavigationRow(stringResource(R.string.goal_edit), onClick = { onAction(GoalsAction.Edit) }, icon = QsIcons.Edit)
        when {
            detail.completed -> {}
            detail.reached -> {
                QsDivider()
                NavigationRow(addMoney, onClick = { onAction(GoalsAction.AddMoney) }, icon = QsIcons.Plus, showChevron = false)
            }
            else -> {
                QsDivider()
                NavigationRow(markComplete, onClick = { onAction(GoalsAction.MarkComplete) }, icon = QsIcons.CheckCircle, subtitle = completeNote, showChevron = false)
            }
        }
    }
}

@Composable
private fun History(detail: GoalDetailState, onAction: (GoalsAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(R.string.goal_history))
        when {
            detail.historyError != null -> InlineErrorBanner(detail.historyError, onRetry = { onAction(GoalsAction.Open(detail.goalId)) })
            detail.historyLoading -> SkeletonList(rows = 3)
            detail.history.isEmpty() -> HelperText(stringResource(R.string.goal_history_empty))
            else -> QsListCard {
                detail.history.forEachIndexed { i, row ->
                    if (i > 0) QsDivider()
                    HistoryItem(row, onOpen = { onAction(GoalsAction.OpenEntry(row.id)) }, enabled = !detail.completed)
                }
                if (detail.historyMore > 0) {
                    QsDivider()
                    NavigationRow(
                        stringResource(R.string.goal_history_show_all, detail.historyMore),
                        onClick = { onAction(GoalsAction.ShowAllHistory) },
                        trailingIcon = QsIcons.ChevronDown,
                    )
                }
            }
        }
    }
}

/** One ledger line; tapping it offers "Remove this entry" (not while it's still saving, or on a completed goal). */
@Composable
private fun HistoryItem(row: HistoryRow, onOpen: () -> Unit, enabled: Boolean) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val clickable = enabled && !row.pending
    val openLabel = stringResource(R.string.goal_entry_open, row.title)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (clickable) Modifier.clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpen) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = row.accessibilityText }
            .padding(start = 16.dp, end = if (clickable) 6.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val amount = @Composable { MoneyText(row.amount, style = QsTheme.type.bodyMedium, color = if (row.added) c.ink else c.muted) }
            if (large) {
                Text(row.title, style = QsTheme.type.bodyMedium, color = c.ink)
                amount()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.title, style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                    amount()
                }
            }
            Text(listOfNotNull(row.date, row.note).joinToString(" · "), style = QsTheme.type.caption, color = c.muted)
        }
        if (clickable) Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

/** One history line: what it was, and "Remove this entry" (undoable from the snackbar). */
@Composable
fun GoalEntrySheet(entry: EntrySheetState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    val r = entry.row
    FeatureSheet(
        title = "${r.title} ${r.amount}",
        subtitle = listOfNotNull(r.date, r.note).joinToString(" · "),
        onDismiss = { onAction(GoalsAction.DismissEntry) },
        asSheet = asSheet,
    ) {
        QsListCard {
            NavigationRow(
                stringResource(R.string.goal_entry_remove),
                onClick = { onAction(GoalsAction.RemoveEntry) },
                icon = QsIcons.Trash,
                subtitle = stringResource(R.string.goal_entry_remove_note, entry.goalName),
                showChevron = false,
            )
        }
    }
}

/** Add money / Take money out: amount + optional note. */
@Composable
fun GoalMoneySheet(money: GoalMoneyState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    val amount = money.amountLabel
    FeatureSheet(
        title = stringResource(if (money.takeOut) R.string.goal_take_title else R.string.goal_add_title, money.goalName),
        onDismiss = { onAction(GoalsAction.DismissMoney) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                when {
                    amount == null -> stringResource(if (money.takeOut) R.string.goal_take_out else R.string.goal_add_money)
                    money.takeOut -> stringResource(R.string.goal_money_take_button, amount)
                    else -> stringResource(R.string.goal_money_add_button, amount)
                },
                onClick = { onAction(GoalsAction.SaveMoney) },
                loading = money.saving,
                loadingText = stringResource(R.string.goal_saving),
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                QsTextField(
                    value = money.amountText,
                    onValueChange = { onAction(GoalsAction.MoneyAmount(it)) },
                    label = stringResource(R.string.goal_money_amount),
                    prefix = "$",
                    numeric = true,
                    error = money.error?.asString(),
                    imeAction = ImeAction.Next,
                )
                if (money.error == null) {
                    HelperText(if (money.takeOut) stringResource(R.string.goal_take_hint, money.savedText) else stringResource(R.string.goal_on_paper))
                }
                if (money.takeOut) {
                    QsTextButton(
                        stringResource(R.string.goal_take_all, money.savedShort),
                        onClick = { onAction(GoalsAction.TakeOutAll) },
                        modifier = Modifier.offset(x = (-12).dp),
                    )
                }
            }
            QsTextField(
                value = money.note,
                onValueChange = { onAction(GoalsAction.MoneyNote(it)) },
                label = stringResource(R.string.goal_money_note),
                placeholder = stringResource(R.string.goal_money_note_placeholder),
                onImeAction = { onAction(GoalsAction.SaveMoney) },
            )
        }
    }
}
