package com.qualityspend.app.feature.transactions

import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsCard
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.res.pluralStringResource
import com.qualityspend.app.ui.designsystem.components.PickerRowMinHeight
import com.qualityspend.app.ui.designsystem.components.PickerList
import kotlinx.datetime.LocalDate
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.OptionRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsSearchField
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.repo.PagedState
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import com.qualityspend.shared.model.Transaction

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
            state.total?.let { FilterTotalRow(it, Modifier.padding(horizontal = 16.dp)) }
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
                        reviewing -> EmptyState(title = stringResource(R.string.txns_review_done_title), body = stringResource(R.string.txns_review_done_body))
                        else -> EmptyState(title = stringResource(R.string.txns_empty_month_title), body = stringResource(R.string.txns_empty_month_body), icon = QsIcons.Transactions)
                    }
                }
                else -> TransactionList(state, reviewing, onAction, onOpenTransaction)
            }
        }
    }
}

/**
 * With a Date filter: what everything in the filtered list adds up to (the server totals every match,
 * not only the pages loaded). Purchases minus refunds; payments and transfers are counted but not added.
 */
@Composable
private fun FilterTotalRow(total: FilterTotal, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val label = stringResource(R.string.txns_total)
    val count = pluralStringResource(R.plurals.txns_total_count, total.count, total.count)
    val excluded = if (total.excludedCount > 0) pluralStringResource(R.plurals.txns_total_excluded, total.excludedCount, total.excludedCount) else null
    val details = listOfNotNull(count, excluded).joinToString(" · ")
    QsCard(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                if (total.loading && total.amount == null) stateDescription = "Adding up"
            },
    ) {
        if (total.failed) {
            Text(stringResource(R.string.txns_total_failed), style = QsTheme.type.caption, color = c.muted)
            return@QsCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = QsTheme.type.captionMedium, color = c.muted)
                if (total.amount != null) Text(details, style = QsTheme.type.caption, color = c.muted)
            }
            // Keep the last total visible (muted) while a new one loads, so the row doesn't jump.
            MoneyText(total.amount ?: "—", muted = total.amount == null || total.loading)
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

