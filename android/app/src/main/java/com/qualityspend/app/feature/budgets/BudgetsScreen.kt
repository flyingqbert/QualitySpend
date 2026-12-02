package com.qualityspend.app.feature.budgets

import com.qualityspend.app.feature.bills.BillsSheets
import com.qualityspend.app.feature.bills.BillsContent
import com.qualityspend.app.feature.bills.BillsAction
import com.qualityspend.app.feature.bills.BillsUiState
import com.qualityspend.app.feature.bills.BillsViewModel
import androidx.compose.foundation.layout.offset
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.FeatureIcons
import androidx.compose.foundation.layout.Box
import kotlinx.coroutines.launch
import com.qualityspend.app.ui.designsystem.components.CategorySwatch
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.animateBounds
import androidx.compose.animation.ExperimentalSharedTransitionApi
import com.qualityspend.app.ui.designsystem.components.QsSegmentedControl
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import androidx.compose.runtime.LaunchedEffect
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.goals.GoalSheets
import com.qualityspend.app.feature.goals.GoalsAction
import com.qualityspend.app.feature.goals.GoalsUiState
import com.qualityspend.app.feature.goals.GoalsViewModel
import com.qualityspend.app.feature.goals.SavingSection
import com.qualityspend.app.feature.goals.previewGoalsState
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.datetime.YearMonth

@Composable
fun BudgetsRoute(
    onEditBudgets: (YearMonth) -> Unit,
    onReviewUncategorized: () -> Unit,
    onManageCategories: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit,
    vm: BudgetsViewModel = org.koin.compose.viewmodel.koinViewModel(),
    goalsVm: GoalsViewModel = org.koin.compose.viewmodel.koinViewModel(),
    billsVm: BillsViewModel = org.koin.compose.viewmodel.koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val goals by goalsVm.state.collectAsStateWithLifecycle()
    val bills by billsVm.state.collectAsStateWithLifecycle()
    // Bills follows the month switcher.
    LaunchedEffect(state.month) { state.month?.let(billsVm::setMonth) }
    MessageEffect(bills.message, onShown = { billsVm.onAction(BillsAction.MessageShown) })
    MessageEffect(state.message, onShown = { vm.onAction(BudgetsAction.MessageShown) })
    MessageEffect(goals.message, onShown = { goalsVm.onAction(GoalsAction.MessageShown) }, onUndo = { goalsVm.onAction(GoalsAction.Undo(it)) })
    MessageEffect(goals.plaidMessage, onShown = { goalsVm.onAction(GoalsAction.PlaidMessageShown) })
    // "Link an account" from the goal editor when there's nowhere to save yet.
    val openPlaid = rememberPlaidLinkLauncher { goalsVm.onAction(GoalsAction.PlaidFinished(it)) }
    LaunchedEffect(goals.pendingPlaidLink) {
        goals.pendingPlaidLink?.let {
            goalsVm.onAction(GoalsAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    BudgetsScreen(
        state, vm::onAction, { onEditBudgets(vm.currentMonth()) }, onReviewUncategorized, onManageCategories,
        onOpenCategory = { id -> onOpenCategory(id, vm.currentMonth()) },
        goals = goals,
        onGoalAction = goalsVm::onAction,
        bills = bills,
        onBillsAction = billsVm::onAction,
    )
    GoalSheets(goals, goalsVm::onAction)
    if (state.view == BudgetsView.Bills) BillsSheets(bills, billsVm::onAction)
}

/** m-budgets. Stateless. */
@Composable
fun BudgetsScreen(
    state: BudgetsUiState,
    onAction: (BudgetsAction) -> Unit,
    onEditBudgets: () -> Unit,
    onReviewUncategorized: () -> Unit,
    onManageCategories: () -> Unit,
    modifier: Modifier = Modifier,
    /** A category row: that category's transactions for the shown month. */
    onOpenCategory: (categoryId: String) -> Unit = {},
    /** Budgets › Saving (savings goals); their sheets are shown by the Route. */
    goals: GoalsUiState = GoalsUiState(),
    onGoalAction: (GoalsAction) -> Unit = {},
    /** Budgets › Bills (the bill sheet); its sheets are shown by the Route. */
    bills: BillsUiState = BillsUiState(),
    onBillsAction: (BillsAction) -> Unit = {},
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.budgets_title)) {
            // Edit budgets is about the month's categories: only on Spending.
            if (state.view == BudgetsView.Spending) QsTextButton(stringResource(R.string.budgets_edit), onEditBudgets)
        }
        QsSegmentedControl(
            options = listOf(stringResource(R.string.budgets_view_spending), stringResource(R.string.budgets_view_saving), stringResource(R.string.budgets_view_bills)),
            selectedIndex = state.view.ordinal,
            onSelect = { onAction(BudgetsAction.ShowView(BudgetsView.entries[it])) },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        )
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(BudgetsAction.Sync) }, modifier = Modifier.weight(1f)) {
            // Each side keeps its own scroll position.
            val spendingScroll = rememberScrollState()
            val savingScroll = rememberScrollState()
            val billsScroll = rememberScrollState()
            val scroll = when (state.view) {
                BudgetsView.Spending -> spendingScroll
                BudgetsView.Saving -> savingScroll
                BudgetsView.Bills -> billsScroll
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.view == BudgetsView.Bills) {
                    MonthSwitcher(state, onAction, showSummary = false)
                    BillsContent(bills, onBillsAction)
                    return@Column
                }
                if (state.view == BudgetsView.Saving) {
                    // Goals aren't tied to a month: no month switcher here.
                    SavingSection(goals, onGoalAction, showHeader = false)
                    return@Column
                }
                MonthSwitcher(state, onAction)
                // The piece of the spending bar that's selected (its category id, or "other"); cleared on a new month.
                var selected by rememberSaveable(state.month?.toString()) { mutableStateOf<String?>(null) }
                var colorsInfo by rememberSaveable { mutableStateOf(false) }
                if (colorsInfo) ColorsInfoSheet(onDismiss = { colorsInfo = false })
                val finders = remember(state.lines.map { it.categoryId }) { state.lines.associate { it.categoryId to BringIntoViewRequester() } }
                val scope = rememberCoroutineScope()
                when {
                    state.loading -> SkeletonList(rows = 7)
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(BudgetsAction.Retry) })
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(BudgetsAction.Retry) }) }
                        if (state.segments.isNotEmpty()) {
                            SpendingBar(
                                state, selected,
                                onSelect = { key ->
                                    selected = key
                                    val first = state.lines.firstOrNull { it.segmentKey == key }?.categoryId
                                    first?.let { id -> scope.launch { finders[id]?.bringIntoView() } }
                                },
                                onColorsInfo = { colorsInfo = true },
                            )
                        }
                        state.uncategorizedAmount?.let { UncategorizedCard(it, state.uncategorizedCaption, onReviewUncategorized) }
                        if (state.rows.isEmpty() && state.trackOnly.isEmpty()) {
                            EmptyState(
                                title = stringResource(R.string.budgets_empty_title),
                                body = stringResource(R.string.budgets_empty_body),
                                icon = QsIcons.Budgets,
                                actionLabel = stringResource(R.string.budgets_edit),
                                onAction = onEditBudgets,
                            )
                        } else {
                            CategoryBudgets(state, selected, finders, onOpenCategory)
                        }
                        QsListCard {
                            NavigationRow(stringResource(R.string.budgets_manage_categories), onManageCategories, icon = QsIcons.Categories)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthSwitcher(state: BudgetsUiState, onAction: (BudgetsAction) -> Unit, showSummary: Boolean = true) {
    val c = QsTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsIconButton(QsIcons.ChevronLeft, stringResource(R.string.budgets_prev, state.prevTitle), { onAction(BudgetsAction.PrevMonth) }, outlined = true)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(state.monthTitle, style = QsTheme.type.monthTitle, color = c.ink, modifier = Modifier.semantics { heading() })
            if (showSummary && state.summaryLine.isNotEmpty()) {
                Text(state.summaryLine, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = c.muted, textAlign = TextAlign.Center)
            }
        }
        QsIconButton(
            QsIcons.ChevronRight,
            stringResource(R.string.budgets_next, state.nextTitle),
            { onAction(BudgetsAction.NextMonth) },
            outlined = true,
            enabled = state.canGoNext,
            tint = if (state.canGoNext) c.ink else c.hairline,
        )
    }
}

