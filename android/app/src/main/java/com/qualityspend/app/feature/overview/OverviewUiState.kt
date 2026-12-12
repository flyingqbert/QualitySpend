package com.qualityspend.app.feature.overview

import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.display.recentByDay
import com.qualityspend.shared.display.totalText
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import androidx.compose.runtime.Immutable
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.OverviewDisplay
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.display.SpendingChartModel
import com.qualityspend.shared.display.SpentCardLink
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.shared.display.connectionSyncDetail
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.hasBudgets
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.topCategories
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.shared.display.RetirementOverview
import com.qualityspend.shared.display.GoalRow
import com.qualityspend.shared.display.goalRow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.display.connectionTitle
import kotlin.time.Instant
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.BankLogoModel
import com.qualityspend.shared.display.BanksSummary
import com.qualityspend.shared.display.toRowModel
import com.qualityspend.shared.display.monthSummary
import com.qualityspend.shared.display.syncRows
import com.qualityspend.shared.display.toOverviewRow
import com.qualityspend.app.feature.upcoming.UpcomingCardModel
import com.qualityspend.shared.display.upcomingCard
import com.qualityspend.shared.model.UpcomingList

/** Month header card (m-home "Spent in November"); shared with iOS. */
typealias MonthSummaryModel = com.qualityspend.shared.display.MonthSummaryModel

typealias SyncRowModel = com.qualityspend.shared.display.SyncRowModel

/** The Retirement card, just above the account card. */
@Immutable
sealed interface RetirementCardModel {
    /** Nobody added yet: "Retirement", one line, "Add a person" (opens the wizard). */
    data object SetUp : RetirementCardModel

    /**
     * "Retirement savings today", the combined balance, "$12,751/mo after tax starting in 2041"; tap opens Retirement.
     * Hide balances: one peek group (its Eye trails the balance line); masked, it was mapped with the mask only.
     */
    data class Summary(val overview: Hideable<RetirementOverview>) : RetirementCardModel
}

/** Pure mapper: the plan → the card; null (no card) until it has loaded, so a failed load never shows a broken card. */
fun retirementCard(r: Retirement?, today: LocalDate, hideBalances: Boolean?, peeking: Boolean = false): RetirementCardModel? {
    r ?: return null
    if (r.people.isEmpty()) return RetirementCardModel.SetUp
    val card = Hideable.of(hideBalances, peeking) { RetirementDisplay.overview(r, today, it) }
    return RetirementCardModel.Summary(Hideable(card.value!!, card.hidden, card.peekable))
}

/** Hide balances peek groups on Overview: just the Retirement card. */
enum class OverviewPeek { Retirement }

/** One day in the "Recent transactions" sheet. */
typealias RecentDayModel = com.qualityspend.shared.display.TransactionDayRows

