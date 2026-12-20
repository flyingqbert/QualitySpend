package com.qualityspend.app.feature.bills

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.barHeights
import com.qualityspend.shared.display.monthInitial
import com.qualityspend.shared.display.spokenCaption

/**
 * A card: its amount, its last 12 months (bars, dashed: no amount that month; the tapped month's caption; average / high /
 * low; where an older card's months come from), its name and label, and Remove. A removed card has neither of those.
 */
@Composable
fun BillSheet(sheet: BillSheetState, onAction: (BillsAction) -> Unit, asSheet: Boolean = true, snackbar: SnackbarHostState? = null) {
    val c = QsTheme.colors
    val label = sheet.labelName
    FeatureSheet(
        title = sheet.name,
        subtitle = sheet.subtitle,
        onDismiss = { onAction(BillsAction.DismissSheet) },
        asSheet = asSheet,
        snackbar = snackbar,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sheet.editable) {
                // Withholding: set by hand, and the next month starts from it. A bill: what's being paid, until its
                // labeled transaction posts and replaces it.
                QsTextField(
                    value = sheet.amountText,
                    onValueChange = { onAction(BillsAction.EditAmount(it)) },
                    label = BillsText.amountField(sheet.month),
                    prefix = "$",
                    numeric = true,
                    error = if (sheet.amountError) stringResource(R.string.bills_amount_error) else null,
                    onImeAction = { onAction(BillsAction.SaveAmount) },
                    // Nothing typed for this month yet: the amount is what the sheet is for.
                    autoFocus = asSheet && sheet.amountText.isEmpty(),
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
                        label != null -> stringResource(R.string.bills_paying_help, label)
                        else -> stringResource(R.string.bills_paying_help_no_label)
                    },
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
            }
            if (sheet.posted) PostedNote(sheet.labelName)
            when {
                // Just added, not saved yet: no chart to ask for.
                sheet.card.pending -> Unit
                sheet.loading -> SkeletonList(rows = 2)
                sheet.error != null -> Text(sheet.error, style = QsTheme.type.small, color = c.muted)
                else -> {
                    if (sheet.history.hasAmounts) {
                        val spoken = sheet.spokenCaption.orEmpty()
                        Text(
                            sheet.caption.orEmpty(),
                            style = QsTheme.type.bodyMedium.copy(fontFeatureSettings = TabularNumbers),
                            color = c.ink,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken },
                        )
                        BarChart(sheet, onAction)
                        Stats(sheet)
                    } else {
                        Text(stringResource(R.string.bills_no_amounts), style = QsTheme.type.small, color = c.muted)
                    }
                    sheet.cardLines.forEach { HelperText(it) }
                }
            }
            if (sheet.actions.nameAndLabel) NameAndLabel(sheet, onAction)
            if (sheet.actions.remove) {
                QsListCard(Modifier.padding(top = 12.dp)) {
                    NavigationRow(
                        BillsText.removeTitle(sheet.month),
                        onClick = { onAction(BillsAction.RemoveCard) },
                        icon = QsIcons.Trash,
                        subtitle = BillsText.removeHelp(sheet.card.kind, sheet.month),
                        showChevron = false,
                    )
                }
            }
        }
    }
}

/** Withholding has no label: its amounts are set by hand. */
@Composable
private fun NameAndLabel(sheet: BillSheetState, onAction: (BillsAction) -> Unit) {
    // At large text a value beside its title squeezes both: it goes under it.
    val large = isLargeFontScale()
    val label = sheet.labelName ?: stringResource(R.string.bills_no_label)
    QsListCard {
        NavigationRow(
            stringResource(R.string.bills_name),
            onClick = { onAction(BillsAction.OpenRename) },
            icon = QsIcons.Edit,
            trailing = sheet.name.takeIf { !large && it.length <= MAX_TRAILING },
            subtitle = sheet.name.takeIf { large || it.length > MAX_TRAILING },
        )
        if (!sheet.withholding) {
            QsDivider()
            NavigationRow(
                stringResource(R.string.bills_label),
                onClick = { onAction(BillsAction.OpenLabelPicker) },
                icon = QsIcons.Tag,
                trailing = label.takeIf { !large && it.length <= MAX_TRAILING },
                subtitle = label.takeIf { large || it.length > MAX_TRAILING },
            )
        }
    }
    if (!sheet.withholding) HelperText(stringResource(R.string.bills_label_help))
}

