package com.qualityspend.app.feature.overview

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.LabelsRepository
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.app.core.settings.HideBalancesStore
import com.qualityspend.app.feature.common.AmountPeekController
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.prefs.BanksExpandedStore
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.prefs.MemoryBanksExpandedStore
import com.qualityspend.shared.prefs.MemorySpendingGraphStore
import com.qualityspend.shared.prefs.SpendingGraphStore
import com.qualityspend.app.feature.upcoming.UpcomingSeriesController
import com.qualityspend.app.feature.upcoming.UpcomingSheetUiState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.UpcomingList
import com.qualityspend.shared.repo.LocalDateTicker
import com.qualityspend.shared.repo.UpcomingRepository
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.datetime.LocalDate

/**
 * Overview (m-home): `/v1/overview` in one call: the month's spending (its link says how many need
 * review), top categories, bank sync status. Pull-to-refresh = Sync now.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverviewViewModel(
    private val overview: OverviewRepository,
    private val transactions: TransactionsRepository,
    private val connections: ConnectionsRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    private val plaid: PlaidLinkController,
    private val clock: AppClock,
    /**
     * The Saving card comes with `/v1/overview`; once the goals repository has loaded (a goal sheet opened here or
     * on Budgets), its goals win, so edits show at once.
     */
    private val goals: GoalsRepository,
    /** The Retirement card: read-only here, so no second view model (the goals one exists for its sheets). */
    private val retirement: RetirementRepository,
    /** `me`: family capabilities (a member doesn't link or fix banks; an owner may join a family). */
    private val session: SessionRepository,
    /** Hide balances (this device): the Retirement card's amounts. */
    prefs: HideBalancesStore,
    /** Whether the connected banks summary (2+ banks) is open on Overview, on this device. */
    private val banksStore: BanksExpandedStore = MemoryBanksExpandedStore(),
    /** Which graph the Spent card shows, on this device. */
    private val graphStore: SpendingGraphStore = MemorySpendingGraphStore(),
    /** The Upcoming card (current month only) and its series sheet, hosted here. */
    private val upcoming: UpcomingRepository,
    /** The device's date as it changes: a list from another day shows no rows on the card until a refetch succeeds. */
    ticker: LocalDateTicker,
) : ViewModel() {

    /** Hide balances: the Retirement card's peek; cleared on stop and on a switch flip. */
    private val peek = AmountPeekController<OverviewPeek>(viewModelScope, prefs.hideBalances)

    private val localDate = ticker.dates.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The Upcoming series sheet, Not recurring, Undo (messages: [UpcomingSeriesController.message]). */
    val upcomingSeries = UpcomingSeriesController(upcoming, viewModelScope)

    private val month = MutableStateFlow(clock.currentMonth())
    private val local = MutableStateFlow(OverviewUiState())

    val state: StateFlow<OverviewUiState> = combine(
        month.flatMapLatest { overview.overview(it) },
        month,
        categories.categories,
        combine(local, banksStore.isExpanded(BanksScreen.Overview), graphStore.spendingGraph) { l, open, graph ->
            l.copy(banksExpanded = open, spendingGraph = graph)
        },
        combine(
            plaid.state, goals.goals, retirement.retirement, session.me,
            combine(peek.hideBalances, peek.peeking, upcoming.list, localDate, ::PeekAndUpcoming),
        ) { p, g, r, me, pu ->
            Extras(p, g.value, r.value, me.value, pu)
        },
    ) { o, m, _, l, (p, g, r, me, pu) ->
        val caps = FamilyCapabilities.of(me)
        val member = me?.role == FamilyRole.Member
        overviewUiState(
            o, m, clock.today(), clock.now(), categories::nameOf,
            l.copy(
                linkPreparing = p.preparing, pendingPlaidLink = p.pending, message = l.message ?: p.message,
                canManageBanks = caps.canManageBanks,
                canJoinFamily = caps.canJoinFamily,
                isMember = member,
                familyOwnerName = if (member) me?.familyOwnerName else null,
            ),
            goals = g,
            retirement = r,
            hideBalances = pu.hideBalances,
            peeking = pu.peeking,
            upcoming = pu.upcoming.takeIf { pu.today != null },
            upcomingToday = pu.today ?: clock.today(),
        )
    }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            overviewUiState(overview.overview(month.value).value, month.value, clock.today(), clock.now(), categories::nameOf, hideBalances = null),
        )

    /** Newest first; the sheet keeps the last few days. Created on first open. */
    private val recentPager by lazy { transactions.pager(TransactionFilter(pageSize = 50, overviewOnly = true)) }

    val recent: StateFlow<RecentSheetState?> = local.map { it.recentOpen }.distinctUntilChanged()
        .flatMapLatest { open ->
            if (!open) flowOf(null)
            else combine(recentPager.state, categories.categories, labels.labels) { p, _, _ ->
                recentSheetState(p, clock.today(), categories::nameOf, labels::nameOf)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val upcomingSheet: StateFlow<UpcomingSheetUiState?> = upcomingSeries.sheet(
        localDate.filterNotNull(), categories::nameOf, labels::nameOf, categories.categories, labels.labels,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private data class Extras(
        val plaid: com.qualityspend.app.core.plaid.PlaidLinkState,
        val goals: List<com.qualityspend.shared.model.SavingsGoal>?,
        val retirement: com.qualityspend.shared.model.Retirement?,
        val me: com.qualityspend.shared.model.Me?,
        val more: PeekAndUpcoming,
    )

    private data class PeekAndUpcoming(
        val hideBalances: Boolean?,
        val peeking: OverviewPeek?,
        val upcoming: Loadable<UpcomingList>,
        /** Null until the ticker's first date: no Upcoming card yet. */
        val today: LocalDate?,
    )

    init {
        refresh()
        // Owner-only controls stay off until `me` says who this is.
        if (session.me.value.value == null) viewModelScope.launch { session.refreshMe() }
        viewModelScope.launch { retirement.refresh() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { upcoming.refreshIfStale() }
    }

    private fun refresh() {
        viewModelScope.launch { overview.refresh(month.value) }
    }

    fun onAction(action: OverviewAction) {
        when (action) {
            OverviewAction.Sync -> sync()
            OverviewAction.Retry -> refresh()
            OverviewAction.OpenMonthPicker -> local.update { it.copy(monthPickerOpen = true) }
            OverviewAction.CloseMonthPicker -> local.update { it.copy(monthPickerOpen = false) }
            is OverviewAction.PickMonth -> pickMonth(action.month)
            OverviewAction.OpenGraphPicker -> local.update { it.copy(graphPickerOpen = true) }
            OverviewAction.CloseGraphPicker -> local.update { it.copy(graphPickerOpen = false) }
            is OverviewAction.PickGraph -> {
                local.update { it.copy(graphPickerOpen = false) }
                viewModelScope.launch { graphStore.setSpendingGraph(action.graph) }
            }
            OverviewAction.LinkBank -> if (state.value.canManageBanks) plaid.link()
            is OverviewAction.FixConnection -> if (state.value.canManageBanks) plaid.fix(action.id)
            OverviewAction.PlaidLaunched -> plaid.launched()
            is OverviewAction.PlaidFinished -> {
                plaid.finished(action.outcome)
                // A successful link/fix changes what Overview shows.
                refresh()
            }
            OverviewAction.MessageShown -> {
                local.update { it.copy(message = null) }
                plaid.messageShown()
            }
            OverviewAction.OpenRecent -> {
                local.update { it.copy(recentOpen = true) }
                viewModelScope.launch { recentPager.refresh() }
                viewModelScope.launch { labels.refresh() }
            }
            OverviewAction.CloseRecent -> local.update { it.copy(recentOpen = false) }
            is OverviewAction.TogglePeek -> peek.toggle(action.group, action.millis)
            OverviewAction.MaskAll -> peek.maskAll()
            OverviewAction.ToggleBanks -> {
                val open = !state.value.banksExpanded
                viewModelScope.launch { banksStore.setExpanded(BanksScreen.Overview, open) }
            }
            OverviewAction.ManageBanks -> viewModelScope.launch { banksStore.setExpanded(BanksScreen.Accounts, true) }
            is OverviewAction.OpenUpcoming -> {
                upcomingSeries.open(action.id)
                viewModelScope.launch { labels.refresh() }
            }
            OverviewAction.RetryUpcoming -> viewModelScope.launch { upcoming.refresh() }
            OverviewAction.Resumed -> viewModelScope.launch { upcoming.refreshIfStale() }
        }
    }

    private fun pickMonth(m: YearMonth) {
        local.update { it.copy(monthPickerOpen = false) }
        if (m == month.value) return
        month.value = m
        refresh()
    }

    private fun sync() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true) }
        viewModelScope.launch {
            val r = connections.syncAll()
            overview.refresh(month.value)
            // A sync also sets savings contributions aside on the server: the Overview call above has them; loaded
            // goals (which the card prefers) are refreshed too so they don't hide the new amounts.
            if (goals.goals.value.value != null) goals.refresh()
            // Typed in by hand, but another device may have changed it.
            retirement.refresh()
            // New charges can start, move or end a series.
            upcoming.refresh()
            local.update { it.copy(syncing = false, message = r.syncMessage()) }
        }
    }
}
