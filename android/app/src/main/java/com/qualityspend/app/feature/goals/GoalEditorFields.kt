package com.qualityspend.app.feature.goals

import kotlinx.coroutines.flow.filter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.FieldError
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsSelectField
import com.qualityspend.app.ui.designsystem.components.QsCheckboxRow
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.IncreaseKind

/** "When": a day of the month, or every N paychecks from a payer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScheduleField(form: GoalForm, change: (GoalForm) -> Unit, onAction: (GoalsAction) -> Unit, onDone: () -> Unit = {}) {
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
                        onValueChange = { t -> change(form.copy(dayText = t, dayError = null)) },
                        clean = digits(2),
                        label = stringResource(R.string.goal_day_a11y),
                        showLabel = false,
                        numeric = true,
                        keyboardType = KeyboardType.Number,
                        error = dayError,
                        showErrorText = false,
                        onImeAction = onDone,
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
                    onValueChange = { t -> change(form.copy(everyText = t, everyError = null)) },
                    clean = digits(2),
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

/** "Increase automatically": by a percent or a dollar amount, every N months. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IncreaseField(form: GoalForm, change: (GoalForm) -> Unit, onDone: () -> Unit = {}) {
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
                    onValueChange = { t -> change(form.copy(increaseMonthsText = t, increaseMonthsError = null)) },
                    clean = digits(3),
                    label = stringResource(R.string.goal_increase_months_a11y),
                    showLabel = false,
                    numeric = true,
                    keyboardType = KeyboardType.Number,
                    error = monthsError,
                    showErrorText = false,
                    onImeAction = onDone,
                    modifier = Modifier.width(76.dp),
                )
                Text(pluralStringResource(R.plurals.goal_months_word, months), style = QsTheme.type.body, color = c.ink)
            }
        }
        valueError?.let { FieldError(it) }
        monthsError?.let { FieldError(it) }
    }
}

/** "From account": plain text when there's one choice, a pick-one list otherwise. */
@Composable
internal fun AccountField(editor: GoalEditorState, change: (GoalForm) -> Unit, onLink: () -> Unit) {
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

/** Whole numbers of up to [max] digits. */
private fun digits(max: Int): (String) -> String = { it.filter(Char::isDigit).take(max) }
