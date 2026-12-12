package com.qualityspend.app.feature.overview

import com.qualityspend.shared.model.GoalsSummary
import org.koin.core.parameter.parametersOf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.feature.common.GraphPickerSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.goals.GoalSheets
import com.qualityspend.app.feature.goals.GoalsAction
import com.qualityspend.app.feature.goals.GoalsViewModel
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Retirement
import com.qualityspend.app.feature.common.rememberAmountPeek
import org.koin.compose.viewmodel.koinViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.qualityspend.app.feature.upcoming.UpcomingCard
import com.qualityspend.app.feature.upcoming.UpcomingSeriesSheet
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.repo.PagedState

@Composable
fun OverviewRoute(
    onOpenTransaction: (id: String) -> Unit,
    /** The Spent card's "N transactions need review": Transactions › Needs review for that month. */
    onOpenReviewList: (YearMonth) -> Unit,
    /** Top categories' "See all budgets": Budgets › Spending on the month shown. */
    onOpenBudgets: (YearMonth) -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit = { _, _ -> },
    /** The Saving card's "All goals": Budgets › Saving. */
    onOpenSaving: () -> Unit = {},
    /** The Retirement card. */
    onOpenRetirement: () -> Unit = {},
    /** The Upcoming card's "See all": the Upcoming screen. */
    onOpenUpcoming: () -> Unit = {},
    /** A charge in the Upcoming series sheet: its purchase. */
    onOpenCharge: (id: String) -> Unit = {},
    /** The Retirement card before setup: "Add a person" (the wizard). */
    onAddRetirementPerson: () -> Unit = {},
    /** "Have an invite code?" on the no-bank card: the shell's Join a family sheet. */
    onJoinFamily: () -> Unit = {},
    /** The top bar's calendar: Year in review, on the year of the month shown. */
    onOpenYear: (Int) -> Unit = {},
    /** A month tapped on Year in review: shown once, then [onMonthOpened] clears it. */
    openMonth: YearMonth? = null,
    onMonthOpened: () -> Unit = {},
    vm: OverviewViewModel = koinViewModel(),
    goalsVm: GoalsViewModel = koinViewModel { parametersOf(false) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val goals by goalsVm.state.collectAsStateWithLifecycle()
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(OverviewAction.PlaidFinished(it)) }
    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(OverviewAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    LaunchedEffect(openMonth) {
        openMonth?.let {
            vm.onAction(OverviewAction.PickMonth(it))
            onMonthOpened()
        }
    }
    MessageEffect(state.message, onShown = { vm.onAction(OverviewAction.MessageShown) })
    // Upcoming: "Not recurring" with Undo, and failed writes.
    val upcomingMessage by vm.upcomingSeries.message.collectAsStateWithLifecycle()
    MessageEffect(upcomingMessage, onShown = vm.upcomingSeries::messageShown, onUndo = vm.upcomingSeries::undo)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAction(OverviewAction.Resumed) }
    // Goal sheets (from the Saving card). Their link flow is the one above: Overview launches it and shows its result.
    MessageEffect(goals.message, onShown = { goalsVm.onAction(GoalsAction.MessageShown) }, onUndo = { goalsVm.onAction(GoalsAction.Undo(it)) })
    OverviewScreen(
        state, vm::onAction, onOpenTransaction, onOpenReviewList, { state.month?.let(onOpenBudgets) }, onOpenAccounts, onOpenCategory,
        onOpenGoal = { goalsVm.onAction(GoalsAction.Open(it)) },
        onOpenSaving = onOpenSaving,
        onOpenRetirement = onOpenRetirement,
        onAddRetirementPerson = onAddRetirementPerson,
        onJoinFamily = onJoinFamily,
        onOpenYear = onOpenYear,
        onOpenUpcoming = onOpenUpcoming,
    )
    GoalSheets(goals, goalsVm::onAction)
    val upcomingSheet by vm.upcomingSheet.collectAsStateWithLifecycle()
    upcomingSheet?.let { sheet ->
        UpcomingSeriesSheet(
            sheet,
            onDismiss = vm.upcomingSeries::close,
            onOpenCharge = { id ->
                vm.upcomingSeries.close()
                onOpenCharge(id)
            },
            onRetryCharges = vm.upcomingSeries::retryCharges,
            onNotRecurring = vm.upcomingSeries::notRecurring,
        )
    }
    if (state.monthPickerOpen) MonthPickerSheet(state, vm::onAction)
    if (state.graphPickerOpen) {
        GraphPickerSheet(
            state.spendingGraph,
            onPick = { vm.onAction(OverviewAction.PickGraph(it)) },
            onDismiss = { vm.onAction(OverviewAction.CloseGraphPicker) },
        )
    }
    val recent by vm.recent.collectAsStateWithLifecycle()
    recent?.let { sheet ->
        RecentTransactionsSheet(
            sheet,
            onDismiss = { vm.onAction(OverviewAction.CloseRecent) },
            onOpen = { id ->
                vm.onAction(OverviewAction.CloseRecent)
                onOpenTransaction(id)
            },
            onRetry = { vm.onAction(OverviewAction.OpenRecent) },
        )
    }
}

