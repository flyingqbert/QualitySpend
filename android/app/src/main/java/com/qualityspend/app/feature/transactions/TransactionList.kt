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
import androidx.compose.ui.semantics.CustomAccessibilityAction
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
import kotlinx.coroutines.launch

@Composable
internal fun TransactionList(
    state: TransactionsUiState,
    reviewing: Boolean,
    onAction: (TransactionsAction) -> Unit,
    onOpenTransaction: (String, Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    // Paging: ask for the next page when the last group comes into view.
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 2
        }
    }
    LaunchedEffect(nearEnd, state.endReached, state.groups.size) {
        if (nearEnd && !state.endReached && !state.loadingMore) onAction(TransactionsAction.LoadMore)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.staleError?.let { msg -> item(key = "stale") { InlineErrorBanner(msg, qsAnimateItem(), onRetry = { onAction(TransactionsAction.Retry) }) } }
        if (reviewing) item(key = "intro") { HelperText(stringResource(R.string.txns_review_intro), qsAnimateItem()) }
        // A reviewed row fades and collapses out of its day; a day with none left fades out and the rest move up.
        items(state.groups, key = { it.header }) { group ->
            Column(qsAnimateItem(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(group.header)
                QsAnimatedListCard(group.rows, key = { it.id }) { row ->
                    SwipeableRow(row, onOpen = { onOpenTransaction(row.id, row.needsReview) }, onMarkReviewed = { onAction(TransactionsAction.MarkReviewed(row.id)) })
                }
            }
        }
        if (state.loadingMore) {
            item(key = "more") {
                val label = stringResource(R.string.txns_loading_more)
                Box(Modifier.fillMaxWidth().padding(8.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = QsTheme.colors.accent, strokeWidth = 2.dp)
                }
            }
        }
    }
}

/** Needs-review rows swipe (end → start) to mark reviewed; TalkBack gets the same as a custom action. */
@Composable
internal fun SwipeableRow(row: TransactionRowModel, onOpen: () -> Unit, onMarkReviewed: () -> Unit) {
    if (!row.needsReview) {
        TransactionRow(row, onClick = onOpen)
        return
    }
    val c = QsTheme.colors
    val actionLabel = stringResource(R.string.txns_swipe_reviewed)
    val swipe = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val haptics = rememberQsHaptics()
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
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
            modifier = Modifier
                .background(c.surface)
                .semantics { customActions = listOf(CustomAccessibilityAction(actionLabel) { onMarkReviewed(); true }) },
        )
    }
}