/** A longer name or label goes under its row's title instead of beside it. */
private const val MAX_TRAILING = 28

/** A bill whose labeled transaction posted: the amount comes from it and can't be changed here. */
@Composable
internal fun PostedNote(labelName: String?) {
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

private val BAR_GAP = 4.dp
/** 4dp, the 1dp line and 4dp. */
private val DIVIDER_GAP = 9.dp

/** The space after month [i]: wider where an older card's months end. */
@Composable
private fun Gap(sheet: BillSheetState, i: Int) {
    if (i < sheet.points.lastIndex) Spacer(Modifier.width(if (i in sheet.dividers) DIVIDER_GAP else BAR_GAP))
}

/** A hairline after each month in [after], from the top of the bars past the month letters. */
private fun Modifier.cardDividers(months: Int, after: List<Int>, color: Color) = if (after.isEmpty()) this else drawBehind {
    val gaps = (BAR_GAP * (months - 1 - after.size) + DIVIDER_GAP * after.size).toPx()
    val bar = (size.width - gaps) / months
    after.forEachIndexed { n, i ->
        val x = bar * (i + 1) + (BAR_GAP * (i - n) + DIVIDER_GAP * n + DIVIDER_GAP / 2).toPx()
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
    }
}

@Composable
internal fun BarChart(sheet: BillSheetState, onAction: (BillsAction) -> Unit) {
    val c = QsTheme.colors
    val points = sheet.points
    val heights = points.barHeights()
    val chartLabel = stringResource(R.string.bills_chart, sheet.name)
    Column(Modifier.semantics { contentDescription = chartLabel }) {
        // Payee changes, above the bar where the new one starts.
        if (sheet.changes.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            points.indices.forEach { i ->
                // Starts over its bar in the first half, ends over it in the second, so it never runs off the edge.
                val late = i >= points.size / 2
                Box(Modifier.weight(1f), contentAlignment = if (late) Alignment.CenterEnd else Alignment.CenterStart) {
                    sheet.changes[i]?.substringAfter("→ ")?.let {
                        Text(
                            it, style = QsTheme.type.caption, color = c.muted, maxLines = 1, softWrap = false,
                            modifier = Modifier.wrapContentWidth(if (late) Alignment.End else Alignment.Start, unbounded = true),
                        )
                    }
                }
                Gap(sheet, i)
            }
        }
        Column(Modifier.cardDividers(points.size, sheet.dividers, c.hairline).padding(bottom = if (sheet.dividers.isEmpty()) 0.dp else 4.dp)) {
            Row(Modifier.fillMaxWidth().height(140.dp), verticalAlignment = Alignment.Bottom) {
                points.forEachIndexed { i, _ ->
                    val selected = i == sheet.selected
                    val spoken = points.spokenCaption(i, sheet.name)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(onClickLabel = null, role = Role.Button) { onAction(BillsAction.SelectBar(i)) }
                            .semantics { contentDescription = spoken; this.selected = selected },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        val height = heights[i]
                        if (height == null) {
                            // No amount that month: a dashed stub, unlike a $0 bill.
                            Row(Modifier.fillMaxWidth().height(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().background(c.hairline)) }
                            }
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(height)
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                    .background(if (selected) c.accent else c.accent.copy(alpha = 0.55f)),
                            )
                        }
                    }
                    Gap(sheet, i)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}) {
                points.forEachIndexed { i, p ->
                    Text(p.monthInitial, style = QsTheme.type.caption, color = c.muted, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    Gap(sheet, i)
                }
            }
        }
    }
}

@Composable
internal fun Stats(sheet: BillSheetState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat(stringResource(R.string.bills_average), sheet.stats.average, Modifier.weight(1f))
        Stat(stringResource(R.string.bills_high), sheet.stats.high, Modifier.weight(1f))
        Stat(stringResource(R.string.bills_low), sheet.stats.low, Modifier.weight(1f))
    }
}

@Composable
internal fun Stat(label: String, value: String, modifier: Modifier) {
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
