package com.qualityspend.app.feature.goals

import com.qualityspend.shared.display.GoalDetailState
import com.qualityspend.shared.display.HistoryRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.countUp
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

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
        val scroll = rememberScrollState()
        // Everything shown and older pages left: the next page loads once the sheet is scrolled to the end
        // (straight away when it all fits). A failed page waits for its Retry.
        val loadMore = detail.historyHasMore && !detail.historyLoadingMore && detail.historyMoreError == null
        LaunchedEffect(detail.goalId, loadMore) {
            if (!loadMore) return@LaunchedEffect
            snapshotFlow { scroll.value >= scroll.maxValue - 200 }.filter { it }.first()
            onAction(GoalsAction.LoadMoreHistory)
        }
        Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Progress(detail)
            if (detail.savingPaused) InfoNote(stringResource(R.string.goal_paused_note), QsIcons.Pause)
            detail.increaseText?.let { InfoNote(it, QsIcons.Sync) }
            Actions(detail, onAction)
            History(detail, onAction)
        }
    }
}

@Composable
internal fun Progress(detail: GoalDetailState) {
    val c = QsTheme.colors
    // Counts up to what's saved when the sheet opens and when money goes in or out (the last frame is savedText).
    val saved = countUp(detail.saved)
    val savedText = if (saved == detail.saved) detail.savedText else saved.formatShort()
    // One TalkBack stop.
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = detail.accessibilityText },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(savedText) }
                withStyle(SpanStyle(color = c.muted)) { append(" ${detail.ofText}") }
            },
            style = QsTheme.type.monthTitle.copy(fontFeatureSettings = TabularNumbers),
        )
        BudgetProgressBar(progress = detail.progress, over = false, label = detail.barLabel, stateDescription = detail.barState, height = 8.dp, muted = detail.savingPaused)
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
internal fun Actions(detail: GoalDetailState, onAction: (GoalsAction) -> Unit) {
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
        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pair({ m -> QsPrimaryButton(addMoney, { onAction(GoalsAction.AddMoney) }, m, icon = QsIcons.Plus, size = QsButtonSize.Medium) }, takeOutButton)
            if (detail.canPause) {
                QsSecondaryButton(
                    stringResource(if (detail.savingPaused) R.string.goal_resume else R.string.goal_pause),
                    { onAction(GoalsAction.TogglePause) },
                    Modifier.fillMaxWidth(),
                    icon = if (detail.savingPaused) QsIcons.Play else QsIcons.Pause,
                )
            }
        }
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
internal fun History(detail: GoalDetailState, onAction: (GoalsAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(R.string.goal_history))
        when {
            detail.historyError != null -> InlineErrorBanner(detail.historyError.orEmpty(), onRetry = { onAction(GoalsAction.Open(detail.goalId)) })
            detail.historyLoading -> SkeletonList(rows = 3)
            detail.history.isEmpty() -> HelperText(stringResource(R.string.goal_history_empty))
            else -> QsListCard {
                detail.history.forEachIndexed { i, row ->
                    if (i > 0) QsDivider()
                    HistoryItem(row, onOpen = { onAction(GoalsAction.OpenEntry(row.id)) }, enabled = !detail.completed)
                }
                if (detail.historyMore > 0 || detail.historyShowAll) {
                    QsDivider()
                    NavigationRow(
                        if (detail.historyShowAll) stringResource(R.string.goal_history_show_all_more)
                        else stringResource(R.string.goal_history_show_all, detail.historyMore),
                        onClick = { onAction(GoalsAction.ShowAllHistory) },
                        trailingIcon = QsIcons.ChevronDown,
                    )
                }
            }
        }
        when {
            detail.historyMoreError != null -> InlineErrorBanner(detail.historyMoreError.orEmpty(), onRetry = { onAction(GoalsAction.LoadMoreHistory) })
            detail.historyLoadingMore -> SkeletonList(rows = 2)
        }
    }
}

/** One ledger line; tapping it offers "Remove this entry" (not while it's still saving, or on a completed goal). */
@Composable
internal fun HistoryItem(row: HistoryRow, onOpen: () -> Unit, enabled: Boolean) {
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
            Text(row.caption, style = QsTheme.type.caption, color = c.muted)
        }
        if (clickable) Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}
