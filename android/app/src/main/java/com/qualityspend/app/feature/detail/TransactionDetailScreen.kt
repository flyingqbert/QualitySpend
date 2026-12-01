package com.qualityspend.app.feature.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryFormFields
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.NeedsReviewChip
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.PendingChip
import com.qualityspend.app.ui.designsystem.components.QsAddChip
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import com.qualityspend.app.ui.designsystem.components.QsToggleChip
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.PaidFromGoal
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun TransactionDetailRoute(
    onBack: () -> Unit,
    onOpenSplit: (transactionId: String) -> Unit,
    vm: TransactionDetailViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(TransactionDetailAction.MessageShown) }, onUndo = { vm.onAction(TransactionDetailAction.Undo(it)) })
    // Queue empty: go back (the last confirmation is already in the app-wide snackbar).
    LaunchedEffect(state.finished) { if (state.finished) onBack() }
    TransactionDetailScreen(state, vm::onAction, onBack, onOpenSplit)
    if (state.categoryPickerOpen) AllCategoriesSheet(state, vm::onAction)
    state.newCategory?.let { NewCategorySheet(state, vm::onAction) }
    state.newLabel?.let { NewLabelSheet(it, vm::onAction) }
    if (state.goalPickerOpen) GoalPickerSheet(state, vm::onAction)
    state.moneyLeft?.let { MoneyLeftSheet(it, vm::onAction) }
}

/** m-txn-detail. Stateless. */
@Composable
fun TransactionDetailScreen(
    state: TransactionDetailUiState,
    onAction: (TransactionDetailAction) -> Unit,
    onBack: () -> Unit,
    onOpenSplit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().imePadding()) {
        QsTopBar(stringResource(R.string.detail_title), onBack = onBack, backLabel = stringResource(R.string.detail_back)) {
            if (state.needsReview) NeedsReviewChip(large = true)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when {
                state.loading -> SkeletonList(rows = 4)
                state.error != null -> ErrorState(state.error, onRetry = { onAction(TransactionDetailAction.Retry) })
                else -> DetailBody(state, onAction, onOpenSplit)
            }
        }
        if (state.needsReview && !state.loading) {
            QsBottomActionBar {
                QsPrimaryButton(
                    stringResource(R.string.detail_mark_reviewed),
                    onClick = { onAction(TransactionDetailAction.MarkReviewed) },
                    icon = QsIcons.Check,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (state.remainingAfter > 0) pluralStringResource(R.plurals.detail_next, state.remainingAfter, state.remainingAfter)
                    else stringResource(R.string.detail_last),
                    style = QsTheme.type.caption,
                    color = QsTheme.colors.muted,
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailBody(state: TransactionDetailUiState, onAction: (TransactionDetailAction) -> Unit, onOpenSplit: (String) -> Unit) {
    val c = QsTheme.colors
    // Summary
    QsCard {
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.merchant, style = QsTheme.type.detailTitle, color = c.ink, modifier = Modifier.weight(1f).semantics { heading() })
                MoneyText(state.amount, style = QsTheme.type.detailTitle, muted = state.pending)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.meta + " · " + stringResource(if (state.pending) R.string.detail_pending else R.string.detail_posted),
                    style = QsTheme.type.small,
                    color = c.muted,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.pending) PendingChip()
            }
        }
    }

    // Category: one tap files it (and advances when reviewing).
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldLabel(stringResource(R.string.detail_category), Modifier.weight(1f).semantics { heading() })
            state.categorySource?.let { Text(it.asString(), style = QsTheme.type.caption, color = c.muted) }
        }
        if (state.isSplit) {
            SplitSummary(state, onOpenSplit)
        } else {
            if (state.needsReview) Text(stringResource(R.string.detail_category_hint_review), style = QsTheme.type.caption, color = c.muted)
            // Above the list: tapping a category files it and moves on, so this has to be set first.
            state.ruleText?.let { RuleCheckbox(it, state.alwaysRule) { on -> onAction(TransactionDetailAction.SetAlwaysRule(on)) } }
            CategoryPickerList(
                options = state.categoryOptions,
                onPick = { onAction(TransactionDetailAction.PickCategory(it.id)) },
                onNewCategory = { onAction(TransactionDetailAction.OpenNewCategory) },
                onMoreCategories = if (state.hasMoreCategories) ({ onAction(TransactionDetailAction.OpenCategoryPicker) }) else null,
            )
        }
        state.overBudgetNote?.let { OverByText(it, style = QsTheme.type.caption) }
    }

    // Labels
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(stringResource(R.string.detail_labels), Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.labels.forEach { l -> QsToggleChip(l.name, l.checked, onCheckedChange = { onAction(TransactionDetailAction.ToggleLabel(l.id)) }) }
            QsAddChip(stringResource(R.string.detail_add_label), onClick = { onAction(TransactionDetailAction.OpenNewLabel) })
        }
    }

    // Split entry, and "Paid from savings" (open purchase, tap the row, tap a goal)
    val savingsRow = state.paidFrom != null || state.canPayFromSavings
    if (!state.isSplit || savingsRow) {
        QsListCard {
            if (!state.isSplit) {
                NavigationRow(
                    title = stringResource(R.string.detail_split),
                    subtitle = stringResource(R.string.detail_split_caption, state.amount),
                    icon = QsIcons.Split,
                    onClick = { onOpenSplit(state.id) },
                )
                if (savingsRow) QsDivider()
            }
            val paid = state.paidFrom
            if (paid != null) {
                PaidFromSavingsRow(paid, onRemove = { onAction(TransactionDetailAction.RemovePaidFrom) })
            } else if (state.canPayFromSavings) {
                NavigationRow(
                    title = stringResource(R.string.detail_paid_from_savings),
                    subtitle = stringResource(R.string.detail_paid_from_savings_caption),
                    icon = QsIcons.Savings,
                    onClick = { onAction(TransactionDetailAction.OpenGoalPicker) },
                )
            }
        }
    }

    // Note
    QsTextField(
        value = state.note,
        onValueChange = { onAction(TransactionDetailAction.NoteChanged(it)) },
        label = stringResource(R.string.detail_note),
        placeholder = stringResource(R.string.detail_note_placeholder),
        onImeAction = { onAction(TransactionDetailAction.SaveNote) },
    )
}