/** m-home. Stateless; previews and Paparazzi render this. */
@Composable
fun OverviewScreen(
    state: OverviewUiState,
    onAction: (OverviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    /** The Spent card's "N transactions need review": Transactions › Needs review for that month. */
    onOpenReviewList: (YearMonth) -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCategory: (categoryId: String, month: YearMonth) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    /** A row on the Saving card: that goal's sheet. */
    onOpenGoal: (goalId: String) -> Unit = {},
    /** The Saving card's "All goals": Budgets › Saving. */
    onOpenSaving: () -> Unit = onOpenBudgets,
    onOpenRetirement: () -> Unit = {},
    onAddRetirementPerson: () -> Unit = {},
    /** "Have an invite code?": the shell's Join a family sheet. */
    onJoinFamily: () -> Unit = {},
    onOpenYear: (Int) -> Unit = {},
    /** The Upcoming card's "See all". */
    onOpenUpcoming: () -> Unit = {},
) {
    val ownerName = state.familyOwnerName ?: stringResource(R.string.family_owner_fallback)
    // Hide balances: the Retirement card's peek ends when this screen stops (background, rotation, navigating on).
    val peekMillis = rememberAmountPeek { onAction(OverviewAction.MaskAll) }
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.overview_title)) {
            QsIconButton(QsIcons.Calendar, YearReviewDisplay.TITLE, { state.month?.let { onOpenYear(it.year) } }, outlined = true)
            if (state.monthLabel.isNotEmpty()) MonthButton(state.monthLabel, state.monthTitle) { onAction(OverviewAction.OpenMonthPicker) }
        }
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(OverviewAction.Sync) }, modifier = Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    state.loading -> OverviewSkeleton()
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(OverviewAction.Retry) })
                    state.noConnections -> NoBankCard(state, ownerName, onLink = { onAction(OverviewAction.LinkBank) }, onJoinFamily = onJoinFamily)
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(OverviewAction.Retry) }) }
                        // A paused connection is the most urgent thing here: first, with the fix one tap away.
                        state.connections.filter { it.state == ConnectionState.NeedsReauth }.forEach { conn ->
                            ReauthCard(
                                conn, fixing = state.linkPreparing == LinkTarget.Fix(conn.id),
                                onFix = if (state.canManageBanks) ({ onAction(OverviewAction.FixConnection(conn.id)) }) else null,
                                ownerName = ownerName,
                            )
                        }
                        state.summary?.let { summary ->
                            SummaryCard(
                                summary, state.spentLink, state.spendingChart, state.spendingGraph,
                                onPickGraph = { onAction(OverviewAction.OpenGraphPicker) },
                            ) {
                                if (state.spentLink?.opensReview == true) state.month?.let(onOpenReviewList) else onAction(OverviewAction.OpenRecent)
                            }
                        }
                        TopCategoriesCard(state, onOpenBudgets, onOpenCategory)
                        state.upcoming?.let {
                            UpcomingCard(
                                it, onSeeAll = onOpenUpcoming,
                                onOpenSeries = { id -> onAction(OverviewAction.OpenUpcoming(id)) },
                                onRetry = { onAction(OverviewAction.RetryUpcoming) },
                            )
                        }
                        if (state.goals.isNotEmpty()) SavingCard(state.goals, state.savingTotal, onOpenSaving, onOpenGoal, state.savingSaved, state.savingGoal)
                        state.retirement?.let {
                            RetirementCard(it, onOpenRetirement, onAddRetirementPerson, onTogglePeek = { onAction(OverviewAction.TogglePeek(OverviewPeek.Retirement, peekMillis)) })
                        }
                        if (state.connections.isNotEmpty()) {
                            SyncCard(
                                state, onOpenAccounts,
                                onFix = if (state.canManageBanks) ({ onAction(OverviewAction.FixConnection(it)) }) else null,
                                onToggleBanks = { onAction(OverviewAction.ToggleBanks) },
                                ownerName = ownerName,
                                onManageBanks = {
                                    onAction(OverviewAction.ManageBanks)
                                    onOpenAccounts()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Nothing linked yet. An owner: Link your bank, and (while they may join one) "Have an invite code?" so a new spouse
 * finds Join a family. A member: the owner links banks. While `me` loads: nothing owner-only.
 */
@Composable
private fun NoBankCard(state: OverviewUiState, ownerName: String, onLink: () -> Unit, onJoinFamily: () -> Unit) {
    when {
        state.canManageBanks -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LinkBankCard(onLink = onLink, preparing = state.linkPreparing == LinkTarget.NewAccount)
            if (state.canJoinFamily) {
                QsTextButton(stringResource(R.string.family_have_code), onJoinFamily, Modifier.fillMaxWidth(), icon = QsIcons.QrCode)
            }
        }
        state.isMember -> EmptyState(stringResource(R.string.family_no_bank_title), stringResource(R.string.family_no_bank_body, ownerName), icon = QsIcons.Bank)
        else -> OverviewSkeleton()
    }
}

@Composable
private fun MonthButton(label: String, title: String, onClick: () -> Unit) {
    val c = QsTheme.colors
    val a11y = stringResource(R.string.overview_month_a11y, title)
    Surface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = a11y },
        shape = QsTheme.shapes.control,
        color = c.surface,
        contentColor = c.ink,
        border = BorderStroke(1.dp, c.hairline),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = QsTheme.type.label)
            Icon(QsIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp))
        }
    }
}

