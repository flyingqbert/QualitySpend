package com.qualityspend.app.feature.bills

import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsListCard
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

/** The open card's sheet, then the label picker over it. */
@Composable
fun BillsSheets(state: BillsUiState, onAction: (BillsAction) -> Unit) {
    state.labelPicker?.let { LabelPickerSheet(it, onAction); return }
    state.sheet?.let { BillSheet(it, onAction) }
}

/** A card's last 12 months: bars (dashed: no amount that month), the tapped month's caption, average / high / low, its label. */
@Composable
fun BillSheet(sheet: BillSheetState, onAction: (BillsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(
        title = sheet.name,
        subtitle = sheet.payee?.takeIf { !it.equals(sheet.name, ignoreCase = true) }?.let { stringResource(R.string.bills_now, it) },
        onDismiss = { onAction(BillsAction.DismissSheet) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sheet.editable) {
                // Withholding: set by hand, and the next month starts from it. A bill: what's being paid, until its
                // labeled transaction posts and replaces it.
                QsTextField(
                    value = sheet.amountText,
                    onValueChange = { onAction(BillsAction.EditAmount(it)) },
                    label = stringResource(R.string.bills_amount_for, sheet.monthTitle),
                    prefix = "$",
                    numeric = true,
                    error = if (sheet.amountError) stringResource(R.string.bills_amount_error) else null,
                    onImeAction = { onAction(BillsAction.SaveAmount) },
                )
                QsPrimaryButton(
                    stringResource(R.string.bills_save),
                    onClick = { onAction(BillsAction.SaveAmount) },
                    loading = sheet.saving,
                    loadingText = stringResource(R.string.bills_saving),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (sheet.typed) {
                    QsSecondaryButton(
                        stringResource(R.string.bills_remove_amount),
                        onClick = { onAction(BillsAction.RemoveAmount) },
                        enabled = !sheet.saving,
                        loading = sheet.removing,
                        loadingText = stringResource(R.string.bills_removing),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    when {
                        sheet.withholding -> stringResource(R.string.bills_amount_help)
                        sheet.labelName != null -> stringResource(R.string.bills_paying_help, sheet.labelName)
                        else -> stringResource(R.string.bills_paying_help_no_label)
                    },
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
            }
            if (sheet.posted) PostedNote(sheet.labelName)
            when {
                sheet.loading -> SkeletonList(rows = 2)
                sheet.error != null -> Text(sheet.error, style = QsTheme.type.small, color = c.muted)
                else -> {
                    Text(
                        sheet.caption.orEmpty(),
                        style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers),
                        color = c.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    BarChart(sheet, onAction)
                    Stats(sheet)
                }
            }
            // Bills fill in from their label's transactions; withholding is set by hand above.
            if (!sheet.withholding) {
                QsListCard {
                    NavigationRow(
                        stringResource(R.string.bills_label),
                        onClick = { onAction(BillsAction.OpenLabelPicker) },
                        icon = QsIcons.Tag,
                        trailing = sheet.labelName ?: stringResource(R.string.bills_no_label),
                    )
                }
                Text(stringResource(R.string.bills_label_help), style = QsTheme.type.caption, color = c.muted)
            }
        }
    }
}

/** A bill whose labeled transaction posted: the amount comes from it and can't be changed here. */
@Composable
private fun PostedNote(labelName: String?) {
    val c = QsTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(QsTheme.shapes.control)
            .background(c.surface)
            .border(1.dp, c.hairline, QsTheme.shapes.control)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(QsIcons.CheckCircle, contentDescription = null, tint = c.muted, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(
            if (labelName != null) stringResource(R.string.bills_posted, labelName) else stringResource(R.string.bills_posted_no_label),
            style = QsTheme.type.small,
            color = c.ink,
        )
    }
}

@Composable
private fun BarChart(sheet: BillSheetState, onAction: (BillsAction) -> Unit) {
    val c = QsTheme.colors
    val max = sheet.points.maxOfOrNull { it.amount?.cents ?: 0 }?.coerceAtLeast(1) ?: 1
    val chartLabel = stringResource(R.string.bills_chart, sheet.name)
    Column(Modifier.semantics { contentDescription = chartLabel }) {
        // Payee changes, above the bar where the new one starts.
        if (sheet.changes.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            sheet.points.indices.forEach { i ->
                // Starts over its bar in the first half, ends over it in the second, so it never runs off the edge.
                val late = i >= sheet.points.size / 2
                Box(Modifier.weight(1f), contentAlignment = if (late) Alignment.CenterEnd else Alignment.CenterStart) {
                    sheet.changes[i]?.substringAfter("→ ")?.let {
                        Text(
                            it, style = QsTheme.type.caption, color = c.muted, maxLines = 1, softWrap = false,
                            modifier = Modifier.wrapContentWidth(if (late) Alignment.End else Alignment.Start, unbounded = true),
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(140.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            sheet.points.forEachIndexed { i, p ->
                val selected = i == sheet.selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(onClickLabel = null, role = Role.Button) { onAction(BillsAction.SelectBar(i)) }
                        .semantics { contentDescription = p.let { it.amount?.format() ?: "" }; this.selected = selected },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val cents = p.amount?.cents
                    if (cents == null) {
                        // No amount that month: a dashed stub, unlike a $0 bill.
                        Row(Modifier.fillMaxWidth().height(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().background(c.hairline)) }
                        }
                    } else {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight((cents.toFloat() / max).coerceIn(0.015f, 1f))
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(if (selected) c.accent else c.accent.copy(alpha = 0.55f)),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            sheet.points.forEach { p ->
                Text(
                    p.month.month.name.take(1),
                    style = QsTheme.type.caption,
                    color = c.muted,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Stats(sheet: BillSheetState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat(stringResource(R.string.bills_average), sheet.stats.average, Modifier.weight(1f))
        Stat(stringResource(R.string.bills_high), sheet.stats.high, Modifier.weight(1f))
        Stat(stringResource(R.string.bills_low), sheet.stats.low, Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    val c = QsTheme.colors
    Column(
        modifier
            .clip(QsTheme.shapes.control)
            .background(c.ground)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(label, style = QsTheme.type.caption, color = c.muted)
        Text(value, style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers), color = c.ink, maxLines = 1)
    }
}

@Composable
private fun LabelPickerSheet(picker: LabelPickerState, onAction: (BillsAction) -> Unit) {
    val none = stringResource(R.string.bills_no_label)
    FeatureSheet(
        title = stringResource(R.string.bills_label_for, picker.cardName),
        onDismiss = { onAction(BillsAction.DismissLabelPicker) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(
                listOf(PickerOption<String?>(null, none, selected = picker.currentId == null)) +
                    picker.labels.sortedBy { it.name.lowercase() }.map { PickerOption<String?>(it.id, it.name, selected = it.id == picker.currentId) },
                onPick = { onAction(BillsAction.PickLabel(it.id)) },
            )
        }
    }
}
