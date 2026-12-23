import SwiftUI
@preconcurrency import Shared

/// The "Recent transactions" sheet (today and the 2 days before).
struct RecentSheetState {
    var days: [TransactionDayRows] = []
    var loading = true
    var error: String?
}

/// The Retirement card, just above the account card (Android `RetirementCardModel`).
enum RetirementCardState {
    /// Nobody added yet: one line and "Add a person".
    case setUp
    /// Today's balance and the monthly income; one Hide balances group.
    case summary(Masked<RetirementOverview>)

    /// Nil (no card) until the plan has loaded, so a failed load never shows a broken card.
    static func of(_ r: Retirement?, today: Kotlinx_datetimeLocalDate, hideBalances: Bool, peeking: Bool) -> RetirementCardState? {
        guard let r else { return nil }
        guard !r.people.isEmpty else { return .setUp }
        return .summary(Masked(hideBalances: hideBalances, peeking: peeking) { RetirementDisplay.shared.overview(r: r, today: today, visibility: $0)! })
    }
}

/// Overview's screen state (Android `OverviewUiState`), mapped from `/v1/overview` by the shared display code.
struct OverviewUiState {
    var month: Kotlinx_datetimeYearMonth?
    /// "Nov 2026"
    var monthLabel = ""
    /// "November 2026" (VoiceOver)
    var monthTitle = ""
    var isCurrentMonth = false
    /// Newest first: (month, "November 2026").
    var monthOptions: [(month: Kotlinx_datetimeYearMonth, title: String)] = []
    var summary: MonthSummaryModel?
    var spentLink: SpentCardLink?
    /// The Spent card's graph; nil with nothing to draw (no graph, no gear).
    var spendingChart: SpendingChartModel?
    /// Which graph this device shows.
    var spendingGraph: SpendingGraph = .total
    var graphPickerOpen = false
    var topCategories: [BudgetRowModel] = []
    /// The Saving card (current month only): goals that hold money, and "$1,240 saved of $8,000". Empty hides the card.
    var goals: [GoalRow] = []
    var savingTotal: String?
    var retirement: RetirementCardState?
    /// Upcoming charges (after Top categories, before Saving): current month only; nil hides the card (loading with
    /// nothing cached, nothing recurring, a past month). Shared `upcomingCard`.
    var upcoming: UpcomingCardModel?
    /// Every bank, re-auth first.
    var connections: [SyncRowModel] = []
    /// 2+ banks: one summary header; nil = today's rows.
    var banks: BanksSummary?
    var banksExpanded = false
    var loading = true
    var error: String?
    var staleError: String?
    var syncing = false
    var monthPickerOpen = false
    var recent: RecentSheetState?
    /// Family: a member doesn't link or fix banks; all off while `me` loads.
    var canManageBanks = false
    var canJoinFamily = false
    var isMember = false
    var ownerName = "The family's owner"
    /// Plaid Link getting ready for this bank (its Fix says "Opening Plaid…"); set by the screen from the app's controller.
    var preparingLink: LinkTarget?

    var noConnections: Bool { summary != nil && connections.isEmpty }
    var reauth: [SyncRowModel] { connections.filter { $0.state == .needsReauth } }

    /// Pure mapper (Android `overviewUiState`); `local` carries the screen's own bits.
    static func map(
        source: Loadable<Overview>, month: Kotlinx_datetimeYearMonth, today: Kotlinx_datetimeLocalDate, now: KotlinInstant,
        me: Me?, goals: [SavingsGoal]? = nil, local: OverviewUiState
    ) -> OverviewUiState {
        var s = local
        let o = source.value
        let err = source.error?.readMessage
        s.month = month
        s.monthLabel = Formatters.shared.monthShort(ym: month)
        s.monthTitle = Formatters.shared.monthTitle(ym: month)
        s.isCurrentMonth = month.isEqual(Kotlinx_datetimeYearMonth(year: today.year, month: Int32(today.month.ordinal + 1)))
        s.monthOptions = DateFilterCompanion.shared.recentMonths(today: today, count: 12).map { ($0, Formatters.shared.monthTitle(ym: $0)) }
        s.loading = o == nil && err == nil
        s.error = o == nil ? err : nil
        s.staleError = o != nil ? err : nil
        let caps = me.map { FamilyCapabilities.companion.of(me: $0) }
        s.canManageBanks = caps?.canManageBanks ?? false
        s.canJoinFamily = caps?.canJoinFamily ?? false
        s.isMember = me?.role == .member
        s.ownerName = (s.isMember ? me?.familyOwnerName : nil) ?? "The family's owner"
        guard let o else {
            s.summary = nil
            s.spendingChart = nil
            s.connections = []
            s.banks = nil
            s.goals = []
            s.savingTotal = nil
            return s
        }
        // Once the goals repository has loaded (a goal sheet opened here or on Budgets), its goals win, so edits show at once.
        let saving = o.savingSummary(live: goals)
        s.goals = s.isCurrentMonth ? GoalsRowsKt.activeGoalRows(goals: saving.goals, today: today, accounts: o.connections.flatMap(\.accounts)) : []
        s.savingTotal = s.isCurrentMonth ? saving.totalText() : nil
        s.summary = o.budget.monthSummary(month: month, today: today)
        s.spentLink = OverviewDisplay.shared.spentCardLink(needsReviewCount: o.needsReviewCount, isCurrentMonth: s.isCurrentMonth)
        s.spendingChart = SpendingChartDisplay.shared.chart(days: o.spendingDays, month: month, isCurrentMonth: s.isCurrentMonth)
        s.topCategories = o.budget.topCategories(n: 4).map { $0.toOverviewRow() }
        s.connections = OverviewRowsKt.syncRows(connections: o.connections, now: now)
        s.banks = AccountsDisplay.shared.banksSummary(connections: o.connections, canManageBanks: s.canManageBanks, syncing: false, now: now)
        return s
    }
}

