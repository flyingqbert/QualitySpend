package com.qualityspend.app.feature.rules

import androidx.compose.ui.layout.FirstBaseline
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import com.qualityspend.app.ui.designsystem.components.PickerList
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryOption
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LabelChip
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsSelectField
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsSearchField
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.QsToggleChip
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.qsSwitchColors
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.RuleField

@Composable
fun RulesRoute(onBack: () -> Unit, vm: RulesViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(RulesAction.MessageShown) })
    RulesScreen(state, vm::onAction, onBack)
    state.editor?.let { model ->
        RuleEditorSheet(model, vm::onAction)
        if (model.editor.confirmDelete) {
            QsConfirmDialog(
                title = stringResource(R.string.rule_delete_confirm_title),
                body = stringResource(R.string.rule_delete_confirm_body, model.editor.value.ifBlank { "…" }),
                confirmLabel = stringResource(R.string.rule_delete),
                onConfirm = { vm.onAction(RulesAction.ConfirmDelete) },
                onDismiss = { vm.onAction(RulesAction.CancelDelete) },
                dismissLabel = stringResource(R.string.common_cancel),
            )
        }
    }
}

/** m-rules. Stateless. */
@Composable
fun RulesScreen(state: RulesUiState, onAction: (RulesAction) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.rules_title), onBack = onBack, backLabel = stringResource(R.string.rules_back)) {
            // Reordering a filtered list would hide where a rule lands, so Reorder waits for a cleared search.
            if (state.rules.size > 1 && !state.searching) {
                QsTextButton(stringResource(if (state.reordering) R.string.common_done else R.string.common_reorder), { onAction(RulesAction.ToggleReorder) })
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.showsSearch && state.error == null) {
                QsSearchField(
                    value = state.query,
                    onValueChange = { onAction(RulesAction.Search(it)) },
                    placeholder = stringResource(R.string.rules_search_placeholder),
                    label = stringResource(R.string.rules_search_label),
                )
            }
            HelperText(stringResource(R.string.rules_intro))
            when {
                state.loading -> SkeletonList(rows = 3)
                state.error != null -> ErrorState(state.error, onRetry = { onAction(RulesAction.Retry) })
                state.rules.isEmpty() -> EmptyState(
                    title = stringResource(R.string.rules_empty_title),
                    body = stringResource(R.string.rules_empty_body),
                    icon = QsIcons.Rules,
                    actionLabel = stringResource(R.string.rules_add),
                    onAction = { onAction(RulesAction.Add) },
                )
                else -> {
                    state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(RulesAction.Retry) }) }
                    val listLabel = stringResource(R.string.rules_list)
                    // One width for every number, fitted to the longest ("24"), so numbers never wrap and rows line up.
                    val numberStyle = QsTheme.type.captionStrong.copy(fontFeatureSettings = TabularNumbers)
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val numberWidth = with(density) {
                        measurer.measure(state.rules.size.toString(), numberStyle).size.width.toDp()
                    }
                    val shown = state.shownRules
                    if (state.searching && shown.isNotEmpty()) {
                        Text(
                            pluralStringResource(R.plurals.rules_search_count, state.rules.size, shown.size, state.rules.size),
                            style = QsTheme.type.small,
                            color = QsTheme.colors.muted,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (shown.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.rules_search_none_title),
                            body = stringResource(R.string.rules_search_none_body, state.query.trim()),
                            icon = QsIcons.Search,
                            actionLabel = stringResource(R.string.rules_search_clear),
                            onAction = { onAction(RulesAction.Search("")) },
                        )
                    } else {
                        QsListCard(shown, Modifier.semantics { contentDescription = listLabel }) { rule ->
                            RuleRow(rule, state.reordering, onAction, numberWidth, numberStyle)
                        }
                    }
                    QsSecondaryButton(stringResource(R.string.rules_add), { onAction(RulesAction.Add) }, icon = QsIcons.Plus, emphasis = true, modifier = Modifier.fillMaxWidth())
                    // Run all rules runs every rule, not just the ones a search shows, so it waits for a cleared search.
                    if (!state.searching) {
                        QsSecondaryButton(
                            stringResource(R.string.rules_run_all),
                            { onAction(RulesAction.RunAll) },
                            icon = QsIcons.Sync,
                            loading = state.runningAll,
                            loadingText = stringResource(R.string.rules_running),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HelperText(stringResource(R.string.rules_run_all_help))
                        HelperText(stringResource(R.string.rules_footer))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RuleRow(rule: RuleRowModel, reordering: Boolean, onAction: (RulesAction) -> Unit, numberWidth: Dp, numberStyle: TextStyle) {
    val c = QsTheme.colors
    val target = rule.categoryName ?: rule.labels.joinToString().ifEmpty { stringResource(R.string.rules_no_category) }
    val name = stringResource(R.string.rules_enabled_a11y, rule.number, rule.condition, target)
    val editLabel = stringResource(R.string.rules_edit_a11y, rule.number)
    val up = stringResource(R.string.common_move_up_named, name)
    val down = stringResource(R.string.common_move_down_named, name)
    val moves = buildList {
        if (rule.canMoveUp) add(CustomAccessibilityAction(stringResource(R.string.common_move_up)) { onAction(RulesAction.Move(rule.id, -1)); true })
        if (rule.canMoveDown) add(CustomAccessibilityAction(stringResource(R.string.common_move_down)) { onAction(RulesAction.Move(rule.id, 1)); true })
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "${rule.number}",
            style = numberStyle,
            color = c.muted,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.End,
            // On the rule's first line (shares its baseline), not centred on the whole card.
            modifier = Modifier.width(numberWidth).alignBy(FirstBaseline).clearAndSetSemantics { },
        )
        // The rule's text opens the editor (like Manage categories rows); the switch stays its own target.
        Column(
            Modifier
                .weight(1f)
                .alignBy(FirstBaseline)
                .heightIn(min = 48.dp)
                .then(if (!reordering) Modifier.clickable(role = Role.Button, onClickLabel = editLabel) { onAction(RulesAction.Edit(rule.id)) } else Modifier)
                .semantics(mergeDescendants = true) { customActions = moves },
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            Text(rule.condition, style = QsTheme.type.bodyMedium, color = if (rule.enabled) c.ink else c.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Icon(QsIcons.ArrowRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
                Text(rule.categoryName ?: stringResource(R.string.rules_no_category), style = QsTheme.type.small, color = c.muted)
                rule.labels.forEach { LabelChip(it) }
            }
        }
        if (reordering) {
            QsIconButton(FeatureIcons.ChevronUp, up, { onAction(RulesAction.Move(rule.id, -1)) }, enabled = rule.canMoveUp, tint = if (rule.canMoveUp) c.ink else c.hairline)
            QsIconButton(QsIcons.ChevronDown, down, { onAction(RulesAction.Move(rule.id, 1)) }, enabled = rule.canMoveDown, tint = if (rule.canMoveDown) c.ink else c.hairline)
        } else {
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .toggleable(value = rule.enabled, role = Role.Switch, onValueChange = { onAction(RulesAction.SetEnabled(rule.id, it)) })
                    .semantics { contentDescription = name }
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(checked = rule.enabled, onCheckedChange = null, colors = qsSwitchColors())
            }
            QsIconButton(QsIcons.Edit, editLabel, { onAction(RulesAction.Edit(rule.id)) }, tint = c.muted)
        }
    }
}

/** Add / edit rule: When <field> <operator> <value> → Then <category> + <labels>; on/off; apply to past. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleEditorSheet(model: RuleEditorModel, onAction: (RulesAction) -> Unit, asSheet: Boolean = true) {
    val e = model.editor
    val change = { ne: RuleEditor -> onAction(RulesAction.EditorChange(ne)) }
    // The category list is its own step inside the sheet, so the editor stays one screen tall however many categories exist.
    var pickingCategory by remember { mutableStateOf(false) }
    FeatureSheet(
        title = stringResource(if (e.ruleId == null) R.string.rule_new_title else R.string.rule_edit_title),
        onDismiss = { onAction(RulesAction.Dismiss) },
        asSheet = asSheet,
        footer = if (pickingCategory) null else ({
            QsPrimaryButton(stringResource(R.string.rule_save), { onAction(RulesAction.Save) }, loading = e.saving, modifier = Modifier.fillMaxWidth())
            if (e.ruleId != null) {
                QsTextButton(stringResource(R.string.rule_delete), { onAction(RulesAction.RequestDelete) }, icon = QsIcons.Trash, muted = true, modifier = Modifier.fillMaxWidth())
            }
        }),
    ) {
        if (pickingCategory) {
            val none = CategoryOption(null, stringResource(R.string.rules_no_category), selected = e.categoryId == null)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    QsIconButton(QsIcons.ChevronLeft, stringResource(R.string.rule_pick_back), { pickingCategory = false })
                    Text(stringResource(R.string.rule_pick_category), style = QsTheme.type.cardTitle, color = QsTheme.colors.ink, modifier = Modifier.semantics { heading() })
                }
                CategoryPickerList(model.categoryOptions + none, onPick = { o -> change(e.copy(categoryId = o.id)); pickingCategory = false })
            }
            return@FeatureSheet
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.rule_when), style = QsTheme.type.cardTitle, color = QsTheme.colors.ink, modifier = Modifier.semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.rule_field))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RuleField.entries.forEach { f -> QsFilterChip(f.label, e.field == f, { change(e.copy(field = f)) }) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.rule_operator))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    model.operators.forEach { op -> QsFilterChip(op.label, e.op == op, { change(e.copy(op = op)) }) }
                }
            }
            if (e.field == RuleField.Account) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FieldLabel(stringResource(R.string.rule_value_account))
                    PickerList(model.accounts, onPick = { o -> change(e.copy(value = o.id)) })
                    e.valueError?.let { Text(it.asString(), style = QsTheme.type.captionMedium, color = QsTheme.colors.ink) }
                }
            } else {
                QsTextField(
                    value = e.value,
                    onValueChange = { change(e.copy(value = it)) },
                    label = stringResource(R.string.rule_value),
                    placeholder = stringResource(if (e.field == RuleField.Amount) R.string.rule_value_amount_placeholder else R.string.rule_value_text_placeholder),
                    prefix = if (e.field == RuleField.Amount) "$" else null,
                    numeric = e.field == RuleField.Amount,
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    error = e.valueError?.asString(),
                    imeAction = ImeAction.Done,
                    onImeAction = { if (e.canSave) onAction(RulesAction.Save) },
                    // A new rule's value is the one thing to type (field and operator have defaults).
                    autoFocus = asSheet && e.ruleId == null && e.value.isEmpty(),
                )
            }
            QsDivider()
            Text(stringResource(R.string.rule_then), style = QsTheme.type.cardTitle, color = QsTheme.colors.ink, modifier = Modifier.semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.rule_category))
                val chosen = model.categoryOptions.firstOrNull { it.selected }?.name ?: stringResource(R.string.rules_no_category)
                val categoryLabel = stringResource(R.string.rule_category)
                QsSelectField(label = categoryLabel, value = chosen, onClick = { pickingCategory = true })
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(stringResource(R.string.rule_labels))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    model.labels.forEach { l ->
                        QsToggleChip(l.name, l.checked, onCheckedChange = { on -> change(e.copy(labelIds = if (on) e.labelIds + l.id else e.labelIds - l.id)) })
                    }
                }
                e.thenError?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(QsIcons.Warning, contentDescription = null, tint = QsTheme.colors.ink, modifier = Modifier.size(14.dp))
                        Text(it.asString(), style = QsTheme.type.captionMedium, color = QsTheme.colors.ink)
                    }
                }
            }
            QsDivider()
            QsLabeledSwitch(stringResource(R.string.rule_enabled), e.enabled, { change(e.copy(enabled = it)) }, Modifier.fillMaxWidth())
            QsLabeledSwitch(
                stringResource(R.string.rule_apply_past),
                e.applyToPast,
                { change(e.copy(applyToPast = it)) },
                Modifier.fillMaxWidth(),
                description = stringResource(R.string.rule_apply_past_hint),
            )
        }
    }
}

fun previewRulesState(data: FakeQualitySpendData = FakeQualitySpendData(), editor: RuleEditor? = null): RulesUiState =
    rulesUiState(Loadable(data.rules), data.categories, data.labels, data.connections.flatMap { it.accounts }, editor = editor)

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun RulesPreview() {
    QualitySpendTheme { RulesScreen(previewRulesState(), {}, {}) }
}