/** "Paid from Couch", "$212.63 · Left out of budgets", with Remove (stacked at large font sizes). */
@Composable
private fun PaidFromSavingsRow(row: PaidFromRow, onRemove: () -> Unit) {
    val c = QsTheme.colors
    val text = @Composable { m: Modifier ->
        Row(m.semantics(mergeDescendants = true) { contentDescription = row.accessibilityText }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(QsIcons.Savings, contentDescription = null, tint = c.ink, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(stringResource(R.string.detail_paid_caption, row.amountText), style = QsTheme.type.caption, color = c.muted)
            }
        }
    }
    val button = @Composable {
        QsTextButton(
            stringResource(if (row.pending) R.string.detail_paid_saving else R.string.detail_paid_remove),
            onClick = onRemove,
            enabled = !row.pending,
            accessibilityLabel = stringResource(R.string.detail_paid_remove_label, row.goalName),
        )
    }
    if (isLargeFontScale()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)) {
            text(Modifier.fillMaxWidth())
            Row(Modifier.padding(start = 20.dp)) { button() }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            text(Modifier.weight(1f))
            button()
        }
    }
}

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

@Composable
private fun SplitSummary(state: TransactionDetailUiState, onOpenSplit: (String) -> Unit) {
    val c = QsTheme.colors
    QsListCard {
        state.splitLines.forEach { (name, amount) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                MoneyText(amount)
            }
            QsDivider()
        }
        NavigationRow(title = stringResource(R.string.detail_split_edit), icon = QsIcons.Split, onClick = { onOpenSplit(state.id) })
    }
}

@Composable
private fun RuleCheckbox(text: UiText, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = QsTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.muted, checkmarkColor = c.onAccent),
            modifier = Modifier.padding(12.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(text.asString(), style = QsTheme.type.bodyMedium, color = c.ink)
            Text(stringResource(R.string.detail_rule_help), style = QsTheme.type.caption, color = c.muted)
        }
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
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryPickerList(
                options = state.allCategoryOptions,
                onPick = { onAction(TransactionDetailAction.PickCategory(it.id)) },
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
            onImeAction = { onAction(TransactionDetailAction.SaveNewLabel) },
        )
    }
}

/** Detail state for a sample transaction (previews, Paparazzi). */
fun previewDetailState(
    id: String = "txn-chipotle",
    data: FakeQualitySpendData = FakeQualitySpendData(),
    local: DetailLocal = DetailLocal(),
    /** Shows it paid from this goal (amount: what the goal gave, at most what it saved). */
    paidFrom: PaidFromGoal? = null,
    goals: List<com.qualityspend.shared.model.SavingsGoal> = data.goals,
): TransactionDetailUiState {
    val t = data.transactions.first { it.id == id }.let { if (paidFrom != null) it.copy(paidFromGoal = paidFrom) else it }
    return transactionDetailUiState(
        t, data.categories, data.labels, data.transactions.count { it.needsReview },
        data.connections.flatMap { it.accounts }, data.budget, local, categoryUsage(data.transactions), goals,
    )
}

@Preview(widthDp = 390, heightDp = 1200)
@Composable
private fun DetailPreview() {
    QualitySpendTheme { TransactionDetailScreen(previewDetailState(), {}, {}, {}) }
}
