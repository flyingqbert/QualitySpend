package com.qualityspend.app.feature.budgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.GraphGear
import com.qualityspend.app.feature.common.GraphPickerSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.SpentGraph
import com.qualityspend.app.feature.transactions.LoadMoreEffect
import com.qualityspend.app.feature.transactions.transactionDays
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.CategoryMonthDisplay
import com.qualityspend.shared.display.CategoryMonthSummary
import com.qualityspend.shared.display.SpendingChartModel
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.prefs.SpendingGraph
import kotlinx.datetime.YearMonth
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun CategoryTransactionsRoute(
    onBack: () -> Unit,
    /** Opened from Overview's Top categories: back returns there, and says so. */
    fromOverview: Boolean = false,
    onOpenTransaction: (id: String) -> Unit,
    vm: CategoryTransactionsViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(
        state.message,
        onShown = { vm.onAction(CategoryTransactionsAction.MessageShown) },
        onUndo = { vm.onAction(CategoryTransactionsAction.Undo(it)) },
    )
    CategoryTransactionsScreen(state, vm::onAction, onBack, onOpenTransaction, fromOverview = fromOverview)
    if (state.graphPickerOpen) {
        GraphPickerSheet(
            state.graph,
            onPick = { vm.onAction(CategoryTransactionsAction.PickGraph(it)) },
            onDismiss = { vm.onAction(CategoryTransactionsAction.CloseGraphPicker) },
        )
    }
}

/** One category's month: its budget and graph, then the purchases that add up to it. Stateless. */
@Composable
fun CategoryTransactionsScreen(
    state: CategoryTransactionsUiState,
    onAction: (CategoryTransactionsAction) -> Unit,
    onBack: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
    fromOverview: Boolean = false,
) {
    Column(modifier.fillMaxSize()) {
        val back = if (fromOverview) R.string.budgets_category_back_overview else R.string.budgets_category_back
        QsTopBar(state.categoryName, onBack = onBack, backLabel = stringResource(back))
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(CategoryTransactionsAction.Sync) }, modifier = Modifier.weight(1f)) {
            when {
                state.error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    ErrorState(state.error, onRetry = { onAction(CategoryTransactionsAction.Retry) })
                }
                state.loading -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { SkeletonList(rows = 6) }
                else -> {
                    val listState = rememberLazyListState()
                    LoadMoreEffect(listState, state.endReached, state.loadingMore, state.groups.size) { onAction(CategoryTransactionsAction.LoadMore) }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        state.staleError?.let { item(key = "stale") { InlineErrorBanner(it, onRetry = { onAction(CategoryTransactionsAction.Retry) }) } }
                        state.summary?.let { s ->
                            item(key = "summary") { CategoryMonthCard(s, state.chart, state.graph, onPickGraph = { onAction(CategoryTransactionsAction.OpenGraphPicker) }) }
                        }
                        if (state.groups.isEmpty()) {
                            item(key = "empty") { EmptyState(title = state.emptyTitle, body = state.emptyBody, icon = QsIcons.Transactions) }
                        }
                        transactionDays(
                            state.groups, state.loadingMore,
                            onOpen = { onOpenTransaction(it.id) },
                            onMarkReviewed = { onAction(CategoryTransactionsAction.MarkReviewed(it.id)) },
                        )
                    }
                }
            }
        }
    }
}

/** Overview's Spent card for one category: the amount, the same graph and gear, then how the budget stands. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryMonthCard(s: CategoryMonthSummary, chart: SpendingChartModel?, graph: SpendingGraph?, onPickGraph: () -> Unit) {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.heading, style = QsTheme.type.captionMedium, color = c.muted, modifier = Modifier.weight(1f).semantics { heading() })
                s.daysLeft?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
                if (chart != null) GraphGear(onPickGraph)
            }
            // Large text: the caption drops under the amount instead of wrapping beside it.
            FlowRow(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                MoneyText(s.spent, style = QsTheme.type.heroAmount)
                Text(s.caption, style = QsTheme.type.caption, color = c.muted)
            }
            if (chart != null && graph != null && graph != SpendingGraph.None) SpentGraph(chart, graph)
            if (s.hasBudget) {
                BudgetProgressBar(progress = s.progress, over = s.over, label = s.barLabel, stateDescription = s.barState, height = 10.dp)
                val small = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers)
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(s.percentText, style = small, color = c.muted, modifier = Modifier.weight(1f))
                    if (s.over) OverByText(s.status, style = QsTheme.type.small) else Text(s.status, style = small, color = c.muted)
                }
                s.carryIn?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
            }
        }
    }
}

/** State from the shared fake data, for previews and Paparazzi. */
fun previewCategoryTransactionsState(
    categoryId: String = FakeQualitySpendData.CAT_HOUSEHOLD,
    month: YearMonth? = null,
    backend: FakeBackend = FakeBackend(),
    local: CategoryTransactionsUiState = CategoryTransactionsUiState(graph = SpendingGraph.Default),
): CategoryTransactionsUiState {
    val m = month ?: backend.data.month
    return categoryTransactionsUiState(
        backend.transactions.pager(CategoryMonthDisplay.filter(categoryId, m)).state.value,
        Loadable(backend.budgets.month(m).value.value),
        Loadable(backend.budgets.categoryDays(m, categoryId).value.value),
        categoryId, m, backend.data.categories, backend.data.labels, backend.data.today, local,
    )
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun CategoryTransactionsPreview() {
    QualitySpendTheme { CategoryTransactionsScreen(previewCategoryTransactionsState(), {}, {}, {}) }
}