/// Overview (Android `OverviewViewModel`): `/v1/overview` for the month on screen, pull to refresh = Sync now.
@MainActor @Observable
final class OverviewModel {
    private var content = OverviewUiState()
    var state: OverviewUiState {
        var s = content
        s.spendingGraph = graphs.graph
        return s
    }
    /// The screen pushed from here.
    var destination: OverviewDestination?

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let prefs: AppPreferences
    private let router: AppRouter
    private let graphs: SpendingGraphChoice
    private let plaid: PlaidLinkController
    private var month: Kotlinx_datetimeYearMonth
    private var source: Loadable<Overview>
    private var me: Me?
    private var goals: [SavingsGoal]?
    private var retirement: Retirement?
    private var upcoming: Loadable<UpcomingList>
    /// The Upcoming card's series sheet, Not recurring, Undo.
    let upcomingSeries: UpcomingSeriesController
    /// Hide balances: the Retirement card shows its amounts for a few seconds.
    private var peeking = false
    private var peekTimer: Task<Void, Never>?
    private var local = OverviewUiState()
    private var overviewTask: Task<Void, Never>?
    private var recentTask: Task<Void, Never>?
    private var recentPager: TransactionPager?

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        prefs = app.prefs
        router = app.router
        graphs = app.graphs
        plaid = app.plaid
        let m = app.repos.clock.currentMonth()
        month = m
        source = app.repos.overview.overview(month: m).value
        me = app.repos.session.me.value.value
        retirement = app.repos.retirement.retirement.value.value
        upcoming = app.repos.upcoming.list.value
        upcomingSeries = UpcomingSeriesController(app: app)
        local.banksExpanded = prefs.banksExpanded(BanksScreen.overview.id)
        remap()
    }

    func run() async {
        observeMonth(refresh: true)
        if me == nil { Task { [repos] in _ = try? await repos.session.refreshMe() } }
        Task { [repos] in _ = try? await repos.categories.refresh() }
        Task { [repos] in _ = try? await repos.retirement.refresh() }
        Task { [repos] in _ = try? await repos.upcoming.refreshIfStale() }
        async let u: Void = repos.upcoming.list.observe { [weak self] in
            self?.upcoming = $0
            self?.remap()
        }
        async let r: Void = repos.retirement.retirement.observe { [weak self] in
            self?.retirement = $0.value
            self?.remap()
        }
        async let m: Void = repos.session.me.observe { [weak self] in
            self?.me = $0.value
            self?.remap()
        }
        async let g: Void = repos.goals.goals.observe { [weak self] in
            self?.goals = $0.value as? [SavingsGoal]
            self?.remap()
        }
        _ = await (m, g, r, u)
        overviewTask?.cancel()
        recentTask?.cancel()
    }

    private func observeMonth(refresh: Bool) {
        overviewTask?.cancel()
        let flow = repos.overview.overview(month: month)
        let m = month
        if refresh { Task { [repos] in _ = try? await repos.overview.refresh(month: m) } }
        overviewTask = Task { [weak self] in
            await flow.observe { [weak self] in
                self?.source = $0
                self?.remap()
            }
        }
    }

    private func remap() {
        content = OverviewUiState.map(source: source, month: month, today: repos.clock.today(), now: repos.clock.now(), me: me, goals: goals, local: local)
        content.retirement = RetirementCardState.of(retirement, today: repos.clock.today(), hideBalances: prefs.hideBalances, peeking: peeking)
        // The device's date: a list made for another day shows no rows until a refetch succeeds.
        let today = repos.clock.today()
        content.upcoming = UpcomingViewsKt.upcomingCard(source: upcoming, localToday: today, isCurrentMonth: content.isCurrentMonth)
        upcomingSeries.list = upcoming.value
        upcomingSeries.today = today
    }

    // MARK: Hide balances (the Retirement card)

    func togglePeek() {
        peekTimer?.cancel()
        peeking.toggle()
        remap()
        guard peeking else { return }
        peekTimer = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(HiddenAmounts.shared.PEEK_MILLIS))
            guard !Task.isCancelled else { return }
            self?.mask()
        }
    }

    /// Background, leaving, or coming back from Accounts (where the switch is): masked again as the switch says.
    func mask() {
        peekTimer?.cancel()
        peeking = false
        remap()
    }

    private func update(_ change: (inout OverviewUiState) -> Void) {
        change(&local)
        remap()
    }

    // MARK: Actions

    func retry() { Task { [repos, month] in _ = try? await repos.overview.refresh(month: month) } }

    func sync() async {
        guard !local.syncing else { return }
        update { $0.syncing = true }
        let r = try? await repos.connections.syncAll()
        _ = try? await repos.overview.refresh(month: month)
        // A sync also sets savings contributions aside; loaded goals win over the Overview's, so refresh them too.
        if goals != nil { _ = try? await repos.goals.refresh() }
        _ = try? await repos.retirement.refresh()
        // New charges can start, move or end a series.
        _ = try? await repos.upcoming.refresh()
        update { $0.syncing = false }
        toasts.show(TransactionsModel.syncMessage(r))
    }

    func openMonthPicker() { update { $0.monthPickerOpen = true } }
    func closeMonthPicker() { update { $0.monthPickerOpen = false } }

    func pickMonth(_ m: Kotlinx_datetimeYearMonth) {
        update { $0.monthPickerOpen = false }
        guard !m.isEqual(month) else { return }
        month = m
        source = repos.overview.overview(month: m).value
        remap()
        observeMonth(refresh: true)
    }

    /// The top bar's calendar: Year in review, on the year of the month shown.
    func openYear() { destination = .yearInReview(Int(month.year)) }

    /// A month tapped on Year in review: back here, on that month.
    func showMonth(_ m: Kotlinx_datetimeYearMonth) {
        destination = nil
        pickMonth(m)
    }

    /// The Spent card's gear.
    func openGraphPicker() { update { $0.graphPickerOpen = true } }
    func closeGraphPicker() { update { $0.graphPickerOpen = false } }

    /// Shows `graph` here and on a category's month (remembered on this device) and closes the sheet.
    func pickGraph(_ graph: SpendingGraph) {
        graphs.pick(graph)
        update { $0.graphPickerOpen = false }
    }

    func toggleBanks() {
        let open = !local.banksExpanded
        prefs.setBanksExpanded(BanksScreen.overview.id, open)
        update { $0.banksExpanded = open }
    }

    /// "Manage banks": Accounts, its Banks summary open.
    func manageBanks() {
        prefs.setBanksExpanded(BanksScreen.accounts.id, true)
        router.tab = .accounts
    }

    func openAccounts() { router.tab = .accounts }

    // MARK: Upcoming

    /// "See all": the Upcoming screen.
    func openUpcomingScreen() { destination = .upcoming(seriesId: nil) }
    /// A card row: its series sheet.
    func openUpcoming(_ id: String) { upcomingSeries.open(id) }
    func retryUpcoming() { Task { [repos] in _ = try? await repos.upcoming.refresh() } }

    /// Foreground, the day changed, or back on Overview: refetch a list made for another day, and redraw with today's date.
    func checkUpcomingDay() {
        remap()
        Task { [repos] in _ = try? await repos.upcoming.refreshIfStale() }
    }
    func joinFamily() { router.openJoinFamily() }
    /// "See all budgets": always the Spending side, on the month shown here.
    func openBudgets() { router.openBudgets(.spending, month: month) }
    func openSaving() { router.openBudgets(.saving) }

    /// The Spent card's link: Transactions › Needs review for this month, or the recent sheet.
    func openSpentLink() {
        guard let link = state.spentLink else { return }
        if link.opensReview {
            router.openTransactions(TransactionsRequest(view: .needsReview, month: month))
        } else {
            openRecent()
        }
    }

    /// A top category: its month, pushed on Overview (the screen a Budgets row opens).
    func openCategory(_ id: String) { destination = .category(id: id, month: month) }

    /// Plaid Link arrives on iPhone with Accounts (I5).
    func linkBank() { plaid.link() }
    func fix(_ id: String) { plaid.fix(id) }

    func openRecent() {
        let pager = recentPager ?? repos.transactions.pager(filter: TransactionFilter(month: nil, from: nil, to: nil, categoryId: nil, accountId: nil, labelId: nil, needsReview: nil, pending: nil, search: nil, overviewOnly: true, pageSize: 50))
        recentPager = pager
        update { $0.recent = RecentSheetState() }
        Task { try? await pager.refresh() }
        Task { [repos] in _ = try? await repos.labels.refresh() }
        recentTask?.cancel()
        recentTask = Task { [weak self] in
            await pager.state.observe { [weak self] page in
                guard let self, self.local.recent != nil else { return }
                let cats = (self.repos.categories.categories.value.value as? [QsCategory]) ?? []
                let labels = (self.repos.labels.labels.value.value as? [QsLabel]) ?? []
                let days = OverviewRowsKt.recentDayRows(items: page.items, categories: cats, labels: labels, today: self.repos.clock.today())
                self.update {
                    $0.recent = RecentSheetState(days: days, loading: !page.loaded && page.error == nil, error: page.loaded ? nil : page.error?.readMessage)
                }
            }
        }
    }

    func closeRecent() {
        recentTask?.cancel()
        update { $0.recent = nil }
    }
}
