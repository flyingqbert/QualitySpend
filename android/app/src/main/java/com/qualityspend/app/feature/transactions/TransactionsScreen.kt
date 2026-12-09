package com.qualityspend.app.feature.transactions

import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.MoneyText
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.CaughtUpState
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsSearchField
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.repo.PagedState
import org.koin.compose.viewmodel.koinViewModel
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView

@Composable
fun TransactionsRoute(
    onOpenTransaction: (id: String, fromReview: Boolean) -> Unit,
    vm: TransactionsViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // The needsReview / categoryId / month nav arguments are read once, in the ViewModel. Re-applying
    // them here would snap the list back to Needs review every time you come back from a detail.
    MessageEffect(state.message, onShown = { vm.onAction(TransactionsAction.MessageShown) }, onUndo = { vm.onAction(TransactionsAction.Undo(it)) })
    TransactionsScreen(state, vm::onAction, onOpenTransaction)
    state.sheet?.let { FilterSheetContent(state, it, vm::onAction) }
}

/** m-transactions / m-transactions-review. Stateless. */
@Composable
fun TransactionsScreen(
    state: TransactionsUiState,
    onAction: (TransactionsAction) -> Unit,
    onOpenTransaction: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reviewing = state.filters.view == TxnView.NeedsReview
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.txns_title))
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            QsSearchField(
                value = state.searchText,
                onValueChange = { onAction(TransactionsAction.Search(it)) },
                placeholder = stringResource(R.string.txns_search_placeholder),
                label = stringResource(R.string.txns_search_label),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            FilterChips(state, onAction)
        }
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(TransactionsAction.Sync) }, modifier = Modifier.weight(1f)) {
            when {
                state.loading -> Column(Modifier.fillMaxSize().padding(16.dp)) { SkeletonList(rows = 6) }
                state.error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    ErrorState(state.error, onRetry = { onAction(TransactionsAction.Retry) })
                }
                state.isEmpty -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    when {
                        state.filters.narrowed -> EmptyState(
                            title = stringResource(R.string.txns_empty_title),
                            body = stringResource(R.string.txns_empty_body),
                            icon = QsIcons.Search,
                            actionLabel = stringResource(R.string.txns_clear_filters),
                            onAction = { onAction(TransactionsAction.ClearFilters) },
                        )
                        reviewing -> CaughtUpState(stringResource(R.string.txns_review_done))
                        else -> EmptyState(title = stringResource(R.string.txns_empty_month_title), body = stringResource(R.string.txns_empty_month_body), icon = QsIcons.Transactions)
                    }
                }
                else -> TransactionList(state, reviewing, onAction, onOpenTransaction)
            }
        }
        // With a Date filter: what the filtered list adds up to, pinned above the bottom navigation.
        state.total?.let { FilterTotalBar(it) }
    }
}

/**
 * With a Date filter: what the expenses in the filtered list add up to (the server totals every match, not
 * only the pages loaded). Purchases minus refunds; card payments, transfers and income aren't expenses.
 */
@Composable
private fun FilterTotalBar(total: FilterTotal) {
    val c = QsTheme.colors
    QsBottomActionBar(
        Modifier.semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            if (total.loading && total.amount == null) stateDescription = "Adding up"
        },
    ) {
        if (total.failed) {
            Text(stringResource(R.string.txns_total_failed), style = QsTheme.type.caption, color = c.muted)
            return@QsBottomActionBar
        }
        Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (total.amount != null) pluralStringResource(R.plurals.txns_total_count, total.count, total.count) else "",
                style = QsTheme.type.caption,
                color = c.muted,
                modifier = Modifier.weight(1f),
            )
            Text(stringResource(R.string.txns_total), style = QsTheme.type.caption, color = c.muted)
            // Keep the last total visible (muted) while a new one loads, so the bar doesn't jump.
            MoneyText(total.amount ?: "—", style = QsTheme.type.bodyStrong.copy(fontFeatureSettings = TabularNumbers), muted = total.amount == null || total.loading)
        }
    }
}

@Composable
private fun FilterChips(state: TransactionsUiState, onAction: (TransactionsAction) -> Unit) {
    val label = stringResource(R.string.txns_filters)
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // View switch (one choice) …
        QsFilterChip(stringResource(R.string.txns_filter_all), state.filters.view == TxnView.All, { onAction(TransactionsAction.SetView(TxnView.All)) })
        QsFilterChip(
            if (state.reviewCount > 0) stringResource(R.string.txns_filter_review, state.reviewCount) else stringResource(R.string.txns_filter_review_zero),
            state.filters.view == TxnView.NeedsReview,
            { onAction(TransactionsAction.SetView(TxnView.NeedsReview)) },
        )
        // … then a hairline, then the filters (each on/off), so the two groups don't read as one set.
        Box(
            // The Row's 8dp spacing puts an 8dp gap either side of the 1dp hairline.
            Modifier
                .align(Alignment.CenterVertically)
                .width(1.dp)
                .height(32.dp)
                .background(QsTheme.colors.hairline),
        )
        QsFilterChip(
            state.dateFilterName ?: stringResource(R.string.txns_filter_date),
            state.filters.dates != null,
            { onAction(TransactionsAction.OpenSheet(FilterSheet.Date)) },
            icon = QsIcons.Calendar,
            dropdown = true,
            role = Role.Checkbox,
        )
        QsFilterChip(stringResource(R.string.txns_filter_pending), state.filters.pending, { onAction(TransactionsAction.TogglePending) }, icon = QsIcons.Clock, role = Role.Checkbox)
        QsFilterChip(
            state.categoryFilterName ?: stringResource(R.string.txns_filter_category),
            state.filters.categoryId != null,
            { onAction(TransactionsAction.OpenSheet(FilterSheet.Category)) },
            dropdown = true,
            role = Role.Checkbox,
        )
        QsFilterChip(
            state.accountFilterName ?: stringResource(R.string.txns_filter_account),
            state.filters.accountId != null,
            { onAction(TransactionsAction.OpenSheet(FilterSheet.Account)) },
            dropdown = true,
            role = Role.Checkbox,
        )
    }
}

/** Sample-data state (previews, Paparazzi). */
fun previewTransactionsState(
    view: TxnView = TxnView.All,
    data: FakeQualitySpendData = FakeQualitySpendData(),
    items: List<Transaction>? = null,
): TransactionsUiState {
    val list = items ?: if (view == TxnView.NeedsReview) data.transactions.filter { it.needsReview } else data.transactions
    return transactionsUiState(
        PagedState(items = list, loaded = true, endReached = true),
        data.categories, data.labels, data.connections.flatMap { it.accounts },
        data.transactions.count { it.needsReview }, data.today,
        TransactionsUiState(filters = TxnFilters(view = view)),
    )
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun TransactionsPreview() {
    QualitySpendTheme { TransactionsScreen(previewTransactionsState(), {}, { _, _ -> }) }
}