/** The "Recent transactions" sheet (last [com.qualityspend.shared.display.RECENT_DAYS] days); null = closed. */
@Immutable
data class RecentSheetState(
    val days: List<RecentDayModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** Pure mapper: newest-first transactions → the recent sheet. */
fun recentSheetState(
    page: PagedState,
    today: LocalDate,
    categoryName: (String?) -> String,
    labelName: (String) -> String?,
): RecentSheetState = RecentSheetState(
    days = recentByDay(page.items, today).map { g -> RecentDayModel(g.header, g.items.map { it.toRowModel(categoryName, labelName) }) },
    loading = !page.loaded && page.error == null,
    error = if (!page.loaded) page.error?.readMessage else null,
)

@Immutable
data class OverviewUiState(
    val month: YearMonth? = null,
    /** "Nov 2026" */
    val monthLabel: String = "",
    /** "November 2026" (TalkBack) */
    val monthTitle: String = "",
    /** Viewing the current month (Recent transactions is current month only). */
    val isCurrentMonth: Boolean = false,
    val recentOpen: Boolean = false,
    val summary: MonthSummaryModel? = null,
    /**
     * The Spent card's link (`OverviewDisplay.spentCardLink`): "3 transactions need review" (Transactions › Needs
     * review for this month) or "Recent transactions"; null hides it.
     */
    val spentLink: SpentCardLink? = null,
    /** The Spent card's graph; null with nothing to draw (no graph, no gear). */
    val spendingChart: SpendingChartModel? = null,
    /** Which graph this device shows (`SpendingGraphStore`); null until read. */
    val spendingGraph: SpendingGraph? = null,
    val graphPickerOpen: Boolean = false,
    val topCategories: List<BudgetRowModel> = emptyList(),
    /** Savings goals that hold money (the Saving card, current month only); empty hides the card. */
    val goals: List<GoalRow> = emptyList(),
    /** The Saving card's total line ("$1,240 saved of $8,000"), from the server's totals (shared recomputes after edits). */
    val savingTotal: String? = null,
    /** The amounts in [savingTotal], for its count-up. */
    val savingSaved: Money = Money.ZERO,
    val savingGoal: Money = Money.ZERO,
    /**
     * Upcoming charges (after Top categories, before Saving): current month only; null hides the card (loading with
     * nothing cached, a past month, or nothing recurring).
     */
    val upcoming: UpcomingCardModel? = null,
    /** Not tied to the month on screen ("today"); null hides the card (still loading, or the load failed). */
    val retirement: RetirementCardModel? = null,
    /** Every bank, re-auth first (`AccountsDisplay.sortConnections`). */
    val connections: List<SyncRowModel> = emptyList(),
    /** 2+ banks: the account card is one summary (`AccountsDisplay.banksSummary`, never syncing here); null = today's rows. */
    val banks: BanksSummary? = null,
    /** The summary is open on Overview (this device, `BanksExpandedStore`). */
    val banksExpanded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val monthPickerOpen: Boolean = false,
    /** Newest first: (month, "November 2026"). */
    val monthOptions: List<Pair<YearMonth, String>> = emptyList(),
    /** Creating a Plaid link token for this target (button shows "Opening Plaid…"). */
    val linkPreparing: LinkTarget? = null,
    val pendingPlaidLink: PendingPlaidLink? = null,
    val message: UiMessage? = null,
    /** Family capabilities (`FamilyCapabilities.of(me)`; all off while `me` loads): Link your bank, Fix. */
    val canManageBanks: Boolean = true,
    /** "Have an invite code?" under Link your bank (a new spouse finds Join a family here). */
    val canJoinFamily: Boolean = false,
    /** A member of someone's family: owner-only parts say who does them. */
    val isMember: Boolean = false,
    /** The family owner's name for a member ("Matt"); null when unknown. */
    val familyOwnerName: String? = null,
) {
    val noConnections: Boolean get() = summary != null && connections.isEmpty()
}

sealed interface OverviewAction {
    data object Sync : OverviewAction
    data object Retry : OverviewAction
    data object OpenMonthPicker : OverviewAction
    data object CloseMonthPicker : OverviewAction
    /** The Spent card's gear. */
    data object OpenGraphPicker : OverviewAction
    data object CloseGraphPicker : OverviewAction
    /** Shows [graph] on the Spent card (remembered on this device) and closes the sheet. */
    data class PickGraph(val graph: SpendingGraph) : OverviewAction
    data class PickMonth(val month: YearMonth) : OverviewAction
    /** Open Plaid Link directly for a first bank (no hop through Accounts). */
    data object LinkBank : OverviewAction
    /** Open Plaid Link in update mode for a connection that needs re-auth. */
    data class FixConnection(val id: String) : OverviewAction
    data object PlaidLaunched : OverviewAction
    data class PlaidFinished(val outcome: PlaidLinkOutcome) : OverviewAction
    data object MessageShown : OverviewAction
    data object OpenRecent : OverviewAction
    data object CloseRecent : OverviewAction
    /** The Retirement card's Eye: peek for [millis] (accessibility-scaled), or mask it again. */
    data class TogglePeek(val group: OverviewPeek, val millis: Long) : OverviewAction
    /** The screen stopped (background, rotation, navigated on): mask everything. */
    data object MaskAll : OverviewAction
    /** The connected banks summary's header: open or close it (remembered on this device). */
    data object ToggleBanks : OverviewAction
    /** The summary's "Manage banks": open Accounts' Banks summary (the screen then navigates there). */
    data object ManageBanks : OverviewAction
    /** An Upcoming card row: its series sheet. */
    data class OpenUpcoming(val id: String) : OverviewAction
    /** The Upcoming card's "Try again". */
    data object RetryUpcoming : OverviewAction
    /** Overview resumed (back from a screen, app foreground): refetch Upcoming if its list is from another day. */
    data object Resumed : OverviewAction
}

/** Pure mapper: the `/v1/overview` payload → screen state. */
fun overviewUiState(
    source: Loadable<Overview>,
    month: YearMonth,
    today: LocalDate,
    now: Instant,
    categoryName: (String?) -> String,
    local: OverviewUiState = OverviewUiState(),
    /** Live savings goals from the goals repository (null until something loads it): they win over `/v1/overview`'s. */
    goals: List<SavingsGoal>? = null,
    /** The retirement plan, from the retirement repository (null until loaded). */
    retirement: Retirement? = null,
    /** Hide balances: null = not read yet (the Retirement card is masked). */
    hideBalances: Boolean? = false,
    peeking: OverviewPeek? = null,
    /** The Upcoming list (null = no card). */
    upcoming: Loadable<UpcomingList>? = null,
    /** The device's date for Upcoming (the ticker's; a list from another day is stale). */
    upcomingToday: LocalDate = today,
): OverviewUiState {
    val o = source.value
    val base = local.copy(
        month = month,
        monthLabel = Formatters.monthShort(month),
        monthTitle = Formatters.monthTitle(month),
        isCurrentMonth = month == today.yearMonth,
        monthOptions = DateFilter.recentMonths(today, count = 12).map { it to Formatters.monthTitle(it) },
        loading = o == null && source.error == null,
        error = if (o == null) source.error?.readMessage else null,
        staleError = if (o != null) source.error?.readMessage else null,
    )
    o ?: return base
    val saving = o.savingSummary(goals)
    return base.copy(
        summary = o.budget.monthSummary(month, today),
        spentLink = OverviewDisplay.spentCardLink(o.needsReviewCount, isCurrentMonth = month == today.yearMonth),
        spendingChart = SpendingChartDisplay.chart(o.spendingDays, month, isCurrentMonth = month == today.yearMonth),
        topCategories = o.budget.topCategories(4).map { it.toOverviewRow() },
        // Goals aren't tied to a month: the card is about now, so only on the current month.
        goals = if (month != today.yearMonth) emptyList() else saving.goals.let { list ->
            val accounts = o.connections.flatMap { it.accounts }
            list.map { g -> g.goalRow(today, accounts) }
        },
        savingTotal = if (month != today.yearMonth) null else saving.totalText(),
        savingSaved = saving.totalSaved,
        savingGoal = saving.totalGoal,
        retirement = retirementCard(retirement, today, hideBalances, peeking == OverviewPeek.Retirement),
        upcoming = upcomingCard(upcoming, upcomingToday, isCurrentMonth = month == today.yearMonth),
        banks = AccountsDisplay.banksSummary(o.connections, local.canManageBanks, syncing = false, now = now),
        connections = syncRows(o.connections, now),
    )
}
