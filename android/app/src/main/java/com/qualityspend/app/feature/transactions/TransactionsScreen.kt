package com.qualityspend.app.feature.transactions

import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.MoneyText
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.res.pluralStringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.qsFadeIn
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.components.rememberTalkBackFocus
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.MatchingCount
import com.qualityspend.shared.display.SelectAllOffer
import com.qualityspend.shared.display.SelectionView
import com.qualityspend.shared.display.TransactionSelection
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
    BackHandler(enabled = state.selecting != null) { vm.onAction(TransactionsAction.CancelSelecting) }
    TransactionsScreen(state, vm::onAction, onOpenTransaction)
    state.sheet?.let { FilterSheetContent(state, it, vm::onAction) }
    state.bulkSheet?.let { BulkSheetContent(state, it, vm::onAction) }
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
    val selecting = state.selecting
    val large = isLargeFontScale()
    val haptics = rememberQsHaptics()
    val focus = rememberTalkBackFocus()
    // Where selecting was started: a long-pressed row, or Select (null). TalkBack goes back there.
    var startRow by remember { mutableStateOf<String?>(null) }
    val start = { id: String? ->
        startRow = id
        onAction(TransactionsAction.StartSelecting(id))
    }
    var wasSelecting by remember { mutableStateOf(selecting != null) }
    LaunchedEffect(selecting != null) {
        val now = selecting != null
        if (now == wasSelecting) return@LaunchedEffect
        wasSelecting = now
        focus.moveTo(if (now) FOCUS_TITLE else if (startRow != null) FOCUS_ROW else FOCUS_SELECT)
    }
    Column(modifier.fillMaxSize()) {
        QsTopBar(
            title = selecting?.title ?: stringResource(R.string.txns_title),
            onBack = if (selecting != null) ({ onAction(TransactionsAction.CancelSelecting) }) else null,
            backLabel = BulkDisplay.CANCEL_LABEL,
            backIcon = QsIcons.Close,
            titleModifier = focus.target(FOCUS_TITLE).then(if (selecting != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        ) {
            // The button's text lines up with the 16dp gutter: at the end of the title's row, or at the start of its own.
            val inGutter = Modifier.offset(x = if (large) (-12).dp else 12.dp)
            when {
                // At large text the search box stays and select-all takes Select's row (§3.9), so no row above the list moves.
                selecting != null -> if (large) {
                    Box(Modifier.fillMaxWidth()) {
                        QsTextButton(BulkDisplay.SELECT, {}, Modifier.alpha(0f).clearAndSetSemantics {}, enabled = false)
                        // Beside a button this wide "Select up to 1,000 at once." would be off screen, so it takes the row. No
                        // "Search: costco": the search box is right below.
                        val offer = selecting.tooMany?.let(SelectAllOffer::Note) ?: selecting.offer
                        SelectAll(offer, selecting.caption, onAction, Modifier.matchParentSize(), large = true)
                    }
                }
                state.canSelect -> QsTextButton(BulkDisplay.SELECT, { start(null) }, inGutter.then(focus.target(FOCUS_SELECT)))
            }
        }
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selecting != null && !large) {
                // The search box's height exactly.
                val caption = selecting.tooMany ?: selecting.caption ?: selecting.searchCaption
                SelectAll(selecting.offer, caption, onAction, Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(48.dp), large = false)
            } else {
                QsSearchField(
                    value = state.searchText,
                    onValueChange = { onAction(TransactionsAction.Search(it)) },
                    placeholder = stringResource(R.string.txns_search_placeholder),
                    label = stringResource(R.string.txns_search_label),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            FilterChips(state, onAction)
        }
        SyncRefreshBox(
            syncing = state.syncing,
            onSync = { onAction(TransactionsAction.Sync) },
            modifier = Modifier.weight(1f),
            enabled = selecting == null,
        ) {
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
                else -> TransactionList(
                    state, reviewing, onAction, onOpenTransaction,
                    RowSelection(
                        ticked = selecting?.ticked,
                        onToggle = { id ->
                            haptics.tick()
                            onAction(TransactionsAction.ToggleRow(id))
                        },
                        onLongPress = { id ->
                            haptics.confirm()
                            start(id)
                        },
                        rowModifier = { id -> if (id == startRow) focus.target(FOCUS_ROW) else Modifier },
                    ),
                )
            }
        }
        // One pinned bar above the bottom navigation: what to do with the ticked rows, or, with a Date filter, what the
        // filtered list adds up to.
        if (selecting != null) SelectionBar(selecting, onAction) else state.total?.let { FilterTotalBar(it) }
    }
}

