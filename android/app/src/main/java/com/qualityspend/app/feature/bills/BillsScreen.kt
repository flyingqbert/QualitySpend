package com.qualityspend.app.feature.bills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.TalkBackFocus
import com.qualityspend.app.ui.designsystem.components.rememberTalkBackFocus
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.model.BillKind

/**
 * Budgets › Bills: the month's bill cards in their fixed places (two across; one at large text), suggested ones under them,
 * withholding, and the month's math once there's a "Balance before". Tapping a card opens its sheet. Goes inside the
 * Budgets scroll column, under the month switcher.
 */
@Composable
fun BillsContent(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    when {
        state.loading -> SkeletonList(rows = 6)
        state.error != null -> ErrorState(state.error, onRetry = { onAction(BillsAction.Retry) })
        else -> {
            val focus = rememberTalkBackFocus()
            FocusNewCard(state, focus)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BillsSection(state, onAction, focus)
                // A past month's lock sits above Withholding (it also locks withholding and "Balance before").
                if (state.lockable) LockButton(state, onAction)
                WithholdingSection(state, onAction)
                if (!state.locked) BalanceBeforeField(state, onAction)
                // The math needs this month's "Balance before" (imported months have one; new months, once it's typed).
                if (state.balanceBefore != null && state.left != null) {
                    MonthMath(state.balanceBefore, state.billsTotal, state.withholdingTotal, state.left, state.leftNegative)
                }
            }
        }
    }
}

private const val ADD_BILL = "add-bill"
private fun cardKey(typeId: String) = "card-$typeId"
private fun suggestionKey(key: String) = "suggestion-$key"

/** TalkBack goes to the new card when the sheet that opened by adding it closes. */
@Composable
private fun FocusNewCard(state: BillsUiState, focus: TalkBackFocus) {
    val open = state.sheet?.takeIf { it.setup != null }?.typeId
    var last by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open == null) last?.let { focus.moveTo(cardKey(it)) }
        last = open
    }
}

@Composable
private fun BillsSection(state: BillsUiState, onAction: (BillsAction) -> Unit, focus: TalkBackFocus) {
    val addBill = { onAction(BillsAction.OpenAdd(BillKind.Bill)) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTotal(
            stringResource(R.string.bills_section), state.billsTotal.takeIf { state.bills.isNotEmpty() },
            infoLabel = stringResource(R.string.bills_about_cards_a11y), onInfo = { onAction(BillsAction.OpenHint(BillsHint.Cards)) },
        )
        if (state.bills.isNotEmpty()) {
            BillGrid(state.bills) { card ->
                BillCardView(card, Modifier.weight(1f).then(focus.target(cardKey(card.typeId))), onOpen = { onAction(BillsAction.Open(card.typeId)) })
            }
        } else if (state.suggestions.isEmpty()) {
            val past = state.emptyPastTitle
            EmptyState(
                title = past ?: stringResource(R.string.bills_empty_title),
                body = stringResource(if (past != null) R.string.bills_empty_past_body else R.string.bills_empty_body),
                icon = FeatureIcons.Card,
                actionLabel = if (state.canAdd) stringResource(R.string.bills_add_bill) else null,
                onAction = addBill,
                secondActionLabel = if (state.canAdd && state.canShowSuggestions) stringResource(R.string.bills_show_suggestions) else null,
                onSecondAction = { onAction(BillsAction.ShowSuggestions) },
                actionModifier = focus.target(ADD_BILL),
            )
            return@Column
        }
    }
    if (state.bills.isEmpty() && state.suggestions.isEmpty()) return
    if (state.suggestions.isNotEmpty()) Suggestions(state, onAction, focus)
    if (state.canAdd) {
        QsSecondaryButton(
            stringResource(R.string.bills_add_bill), addBill,
            icon = QsIcons.Plus, modifier = focus.target(ADD_BILL).fillMaxWidth(),
        )
    }
}

