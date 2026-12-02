package com.qualityspend.app.feature.budgets

import com.qualityspend.app.feature.goals.SetAsideSummary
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
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val goals by goalsVm.state.collectAsStateWithLifecycle()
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
    )
    GoalSheets(goals, goalsVm::onAction)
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
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.budgets_title)) {
            // Edit budgets is about the month's categories: only on Spending.
            if (!state.saving) QsTextButton(stringResource(R.string.budgets_edit), onEditBudgets)
        }
        QsSegmentedControl(
            options = listOf(stringResource(R.string.budgets_view_spending), stringResource(R.string.budgets_view_saving)),
            selectedIndex = if (state.saving) 1 else 0,
            onSelect = { onAction(BudgetsAction.ShowSaving(it == 1)) },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
        )
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(BudgetsAction.Sync) }, modifier = Modifier.weight(1f)) {
            // Each side keeps its own scroll position.
            val spendingScroll = rememberScrollState()
            val savingScroll = rememberScrollState()
            val scroll = if (state.saving) savingScroll else spendingScroll
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.saving) {
                    // Goals aren't tied to a month: no month switcher here.
                    SetAsideSummary(goals.setAside)
                    SavingSection(goals, onGoalAction, showHeader = false)
                    return@Column
                }
                MonthSwitcher(state, onAction)
                when {
                    state.loading -> SkeletonList(rows = 7)
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(BudgetsAction.Retry) })
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(BudgetsAction.Retry) }) }
                        if (state.rows.isNotEmpty()) RolloverNote(state.rolloverText)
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
                            CategoryBudgets(state, onOpenCategory)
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
private fun MonthSwitcher(state: BudgetsUiState, onAction: (BudgetsAction) -> Unit) {
    val c = QsTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsIconButton(QsIcons.ChevronLeft, stringResource(R.string.budgets_prev, state.prevTitle), { onAction(BudgetsAction.PrevMonth) }, outlined = true)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(state.monthTitle, style = QsTheme.type.monthTitle, color = c.ink, modifier = Modifier.semantics { heading() })
            if (state.summaryLine.isNotEmpty()) {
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
private fun RolloverNote(text: String) {
    val c = QsTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(QsIcons.Sync, contentDescription = null, tint = c.muted, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(text) }
                append(" ")
                append(stringResource(R.string.budgets_rollover_note))
            },
            style = QsTheme.type.caption,
            color = c.muted,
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

@Composable
private fun CategoryBudgets(state: BudgetsUiState, onOpenCategory: (String) -> Unit) {
    val c = QsTheme.colors
    val listLabel = stringResource(R.string.budgets_category_list)
    QsListCard(Modifier.semantics { contentDescription = listLabel }) {
        state.rows.forEachIndexed { i, row ->
            val id = row.categoryId
            BudgetProgressRow(
                row,
                onClick = id?.let { { onOpenCategory(it) } },
                onClickLabel = stringResource(R.string.budgets_show_transactions, row.categoryName),
            )
            if (i < state.rows.lastIndex || state.trackOnly.isNotEmpty()) QsDivider()
        }
        state.trackOnly.forEachIndexed { i, row ->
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
                Column(Modifier.weight(1f)) {
                    Text(row.name, style = QsTheme.type.bodyMedium, color = c.ink)
                    Text(stringResource(R.string.budgets_track_only), style = QsTheme.type.caption, color = c.muted)
                }
                MoneyText(row.spent)
                Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(16.dp))
            }
            if (i < state.trackOnly.lastIndex) QsDivider()
        }
    }
}

fun previewBudgetsState(data: FakeQualitySpendData = FakeQualitySpendData()): BudgetsUiState =
    budgetsUiState(Loadable(data.budget), data.month, data.today, data.transactions.count { it.isUncategorized })

@Preview(widthDp = 390, heightDp = 1000)
@Composable
private fun BudgetsPreview() {
    QualitySpendTheme { BudgetsScreen(previewBudgetsState(), {}, {}, {}, {}, goals = previewGoalsState()) }
}
