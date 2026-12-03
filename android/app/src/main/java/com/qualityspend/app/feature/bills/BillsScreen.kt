package com.qualityspend.app.feature.bills

import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

/**
 * Budgets › Bills: the month's bill cards in their fixed places (two across; one at large text), withholding, and
 * the month's math when the sheet gave a balance. Tapping a card opens its 12-month chart. Goes inside the Budgets
 * scroll column, under the month switcher.
 */
@Composable
fun BillsContent(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    when {
        state.loading -> SkeletonList(rows = 6)
        state.error != null -> ErrorState(state.error, onRetry = { onAction(BillsAction.Retry) })
        state.empty -> EmptyState(
            title = stringResource(R.string.bills_empty_title),
            body = stringResource(R.string.bills_empty_body),
            icon = FeatureIcons.Card,
        )
        else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.bills.isNotEmpty()) {
                SectionTotal(stringResource(R.string.bills_section), state.billsTotal)
                CardGrid(state.bills, onAction)
            }
            // A past month's lock sits above Withholding (it locks withholding and "Balance before").
            if (state.lockable) LockButton(state, onAction)
            if (state.withholding.isNotEmpty()) {
                SectionTotal(stringResource(R.string.bills_withholding), state.withholdingTotal)
                CardGrid(state.withholding, onAction)
            }
            if (!state.locked) BalanceBeforeField(state, onAction)
            // The math needs this month's "Balance before" (imported months have one; new months, once it's typed).
            if (state.balanceBefore != null && state.left != null) MonthMath(state)
        }
    }
}

@Composable
private fun SectionTotal(title: String, total: String) {
    val c = QsTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 4.dp).semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.Bottom) {
        Text(title, style = QsTheme.type.cardTitle, color = c.ink, modifier = Modifier.weight(1f))
        Text(total, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
    }
}

/** A past month's lock: the icon shows the state (closed / open), the text says what a tap does. */
@Composable
private fun LockButton(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    QsSecondaryButton(
        stringResource(if (state.locked) R.string.bills_unlock else R.string.bills_lock, state.monthTitle),
        onClick = { onAction(BillsAction.ToggleLock) },
        icon = if (state.locked) QsIcons.Lock else QsIcons.Unlock,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )
}

@Composable
private fun CardGrid(cards: List<BillCardModel>, onAction: (BillsAction) -> Unit) {
    val perRow = if (isLargeFontScale()) 1 else 2
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { BillCardView(it, onAction, Modifier.weight(1f)) }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The card's icon, from its name (Electric, Phone, a card…); null for the rest. */
private fun iconFor(name: String): ImageVector? {
    val n = name.lowercase()
    return when {
        "electric" in n -> FeatureIcons.Bolt
        "gas" in n -> FeatureIcons.Flame
        "internet" in n -> FeatureIcons.Wifi
        "phone" in n -> FeatureIcons.Phone
        "trash" in n || "waste" in n -> QsIcons.Trash
        "water" in n || "sewer" in n -> FeatureIcons.Droplet
        "insurance" in n -> FeatureIcons.Shield
        "hoa" in n || "mortgage" in n -> FeatureIcons.Home
        "card" in n || "citi" in n || "sleepnumber" in n -> FeatureIcons.Card
        "loan" in n -> QsIcons.Bank
        else -> null
    }
}

@Composable
private fun BillCardView(card: BillCardModel, onAction: (BillsAction) -> Unit, modifier: Modifier) {
    val c = QsTheme.colors
    val openLabel = stringResource(R.string.bills_open, card.name)
    QsCard(
        modifier = modifier
            .heightIn(min = 76.dp)
            .clearAndSetSemantics {
                contentDescription = card.accessibilityText
                role = Role.Button
            },
        onClick = { onAction(BillsAction.Open(card.typeId)) },
        onClickLabel = openLabel,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                iconFor(card.name)?.let { Icon(it, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp)) }
                Text(card.name, style = QsTheme.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                card.amount,
                style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers),
                color = if (card.quiet) c.muted else c.ink,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.payee.orEmpty(), style = QsTheme.type.caption, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (card.paid) Icon(QsIcons.Check, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/**
 * The month's "Balance before": the person's own snapshot of the account (not the bank's). Saves on the keyboard's
 * Done or when the field loses focus; blank clears it.
 */
@Composable
private fun BalanceBeforeField(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        QsTextField(
            value = state.balanceText,
            onValueChange = { onAction(BillsAction.EditBalance(it)) },
            label = stringResource(R.string.bills_balance_before),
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

/** "Balance before − Bills − Withholding = Left" (left below $0: warning color with its icon, never color alone). */
@Composable
private fun MonthMath(state: BillsUiState) {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MathRow(stringResource(R.string.bills_balance_before), state.balanceBefore!!)
            MathRow(stringResource(R.string.bills_minus_bills), state.billsTotal)
            MathRow(stringResource(R.string.bills_minus_withholding), state.withholdingTotal)
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bills_left), style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                if (state.leftNegative) Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.padding(end = 4.dp).size(14.dp))
                Text(state.left!!, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = if (state.leftNegative) c.warning else c.ink)
            }
        }
    }
}

@Composable
private fun MathRow(label: String, value: String) {
    val c = QsTheme.colors
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = QsTheme.type.small, color = c.muted, modifier = Modifier.weight(1f))
        Text(value, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
    }
}