@Composable
private fun Suggestions(state: BillsUiState, onAction: (BillsAction) -> Unit, focus: TalkBackFocus) {
    val large = isLargeFontScale()
    val skip = stringResource(R.string.bills_skip_suggestions_a11y)
    val heading = @Composable { modifier: Modifier ->
        SectionHeader(
            stringResource(R.string.bills_suggested),
            modifier.semantics { customActions = listOf(CustomAccessibilityAction(skip) { focus.moveTo(ADD_BILL); true }) },
        )
    }
    val hideAll = @Composable { modifier: Modifier ->
        QsTextButton(
            stringResource(R.string.bills_hide_all),
            onClick = {
                onAction(BillsAction.HideAllSuggestions)
                focus.moveTo(ADD_BILL)
            },
            accessibilityLabel = stringResource(R.string.bills_hide_all_a11y),
            modifier = modifier,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (large) {
            Column(Modifier.padding(top = 16.dp)) {
                heading(Modifier)
                // Its words line up with the heading; the target keeps its padding.
                hideAll(Modifier.offset(x = (-8).dp))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                heading(Modifier.weight(1f))
                hideAll(Modifier)
            }
        }
        BillGrid(state.suggestions) { s ->
            SuggestedBillCard(
                s,
                onAdd = { onAction(BillsAction.AddSuggestion(s.key)) },
                onHide = {
                    val next = state.suggestions.getOrNull(state.suggestions.indexOf(s) + 1)
                    onAction(BillsAction.HideSuggestion(s.key))
                    focus.moveTo(next?.let { suggestionKey(it.key) } ?: ADD_BILL)
                },
                modifier = Modifier.weight(1f).then(focus.target(suggestionKey(s.key))),
            )
        }
    }
}

@Composable
private fun WithholdingSection(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    val none = state.withholding.isEmpty()
    // A locked month with nothing set aside has nothing to say here.
    if (none && !state.canAdd) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTotal(
            stringResource(R.string.bills_withholding), state.withholdingTotal.takeIf { !none },
            infoLabel = stringResource(R.string.bills_about_withholding_a11y), onInfo = { onAction(BillsAction.OpenHint(BillsHint.Withholding)) },
        )
        if (none) {
            HelperText(stringResource(R.string.bills_withholding_empty))
        } else {
            BillGrid(state.withholding) { card -> BillCardView(card, Modifier.weight(1f), onOpen = { onAction(BillsAction.Open(card.typeId)) }) }
        }
    }
    if (state.canAdd) {
        QsSecondaryButton(
            stringResource(R.string.bills_add_withholding), { onAction(BillsAction.OpenAdd(BillKind.Withholding)) },
            icon = QsIcons.Plus, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A section's title, its ⓘ and its total, which goes under the title when they don't fit on one line. TalkBack reads the
 * title with the total as one heading; ⓘ is its own stop.
 */
@Composable
private fun SectionTotal(title: String, total: String?, infoLabel: String, onInfo: () -> Unit) {
    val c = QsTheme.colors
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title, style = QsTheme.type.cardTitle, color = c.ink,
                modifier = Modifier.weight(1f, fill = false).semantics {
                    heading()
                    if (total != null) contentDescription = "$title, $total"
                },
            )
            QsIconButton(QsIcons.Info, infoLabel, onInfo, tint = c.muted)
        }
        if (total != null) {
            Text(
                total, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = c.ink,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/** A past month's lock: the icon shows the state (closed / open), the text says what a tap does. */
@Composable
private fun LockButton(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    QsSecondaryButton(
        stringResource(if (state.locked) R.string.bills_unlock else R.string.bills_lock, state.monthTitle),
        onClick = { onAction(BillsAction.ToggleLock) },
        icon = if (state.locked) QsIcons.Lock else QsIcons.Unlock,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The month's "Balance before": the person's own snapshot of the account (not the bank's). Saves on the keyboard's
 * Done or when the field loses focus; blank clears it.
 */
@Composable
private fun BalanceBeforeField(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(R.string.bills_balance_before)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The field says its own label.
            FieldLabel(label, Modifier.weight(1f, fill = false).clearAndSetSemantics {})
            QsIconButton(
                QsIcons.Info, stringResource(R.string.bills_about_balance_a11y), { onAction(BillsAction.OpenHint(BillsHint.Balance)) },
                tint = QsTheme.colors.muted,
            )
        }
        QsTextField(
            value = state.balanceText,
            onValueChange = { onAction(BillsAction.EditBalance(it)) },
            label = label,
            showLabel = false,
            placeholder = stringResource(R.string.bills_balance_placeholder),
            prefix = "$",
            numeric = true,
            error = if (state.balanceError) stringResource(R.string.bills_amount_error) else null,
            onImeAction = { onAction(BillsAction.SaveBalance) },
            modifier = Modifier.onFocusChanged { f ->
                if (focused && !f.isFocused) onAction(BillsAction.SaveBalance)
                focused = f.isFocused
            },
        )
        Text(stringResource(R.string.bills_balance_help), style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}