@Composable
private fun TransactionList(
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
        state.staleError?.let { msg -> item(key = "stale") { InlineErrorBanner(msg, onRetry = { onAction(TransactionsAction.Retry) }) } }
        if (reviewing) item(key = "intro") { HelperText(stringResource(R.string.txns_review_intro)) }
        items(state.groups, key = { it.header }) { group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(group.header)
                QsListCard(group.rows) { row ->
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
private fun SwipeableRow(row: TransactionRowModel, onOpen: () -> Unit, onMarkReviewed: () -> Unit) {
    if (!row.needsReview) {
        TransactionRow(row, onClick = onOpen)
        return
    }
    val c = QsTheme.colors
    val actionLabel = stringResource(R.string.txns_swipe_reviewed)
    val swipe = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
        onDismiss = {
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

@Composable
fun FilterSheetContent(state: TransactionsUiState, sheet: FilterSheet, onAction: (TransactionsAction) -> Unit, asSheet: Boolean = true) {
    if (sheet == FilterSheet.Date) {
        DateFilterSheet(state, onAction, asSheet)
        return
    }
    val any = stringResource(if (sheet == FilterSheet.Category) R.string.categories_any else R.string.txns_any_account)
    FeatureSheet(
        title = stringResource(if (sheet == FilterSheet.Category) R.string.txns_filter_category_sheet else R.string.txns_filter_account_sheet),
        onDismiss = { onAction(TransactionsAction.CloseSheet) },
        asSheet = asSheet,
    ) {
        val options = (if (sheet == FilterSheet.Category) state.categoryOptions else state.accountOptions)
            .map { if (it.id == null) it.copy(name = any) else it }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(options, onPick = { o ->
                onAction(if (sheet == FilterSheet.Category) TransactionsAction.PickCategory(o.id) else TransactionsAction.PickAccount(o.id))
            })
        }
    }
}

/**
 * "Date": any time, a custom range (one dialog), a year chip, or a month. Every choice applies at
 * once and closes the sheet (no Done button), like the category and account sheets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateFilterSheet(state: TransactionsUiState, onAction: (TransactionsAction) -> Unit, asSheet: Boolean) {
    val dates = state.filters.dates
    var rangeOpen by rememberSaveable { mutableStateOf(false) }
    FeatureSheet(
        title = stringResource(R.string.txns_filter_date_sheet),
        onDismiss = { onAction(TransactionsAction.CloseSheet) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QsListCard(Modifier.selectableGroup()) {
                OptionRow(stringResource(R.string.txns_date_any), dates == null, { onAction(TransactionsAction.PickDates(null)) }, Modifier.heightIn(min = PickerRowMinHeight))
                QsDivider()
                OptionRow(
                    stringResource(R.string.txns_date_range),
                    dates is DateFilter.Range,
                    { rangeOpen = true },
                    Modifier.heightIn(min = PickerRowMinHeight),
                    subtitle = (dates as? DateFilter.Range)?.label ?: stringResource(R.string.txns_date_range_hint),
                    icon = QsIcons.Calendar,
                )
            }
            SectionHeader(stringResource(R.string.txns_date_year))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.yearOptions.forEach { y ->
                    QsFilterChip(y.toString(), dates == DateFilter.InYear(y), { onAction(TransactionsAction.PickDates(DateFilter.InYear(y))) }, role = Role.RadioButton)
                }
            }
            SectionHeader(stringResource(R.string.txns_date_month))
            QsListCard(state.monthOptions, Modifier.selectableGroup()) { m ->
                OptionRow(Formatters.monthTitle(m), dates == DateFilter.InMonth(m), { onAction(TransactionsAction.PickDates(DateFilter.InMonth(m))) }, Modifier.heightIn(min = PickerRowMinHeight))
            }
        }
    }
    if (rangeOpen) {
        DateRangeDialog(
            initial = dates as? DateFilter.Range,
            today = state.today,
            onDismiss = { rangeOpen = false },
            onPick = { range ->
                rangeOpen = false
                onAction(TransactionsAction.PickDates(range))
            },
        )
    }
}

private const val DAY_MS = 86_400_000L
private fun LocalDate.utcMillis(): Long = toEpochDays().toLong() * DAY_MS
private fun localDateOf(utcMillis: Long): LocalDate = LocalDate.fromEpochDays((utcMillis / DAY_MS).toInt())

/** Material date-range picker in our colors; one tap on a day picks a single-day range. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeDialog(initial: DateFilter.Range?, today: LocalDate?, onDismiss: () -> Unit, onPick: (DateFilter.Range) -> Unit) {
    val c = QsTheme.colors
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initial?.from?.utcMillis(),
        initialSelectedEndDateMillis = initial?.to?.utcMillis(),
        initialDisplayedMonthMillis = (initial?.from ?: today)?.utcMillis(),
    )
    val colors = DatePickerDefaults.colors(
        containerColor = c.surface,
        titleContentColor = c.muted,
        headlineContentColor = c.ink,
        weekdayContentColor = c.muted,
        subheadContentColor = c.muted,
        navigationContentColor = c.ink,
        yearContentColor = c.ink,
        dayContentColor = c.ink,
        selectedDayContainerColor = c.accent,
        selectedDayContentColor = c.onAccent,
        dayInSelectionRangeContainerColor = c.accentSoft,
        dayInSelectionRangeContentColor = c.ink,
        todayContentColor = c.accent,
        todayDateBorderColor = c.accent,
        dividerColor = c.hairline,
    )
    val start = picker.selectedStartDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            QsTextButton(
                stringResource(R.string.txns_date_range_apply),
                { start?.let { s -> onPick(DateFilter.range(localDateOf(s), localDateOf(picker.selectedEndDateMillis ?: s))) } },
                enabled = start != null,
            )
        },
        dismissButton = { QsTextButton(stringResource(R.string.common_cancel), onDismiss, muted = true) },
        colors = colors,
    ) {
        DateRangePicker(
            state = picker,
            modifier = Modifier.weight(1f),
            colors = colors,
            title = { Text(stringResource(R.string.txns_date_range), style = QsTheme.type.captionMedium, color = c.muted, modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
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