private const val FOCUS_TITLE = "title"
private const val FOCUS_SELECT = "select"
private const val FOCUS_ROW = "row"

/**
 * "Select all 13 shown" (or what [offer] says) with a muted [caption] at the end. [modifier] fixes the height: at large text
 * what doesn't fit scrolls.
 */
@Composable
private fun SelectAll(offer: SelectAllOffer?, caption: String?, onAction: (TransactionsAction) -> Unit, modifier: Modifier, large: Boolean) {
    val c = QsTheme.colors
    if (offer is SelectAllOffer.Note) {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Text(offer.text, style = QsTheme.type.caption, color = c.muted)
        }
        return
    }
    Row(
        if (large) modifier.horizontalScroll(rememberScrollState()) else modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (offer != null) QsTextButton(offer.text, { onAction(TransactionsAction.SelectAll) }, Modifier.offset(x = (-12).dp))
        if (caption != null) {
            Text(
                caption,
                modifier = if (large) Modifier else Modifier.weight(1f),
                style = QsTheme.type.caption,
                color = c.muted,
                textAlign = TextAlign.End,
                maxLines = if (large) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What to do with the ticked rows, in the total bar's place. Stacked at large text. */
@Composable
private fun SelectionBar(view: SelectionView, onAction: (TransactionsAction) -> Unit) {
    val category = @Composable { m: Modifier ->
        QsPrimaryButton(BulkDisplay.SET_CATEGORY, { onAction(TransactionsAction.OpenBulkSheet(BulkSheet.Category)) }, m, enabled = view.canAct)
    }
    val labels = @Composable { m: Modifier ->
        QsSecondaryButton(
            BulkDisplay.LABELS, { onAction(TransactionsAction.OpenBulkSheet(BulkSheet.Labels)) }, m,
            icon = QsIcons.Tag, enabled = view.canAct, size = QsButtonSize.Large,
        )
    }
    QsBottomActionBar(Modifier.qsFadeIn()) {
        if (isLargeFontScale()) {
            category(Modifier.fillMaxWidth())
            labels(Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                category(Modifier.weight(1f))
                labels(Modifier.weight(1f))
            }
        }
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
    /** Selecting: the ticked ids (null = not selecting). */
    ticked: Set<String>? = null,
    allMatching: Boolean = false,
    /** What the server says match; more than [items] = more to load. */
    matching: Int? = null,
    filters: TxnFilters = TxnFilters(view = view),
): TransactionsUiState {
    val list = items ?: if (view == TxnView.NeedsReview) data.transactions.filter { it.needsReview } else data.transactions
    return transactionsUiState(
        PagedState(items = list, loaded = true, endReached = matching == null || matching <= list.size),
        data.categories, data.labels, data.connections.flatMap { it.accounts },
        data.transactions.count { it.needsReview }, data.today,
        TransactionsUiState(
            filters = filters,
            searchText = filters.search,
            selection = ticked?.let { TransactionSelection(filters, it, allMatching) },
            matching = matching?.let { MatchingCount(filters, it) },
        ),
    )
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun TransactionsPreview() {
    QualitySpendTheme { TransactionsScreen(previewTransactionsState(), {}, { _, _ -> }) }
}