@Composable
private fun UncategorizedCard(amount: String, caption: String, onReview: () -> Unit) {
    val c = QsTheme.colors
    QsCard(
        dashed = true,
        onClick = onReview,
        onClickLabel = stringResource(R.string.budgets_review_a11y, amount),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(Modifier.heightIn(min = 40.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = c.ink)) { append(stringResource(R.string.budgets_uncategorized)) }
                        withStyle(SpanStyle(color = c.muted, fontFeatureSettings = TabularNumbers)) { append(" · $amount") }
                    },
                    style = QsTheme.type.body,
                )
                Text(caption, style = QsTheme.type.caption, color = c.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.budgets_review), style = QsTheme.type.labelStrong, color = c.accent)
                Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * The month's spending as one bar, most spent first (the rows below follow the same order). Tapping a piece finds
 * its category: the piece and its rows stay, the rest fade, the list scrolls to it, and the caption names it.
 * Tapping it again clears. Pieces resize smoothly when the month changes.
 */
@Composable
private fun SpendingBar(state: BudgetsUiState, selected: String?, onSelect: (String?) -> Unit, onColorsInfo: () -> Unit) {
    val c = QsTheme.colors
    val findLabel = stringResource(R.string.budgets_bar_find)
    QsCard {
      Box {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Room on the right for the info button in the corner.
            FlowRow(Modifier.padding(end = 28.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
                Text(state.spentText, style = QsTheme.type.monthTitle.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
                Text(stringResource(R.string.budgets_spent_in, state.monthTitle), style = QsTheme.type.caption, color = c.muted, modifier = Modifier.padding(bottom = 2.dp))
            }
            val barLabel = stringResource(R.string.budgets_bar_label)
            // 48dp tall to tap; the colored bar inside is 28dp.
            Row(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = barLabel }, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                state.segments.forEachIndexed { i, seg ->
                    key(seg.key) {
                        val weight by animateFloatAsState(seg.weight.coerceAtLeast(0.004f), animationSpec = spring(stiffness = Spring.StiffnessMediumLow), label = "segment")
                        val alpha by animateFloatAsState(if (selected == null || selected == seg.key) 1f else 0.3f, label = "segment fade")
                        val shape = RoundedCornerShape(
                            topStart = if (i == 0) 6.dp else 0.dp, bottomStart = if (i == 0) 6.dp else 0.dp,
                            topEnd = if (i == state.segments.lastIndex) 6.dp else 0.dp, bottomEnd = if (i == state.segments.lastIndex) 6.dp else 0.dp,
                        )
                        val toggle = { onSelect(if (selected == seg.key) null else seg.key) }
                        Box(
                            Modifier
                                .weight(weight)
                                .fillMaxHeight()
                                .clickable(onClickLabel = findLabel, role = Role.Button, onClick = toggle)
                                .semantics { contentDescription = seg.text; this.selected = selected == seg.key },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.fillMaxWidth().height(28.dp).alpha(alpha).clip(shape).background(c.category(seg.colorSlot)))
                        }
                    }
                }
            }
            val caption = state.segments.firstOrNull { it.key == selected }?.text ?: stringResource(R.string.budgets_bar_hint)
            Text(
                caption,
                style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers),
                color = if (selected != null) c.ink else c.muted,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // "About the colors": in the card's corner, a full 48dp target pulled into the card's padding.
        QsIconButton(
            FeatureIcons.Info,
            stringResource(R.string.budgets_colors_title),
            onColorsInfo,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-12).dp),
            // Quieter than other icons (still ≥ 3:1 on the card): a footnote, not an action.
            tint = c.muted.copy(alpha = 0.7f),
        )
      }
    }
}

