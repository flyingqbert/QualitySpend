package com.qualityspend.app.feature.transactions

import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Immutable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.QsAnimatedListCard
import com.qualityspend.app.ui.designsystem.components.qsAnimateItem
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.BulkDisplay
import kotlinx.coroutines.launch

@Composable
internal fun TransactionList(
    state: TransactionsUiState,
    reviewing: Boolean,
    onAction: (TransactionsAction) -> Unit,
    onOpenTransaction: (String, Boolean) -> Unit,
    selection: RowSelection? = null,
) {
    val listState = rememberLazyListState()
    LoadMoreEffect(listState, state.endReached, state.loadingMore, state.groups.size) { onAction(TransactionsAction.LoadMore) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.staleError?.let { msg -> item(key = "stale") { InlineErrorBanner(msg, qsAnimateItem(), onRetry = { onAction(TransactionsAction.Retry) }) } }
        if (reviewing) item(key = "intro") { ReviewIntro(selecting = selection?.ticked != null, qsAnimateItem()) }
        transactionDays(
            state.groups, state.loadingMore,
            onOpen = { onOpenTransaction(it.id, it.needsReview) },
            onMarkReviewed = { onAction(TransactionsAction.MarkReviewed(it.id)) },
            selection = selection,
        )
    }
}

/** What to do with these rows. While selecting it says what a tap does now, in the same space, so no row moves. */
@Composable
private fun ReviewIntro(selecting: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        HelperText(stringResource(R.string.txns_review_intro), if (selecting) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
        if (selecting) HelperText(BulkDisplay.TAP_TO_SELECT)
    }
}

/**
 * Selecting several rows. [ticked]: null = not selecting yet (a long press starts it). [rowModifier]: put on a row before
 * its own click and semantics (a TalkBack focus target).
 */
@Immutable
internal class RowSelection(
    val ticked: Set<String>?,
    val onToggle: (id: String) -> Unit,
    val onLongPress: (id: String) -> Unit,
    val rowModifier: (id: String) -> Modifier = { Modifier },
)

/** Paging: asks for the next page when the last group comes into view. */
@Composable
internal fun LoadMoreEffect(listState: LazyListState, endReached: Boolean, loadingMore: Boolean, groupCount: Int, onLoadMore: () -> Unit) {
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 2
        }
    }
    LaunchedEffect(nearEnd, endReached, groupCount) {
        if (nearEnd && !endReached && !loadingMore) onLoadMore()
    }
}

/**
 * The days of rows (Transactions and a category's month), then a spinner while the next page loads. [selection]: null =
 * several can't be selected here (a category's month).
 */
internal fun LazyListScope.transactionDays(
    groups: List<DayGroupModel>,
    loadingMore: Boolean,
    onOpen: (TransactionRowModel) -> Unit,
    onMarkReviewed: (TransactionRowModel) -> Unit,
    selection: RowSelection? = null,
) {
    // A reviewed row fades and collapses out of its day; a day with none left fades out and the rest move up.
    items(groups, key = { it.header }) { group ->
        Column(qsAnimateItem(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(group.header)
            QsAnimatedListCard(group.rows, key = { it.id }) { row ->
                val ticked = selection?.ticked
                SwipeableRow(
                    row,
                    onOpen = { if (ticked != null) selection.onToggle(row.id) else onOpen(row) },
                    onMarkReviewed = { onMarkReviewed(row) },
                    modifier = selection?.rowModifier?.invoke(row.id) ?: Modifier,
                    selected = ticked?.contains(row.id),
                    onLongPress = selection?.let { { it.onLongPress(row.id) } },
                )
            }
        }
    }
    if (loadingMore) {
        item(key = "more") {
            val label = stringResource(R.string.txns_loading_more)
            Box(Modifier.fillMaxWidth().padding(8.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = QsTheme.colors.accent, strokeWidth = 2.dp)
            }
        }
    }
}

/**
 * Needs-review rows swipe (end → start) to mark reviewed; TalkBack gets the same as a custom action. While selecting
 * ([selected] not null) nothing swipes and [onOpen] toggles; before, [onLongPress] starts it (also a custom action).
 */
@Composable
internal fun SwipeableRow(
    row: TransactionRowModel,
    onOpen: () -> Unit,
    onMarkReviewed: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val actionLabel = stringResource(R.string.txns_swipe_reviewed)
    val actions = if (selected != null) emptyList() else listOfNotNull(
        if (row.needsReview) CustomAccessibilityAction(actionLabel) { onMarkReviewed(); true } else null,
        onLongPress?.let { CustomAccessibilityAction(BulkDisplay.SELECT) { it(); true } },
    )
    val spoken = if (actions.isEmpty()) Modifier else Modifier.semantics { customActions = actions }
    if (!row.needsReview) {
        TransactionRow(row, onClick = onOpen, modifier = modifier.then(spoken), selected = selected, onLongClick = onLongPress)
        return
    }
    val c = QsTheme.colors
    val swipe = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val haptics = rememberQsHaptics()
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = selected == null,
        onDismiss = {
            haptics.confirm()
            onMarkReviewed()
            scope.launch { swipe.reset() }
        },
        backgroundContent = {
            Row(
                Modifier.fillMaxSize().background(c.accent).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                Icon(QsIcons.Check, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(20.dp))
                Text(actionLabel, style = QsTheme.type.labelStrong, color = c.onAccent)
            }
        },
    ) {
        TransactionRow(
            row,
            onClick = onOpen,
            modifier = modifier.background(c.surface).then(spoken),
            selected = selected,
            onLongClick = onLongPress,
        )
    }
}