/** State from the shared fake data, for previews and Paparazzi. */
fun previewOverviewState(
    data: FakeQualitySpendData = FakeQualitySpendData(includeReauthExample = false),
    /** The Saving card: the sample goals, kept in the first checking/savings account [data] has. */
    withGoals: Boolean = false,
    /** The Retirement card (null = no card, as while it loads). */
    retirement: Retirement? = null,
    /** The Upcoming card (null = no card, as while it loads). */
    upcoming: Loadable<UpcomingList>? = null,
    /** Screen-local bits the mapper reads (role, the banks summary open, Fix preparing). */
    local: OverviewUiState = OverviewUiState(spendingGraph = SpendingGraph.Default),
): OverviewUiState {
    val backend = FakeBackend(data)
    val home = data.connections.flatMap { it.accounts }.firstOrNull { it.canHoldGoal }?.id
    // The Saving card as /v1/overview sends it (the goals repository isn't loaded on Overview).
    val summary = GoalsSummary.of(if (withGoals) data.goals.map { it.copy(accountId = home) } else emptyList())
    return overviewUiState(
        Loadable(backend.overview.overview(data.month).value.value?.copy(goalsSummary = summary)),
        data.month, data.today, data.now, backend.categories::nameOf,
        local = local,
        retirement = retirement,
        upcoming = upcoming,
    )
}

/** Recent sheet from the shared fake data, for Paparazzi. */
fun previewRecentState(data: FakeQualitySpendData = FakeQualitySpendData(includeReauthExample = false)): RecentSheetState {
    val backend = FakeBackend(data)
    return recentSheetState(
        PagedState(items = data.briefTransactions, loaded = true),
        data.today, backend.categories::nameOf, backend.labelsRepo::nameOf,
    )
}

@Preview(widthDp = 390, heightDp = 1100)
@Composable
private fun OverviewPreview() {
    QualitySpendTheme { Box { OverviewScreen(previewOverviewState(FakeQualitySpendData(includeReauthExample = false, includeBcuChecking = true), withGoals = true), {}, {}, {}, {}, {}) } }
}
