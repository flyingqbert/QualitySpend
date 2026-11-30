package com.qualityspend.app.feature.split

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsAddChip
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.STACK_AT_FONT_SCALE
import com.qualityspend.app.ui.designsystem.components.QsToggleChip
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.fake.FakeQualitySpendData

@Composable
fun SplitRoute(onBack: () -> Unit, onAddLabel: (() -> Unit)? = null, vm: SplitViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(SplitAction.MessageShown) }, onUndo = { (it as? UndoSplitRemoval)?.restore?.invoke() })
    LaunchedEffect(state.done) { if (state.done) onBack() }
    SplitScreen(state, vm::onAction, onBack, onAddLabel)
    if (state.pickerFor != null) SplitCategorySheet(state, vm::onAction)
}

/** m-split. Stateless. */
@Composable
fun SplitScreen(state: SplitUiState, onAction: (SplitAction) -> Unit, onBack: () -> Unit, onAddLabel: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().imePadding()) {
        QsTopBar(stringResource(R.string.split_title), onBack = onBack, backLabel = stringResource(R.string.split_back))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state.loading -> SkeletonList(rows = 3)
                state.loadError != null -> ErrorState(state.loadError, onRetry = { onAction(SplitAction.Retry) })
                else -> SplitBody(state, onAction, onAddLabel)
            }
        }
        if (!state.loading && state.loadError == null) {
            QsBottomActionBar {
                QsPrimaryButton(
                    stringResource(R.string.split_save),
                    onClick = { onAction(SplitAction.Save) },
                    icon = QsIcons.Check,
                    loading = state.saving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitBody(state: SplitUiState, onAction: (SplitAction) -> Unit, onAddLabel: (() -> Unit)?) {
    val c = QsTheme.colors
    QsCard {
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.merchant, style = QsTheme.type.detailTitle, color = c.ink, modifier = Modifier.weight(1f).semantics { heading() })
                MoneyText(state.amount, style = QsTheme.type.detailTitle)
            }
            Text(state.meta, style = QsTheme.type.small, color = c.muted)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(stringResource(R.string.split_heading), Modifier.semantics { heading() })
        QsListCard {
            state.lines.forEachIndexed { i, line ->
                SplitLineRow(i, line, onAction)
                if (i < state.lines.lastIndex) QsDivider()
            }
        }
        BalanceRow(state)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            QsTextButton(stringResource(R.string.split_add_line), { onAction(SplitAction.AddLine) }, icon = QsIcons.Plus)
            Row(Modifier.weight(1f)) {}
            if (state.wasSplit) QsTextButton(stringResource(R.string.split_remove_split), { onAction(SplitAction.RemoveSplit) }, muted = true)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(stringResource(R.string.detail_labels), Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.labels.forEach { l -> QsToggleChip(l.name, l.checked, onCheckedChange = { onAction(SplitAction.ToggleLabel(l.id)) }) }
            if (onAddLabel != null) QsAddChip(stringResource(R.string.detail_add_label), onAddLabel)
        }
    }
}

@Composable
private fun SplitLineRow(index: Int, line: SplitLineModel, onAction: (SplitAction) -> Unit) {
    val c = QsTheme.colors
    val catLabel = stringResource(R.string.split_category_n, line.number)
    val chosen = line.categoryName ?: stringResource(R.string.split_choose_category)
    val amountLabel = stringResource(R.string.split_amount)
    val amountError = if (line.amountError) stringResource(R.string.split_error_amount) else null
    val removeLabel = stringResource(R.string.split_remove_line, line.number, chosen)
    val categoryField: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel(catLabel)
            val errorText = if (line.categoryError) stringResource(R.string.split_line_category_error) else null
            Surface(
                onClick = { onAction(SplitAction.PickFor(index)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                    contentDescription = "$catLabel, $chosen"
                    if (errorText != null) stateDescription = errorText
                },
                shape = QsTheme.shapes.control,
                color = c.surface,
                border = BorderStroke(if (line.categoryError) 2.dp else 1.dp, if (line.categoryError) c.ink else c.hairline),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(chosen, style = QsTheme.type.body, color = if (line.categoryName == null) c.muted else c.ink, modifier = Modifier.weight(1f))
                    Icon(QsIcons.ChevronDown, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    // Always there, as in the wireframe. Removing one of the last two lines removes the split.
    val trash: @Composable () -> Unit = {
        QsIconButton(QsIcons.Trash, removeLabel, { onAction(SplitAction.RemoveLine(index)) }, tint = c.muted)
    }
    if (LocalDensity.current.fontScale >= STACK_AT_FONT_SCALE) {
        // Large text: category full width, then amount (full remaining width) + trash centred on the field.
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            categoryField(Modifier.fillMaxWidth().padding(end = 8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldLabel(amountLabel, Modifier.clearAndSetSemantics {})
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QsTextField(
                        value = line.amountText,
                        onValueChange = { onAction(SplitAction.Amount(index, it)) },
                        label = amountLabel,
                        prefix = "$",
                        numeric = true,
                        showLabel = false,
                        error = amountError,
                        modifier = Modifier.weight(1f),
                    )
                    trash()
                }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categoryField(Modifier.weight(1f))
            QsTextField(
                value = line.amountText,
                onValueChange = { onAction(SplitAction.Amount(index, it)) },
                label = amountLabel,
                prefix = "$",
                numeric = true,
                error = amountError,
                // At least 104dp, wider when the amount needs it (the field would otherwise fill the row).
                modifier = Modifier.widthIn(min = 104.dp).width(IntrinsicSize.Max),
            )
            Box(Modifier.padding(top = 22.dp)) { trash() }
        }
    }
}

@Composable
private fun BalanceRow(state: SplitUiState) {
    val c = QsTheme.colors
    // A line without a category can't be "fully allocated": say what's missing instead of a success tick.
    val firstUncategorized = state.lines.firstOrNull { it.categoryName == null }
    val missingCategory = firstUncategorized != null && state.balance == BalanceKind.Allocated
    // Never color alone: icon + words. Orange is reserved (R1 §1), so "over" is ink + warning icon.
    val (icon, color) = when {
        missingCategory -> QsIcons.Clock to c.ink
        state.balance == BalanceKind.Allocated -> QsIcons.CheckCircle to c.success
        state.balance == BalanceKind.Remaining -> QsIcons.Clock to c.muted
        else -> QsIcons.Warning to c.ink
    }
    val text = when {
        missingCategory -> stringResource(R.string.split_balance_choose_category, firstUncategorized!!.number)
        state.balance == BalanceKind.Over -> stringResource(R.string.split_balance_over, state.balanceText, state.allocated)
        else -> state.balanceText
    }
    // The category error is already said by the status line; the over error is folded into it.
    val extraError = state.error?.takeUnless { missingCategory || state.balance == BalanceKind.Over }
    val box = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .background(c.surface, box)
            .border(1.dp, c.hairline, box)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                Text(text, style = QsTheme.type.labelStrong, color = color)
            }
            Text(
                buildAnnotatedString {
                    val full = stringResource(R.string.split_of_total, state.allocated, state.amount)
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(state.allocated) }
                    withStyle(SpanStyle(color = c.muted)) { append(full.removePrefix(state.allocated)) }
                },
                style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
            )
        }
        extraError?.let { err ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(QsIcons.Warning, contentDescription = null, tint = c.ink, modifier = Modifier.size(16.dp))
                Text(err.asString(), style = QsTheme.type.captionMedium, color = c.ink)
            }
        }
    }
}

@Composable
fun SplitCategorySheet(state: SplitUiState, onAction: (SplitAction) -> Unit, asSheet: Boolean = true) {
    val idx = state.pickerFor ?: return
    FeatureSheet(stringResource(R.string.split_pick_title, idx + 1), onDismiss = { onAction(SplitAction.ClosePicker) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryPickerList(state.pickerOptions, onPick = { o -> o.id?.let { onAction(SplitAction.Pick(it)) } })
        }
    }
}

/** Sample state: the brief's Target split, or a fresh split of [id]. */
fun previewSplitState(id: String = "txn-target", data: FakeQualitySpendData = FakeQualitySpendData(), draft: (SplitDraft) -> SplitDraft = { it }): SplitUiState {
    val t = data.transactions.first { it.id == id }
    return splitUiState(t, data.categories, data.labels, data.connections.flatMap { it.accounts }, draft(SplitDraft.from(t)))
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun SplitPreview() {
    QualitySpendTheme { SplitScreen(previewSplitState(), {}, {}) }
}
