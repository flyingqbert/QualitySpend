package com.qualityspend.app.feature.goals

import com.qualityspend.shared.display.GoalRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.icons.QsIcons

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
    GoalReachedHaptic(state)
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

/**
 * A confirm haptic when a goal reaches its target while the screen is up (money added, a contribution).
 * The first loaded list is the baseline, so opening a screen with reached goals stays quiet.
 */
@Composable
private fun GoalReachedHaptic(state: GoalsUiState) {
    val haptics = rememberQsHaptics()
    val reached = if (state.loaded) state.rows.filter { it.model.done }.map { it.id }.toSet() else null
    val seen = remember { arrayOfNulls<Set<String>>(1) }
    LaunchedEffect(reached) {
        if (reached == null) return@LaunchedEffect
        val before = seen[0]
        if (before != null && (reached - before).isNotEmpty()) haptics.confirm()
        seen[0] = reached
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

/** One history line: what it was, and "Remove this entry" (undoable from the snackbar). */
@Composable
fun GoalEntrySheet(entry: EntrySheetState, onAction: (GoalsAction) -> Unit, asSheet: Boolean = true) {
    val r = entry.row
    FeatureSheet(
        title = "${r.title} ${r.amount}",
        subtitle = r.caption,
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
                    autoFocus = asSheet,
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
                // Done saves like the button once the amount is good; otherwise it only hides the keyboard.
                onImeAction = { if (money.amountLabel != null) onAction(GoalsAction.SaveMoney) },
            )
        }
    }
}