/** Why the bar's colors stay put: the 12-month look back. */
@Composable
fun ColorsInfoSheet(onDismiss: () -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(stringResource(R.string.budgets_colors_title), onDismiss = onDismiss, asSheet = asSheet) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Text(stringResource(R.string.budgets_colors_body), style = QsTheme.type.body, color = c.ink)
            Text(stringResource(R.string.budgets_colors_other), style = QsTheme.type.body, color = c.muted)
        }
    }
}

/**
 * The categories, most spent first, each with its bar color. Rows slide to their new places when the month
 * changes; a row whose bar piece isn't the [selected] one fades. Tapping a row opens its transactions.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun CategoryBudgets(state: BudgetsUiState, selected: String?, finders: Map<String, BringIntoViewRequester>, onOpenCategory: (String) -> Unit) {
    val listLabel = stringResource(R.string.budgets_category_list)
    LookaheadScope {
        QsListCard(Modifier.semantics { contentDescription = listLabel }) {
            state.lines.forEachIndexed { i, line ->
                key(line.categoryId) {
                    val alpha by animateFloatAsState(if (selected == null || selected == line.segmentKey) 1f else 0.35f, label = "row fade")
                    Column(
                        Modifier
                            .animateBounds(this@LookaheadScope)
                            .alpha(alpha)
                            .then(finders[line.categoryId]?.let { Modifier.bringIntoViewRequester(it) } ?: Modifier),
                    ) {
                        if (i > 0) QsDivider()
                        line.budget?.let { row ->
                            BudgetProgressRow(
                                row,
                                onClick = { onOpenCategory(line.categoryId) },
                                onClickLabel = stringResource(R.string.budgets_show_transactions, row.categoryName),
                            )
                        }
                        line.trackOnly?.let { TrackOnlyRowView(it, onOpenCategory) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackOnlyRowView(row: TrackOnlyRow, onOpenCategory: (String) -> Unit) {
    val c = QsTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(
                onClickLabel = stringResource(R.string.budgets_show_transactions, row.name),
                role = Role.Button,
                onClick = { onOpenCategory(row.categoryId) },
            )
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CategorySwatch(row.swatchSlot)
            Column {
                Text(row.name, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(stringResource(R.string.budgets_track_only), style = QsTheme.type.caption, color = c.muted)
            }
        }
        MoneyText(row.spent)
        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(16.dp))
    }
}

fun previewBudgetsState(data: FakeQualitySpendData = FakeQualitySpendData()): BudgetsUiState =
    budgetsUiState(Loadable(data.budget), data.month, data.today, data.transactions.count { it.isUncategorized })

@Preview(widthDp = 390, heightDp = 1000)
@Composable
private fun BudgetsPreview() {
    QualitySpendTheme { BudgetsScreen(previewBudgetsState(), {}, {}, {}, {}, goals = previewGoalsState()) }
}
