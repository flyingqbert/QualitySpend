import SwiftUI
@preconcurrency import Shared

/// Which filter sheet is open.
enum FilterSheet: String, Identifiable {
    case category, account, date
    var id: String { rawValue }
}

/// What the person has chosen (Android `TxnFilters`); `shared` turns it into the server filter.
struct TxnChoice: Equatable {
    var view: TxnView = .all
    var pending = false
    /// A category id or `QsCategory.companion.UNCATEGORIZED_ID`.
    var categoryId: String?
    var accountId: String?
    var search = ""
    /// A month, a year or a custom range; nil = any time.
    var dates: DateFilter?

    var shared: TxnFilters {
        TxnFilters(view: view, pending: pending, categoryId: categoryId, accountId: accountId, search: search, dates: dates)
    }
    var narrowed: Bool { shared.narrowed }

    static func == (a: TxnChoice, b: TxnChoice) -> Bool {
        a.view == b.view && a.pending == b.pending && a.categoryId == b.categoryId && a.accountId == b.accountId
            && a.search == b.search && ((a.dates as AnyObject?)?.isEqual(b.dates) ?? (b.dates == nil))
    }
}

/// The total bar under a dated list: purchases minus refunds over every match (not just loaded pages).
struct FilterTotal: Equatable {
    var amount: String?
    var count = 0
    var loading = false
    var failed = false
}

/// Everything the Transactions screen draws (Android `TransactionsUiState`).
struct TransactionsUiState {
    var filters = TxnChoice()
    var searchText = ""
    var reviewCount = 0
    var categoryFilterName: String?
    var accountFilterName: String?
    var dateFilterName: String?
    var yearOptions: [Int] = []
    var monthOptions: [Kotlinx_datetimeYearMonth] = []
    var today: Kotlinx_datetimeLocalDate?
    var groups: [TransactionDayRows] = []
    var loading = true
    var loadingMore = false
    var endReached = true
    var error: String?
    var staleError: String?
    var syncing = false
    var total: FilterTotal?
    var sheet: FilterSheet?
    /// "Any category" first (id nil), then categories, then Uncategorized.
    var categoryOptions: [CategoryPickOption] = []
    var accountOptions: [CategoryPickOption] = []

    var reviewing: Bool { filters.view == .needsReview }
    var isEmpty: Bool { !loading && error == nil && groups.isEmpty }

    /// Pure mapper (Android `transactionsUiState`): repository data plus the screen's own choices.
    static func map(
        paged: PagedState,
        categories: [QsCategory],
        labels: [QsLabel],
        accounts: [Account],
        reviewCount: Int,
        today: Kotlinx_datetimeLocalDate,
        local: TransactionsUiState
    ) -> TransactionsUiState {
        var s = local
        let f = local.filters
        let uncategorized = QsCategory.companion.UNCATEGORIZED_ID
        s.reviewCount = reviewCount
        s.categoryFilterName = f.categoryId.map { id in
            id == uncategorized ? QsCategory.companion.UNCATEGORIZED_NAME : (categories.first { $0.id == id }?.name ?? QsCategory.companion.UNCATEGORIZED_NAME)
        }
        s.accountFilterName = f.accountId.flatMap { id in accounts.first { $0.id == id }?.displayName }
        s.dateFilterName = f.dates?.label
        s.yearOptions = DateFilterCompanion.shared.recentYears(today: today, count: 5).map { Int(truncating: $0) }
        s.monthOptions = DateFilterCompanion.shared.recentMonths(today: today, count: 24)
        s.today = today
        s.groups = TransactionRowsKt.transactionDayRows(items: paged.items, categories: categories, labels: labels, today: today)
        s.loading = !paged.loaded && paged.error == nil
        s.loadingMore = paged.loadingMore
        s.endReached = paged.endReached
        let hasRows = paged.loaded || !paged.items.isEmpty
        s.error = hasRows ? nil : paged.error?.readMessage
        s.staleError = hasRows ? paged.error?.readMessage : nil
        let options = CategoryOptionsKt.categoryOptions(categories: categories, selectedId: f.categoryId, suggestedId: nil, includeUncategorized: false)
        s.categoryOptions = [CategoryPickOption(id: nil, key: "any", name: "Any category", selected: f.categoryId == nil)]
            + options.map { CategoryPickOption($0) }
            + [CategoryPickOption(id: uncategorized, key: uncategorized, name: QsCategory.companion.UNCATEGORIZED_NAME, selected: f.categoryId == uncategorized)]
        // Hidden accounts ("Show in QualitySpend" off) have no transactions to filter to.
        s.accountOptions = [CategoryPickOption(id: nil, key: "any", name: "Any account", selected: f.accountId == nil)]
            + accounts.filter(\.shown).map { CategoryPickOption(id: $0.id, key: $0.id, name: $0.displayName, selected: $0.id == f.accountId) }
        return s
    }
}

/// Transactions (Android `TransactionsViewModel`): search, filter chips, a day-grouped paged list, swipe to mark
/// reviewed. One shared pager per filter; rows come from the shared cache, so a categorize anywhere shows here at once.
@MainActor @Observable
final class TransactionsModel {
    private(set) var state = TransactionsUiState()

    private let transactions: TransactionsRepository
    private let categories: CategoriesRepository
    private let labels: LabelsRepository
    private let connections: ConnectionsRepository
    private let clock: AppClock
    private let toasts: ToastCenter

    private var pager: TransactionPager
    private var paged = PagedState(items: [], loading: false, loadingMore: false, endReached: false, error: nil, loaded: false)
    private var categoryList: [QsCategory] = []
    private var labelList: [QsLabel] = []
    private var accountList: [Account] = []
    private var reviewCount = 0
    private var pagerTask: Task<Void, Never>?
    private var searchTask: Task<Void, Never>?
    private var totalTask: Task<Void, Never>?

    static let searchDebounce: Duration = .milliseconds(300)

    init(app: AppContainer, needsReview: Bool = false) {
        let r = app.repos
        transactions = r.transactions
        categories = r.categories
        labels = r.labels
        connections = r.connections
        clock = r.clock
        toasts = app.toasts
        var local = TransactionsUiState()
        local.filters.view = needsReview ? .needsReview : .all
        state = local
        pager = r.transactions.pager(filter: local.filters.shared.toFilter())
        categoryList = (r.categories.categories.value.value as? [QsCategory]) ?? []
        labelList = (r.labels.labels.value.value as? [QsLabel]) ?? []
        accountList = ((r.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts)
        reviewCount = Int(r.transactions.reviewQueue.value.count)
        remap()
    }

    /// Run from the screen's `.task`: follows the shared data until the screen goes away.
    func run() async {
        startPager(refresh: true)
        Task { [transactions] in try? await transactions.refreshReviewQueue() }
        Task { [categories] in _ = try? await categories.refresh() }
        Task { [labels] in _ = try? await labels.refresh() }
        async let c: Void = categories.categories.observe { [weak self] in self?.categoryList = ($0.value as? [QsCategory]) ?? []; self?.remap() }
        async let l: Void = labels.labels.observe { [weak self] in self?.labelList = ($0.value as? [QsLabel]) ?? []; self?.remap() }
        async let a: Void = connections.connections.observe { [weak self] in
            self?.accountList = (($0.value as? [Connection]) ?? []).flatMap(\.accounts)
            self?.remap()
        }
        async let q: Void = transactions.reviewQueue.observe { [weak self] in self?.reviewCount = Int($0.count); self?.remap() }
        _ = await (c, l, a, q)
        pagerTask?.cancel()
        totalTask?.cancel()
    }

    // MARK: Actions

    func search(_ text: String) {
        state.searchText = text
        searchTask?.cancel()
        searchTask = Task { [weak self] in
            if !text.isEmpty { try? await Task.sleep(for: Self.searchDebounce) }
            guard !Task.isCancelled else { return }
            self?.setFilters { $0.search = text }
        }
    }

    func setView(_ view: TxnView) { setFilters { $0.view = view } }
    func togglePending() { setFilters { $0.pending.toggle() } }
    func openSheet(_ sheet: FilterSheet) { state.sheet = sheet }
    func closeSheet() { state.sheet = nil }

    func pickCategory(_ id: String?) {
        state.sheet = nil
        setFilters { $0.categoryId = id }
    }

    func pickAccount(_ id: String?) {
        state.sheet = nil
        setFilters { $0.accountId = id }
    }

    /// Sets the date filter (nil = any time) and closes the sheet.
    func pickDates(_ dates: DateFilter?) {
        state.sheet = nil
        setFilters { $0.dates = dates }
    }

    /// Another tab's hand-off: that view, category and month, nothing else.
    func open(_ r: TransactionsRequest) {
        searchTask?.cancel()
        state.searchText = ""
        state.sheet = nil
        setFilters {
            $0 = TxnChoice(view: r.view)
            $0.categoryId = r.categoryId
            $0.dates = r.month.map { DateFilterInMonth(month: $0) }
        }
    }

    func clearFilters() {
        searchTask?.cancel()
        state.searchText = ""
        setFilters { $0 = TxnChoice(view: $0.view) }
    }

    func loadMore() {
        Task { [pager] in try? await pager.loadMore() }
    }

    func retry() {
        Task { [pager] in try? await pager.refresh() }
    }

    /// Pull to refresh: sync every bank, then reload the list.
    func sync() async {
        guard !state.syncing else { return }
        state.syncing = true
        let result = try? await connections.syncAll()
        try? await pager.refresh()
        state.syncing = false
        toasts.show(Self.syncMessage(result))
    }

    /// Swipe (or the VoiceOver action) on a needs-review row; Undo puts it back.
    func markReviewed(_ id: String, reviewed: Bool = true) {
        let merchant = paged.items.first { $0.id == id }?.merchant
            ?? transactions.reviewQueue.value.items.first { $0.id == id }?.merchant ?? ""
        Self.markReviewed(id, merchant: merchant, reviewed: reviewed, in: transactions, toasts: toasts)
    }

    /// Marks reviewed and says so, with Undo (here and in a category's month).
    static func markReviewed(_ id: String, merchant: String, reviewed: Bool = true, in transactions: TransactionsRepository, toasts: ToastCenter) {
        Task {
            guard let r = try? await transactions.markReviewed(id: id, reviewed: reviewed) else { return }
            switch onEnum(of: r) {
            case .err(let e): toasts.show(e.error.writeMessage)
            case .ok where reviewed:
                toasts.show("\(merchant) marked reviewed.", undo: { markReviewed(id, merchant: merchant, reviewed: false, in: transactions, toasts: toasts) })
            case .ok: break
            }
        }
    }

    /// Sync now's / pull to refresh's message (every screen that syncs): shared `OverviewDisplay.syncResult`, which says
    /// the bank is being checked when nothing is new but the server asked Plaid to refresh.
    static func syncMessage(_ r: ApiResult?) -> String {
        guard let r else { return AppErrorOffline.shared.readMessage }
        switch onEnum(of: r) {
        case .ok(let ok):
            let result = ok.value as? SyncResult
            return OverviewDisplay.shared.syncResult(added: result?.added ?? 0, refreshing: result?.refreshing ?? false)
        case .err(let e):
            return e.error is AppErrorNeedsReauth ? "Fix the bank connection to sync again." : e.error.readMessage
        }
    }

    // MARK: Plumbing

    private func setFilters(_ change: (inout TxnChoice) -> Void) {
        var f = state.filters
        change(&f)
        guard f != state.filters else { return }
        state.filters = f
        pager = transactions.pager(filter: f.shared.toFilter())
        startPager(refresh: true)
        remap()
    }

    private func startPager(refresh: Bool) {
        pagerTask?.cancel()
        let p = pager
        paged = p.state.value
        pagerTask = Task { [weak self] in
            if refresh { Task { try? await p.refresh() } }
            await p.state.observe { [weak self] value in
                guard let self else { return }
                let rowsChanged = value.items != self.paged.items
                self.paged = value
                self.remap()
                if rowsChanged { self.refreshTotal() }
            }
        }
        refreshTotal()
    }

    /// With a date filter: total every match on the server. Re-asked when the filters or rows change.
    private func refreshTotal() {
        totalTask?.cancel()
        let f = state.filters
        guard f.dates != nil else {
            state.total = nil
            return
        }
        state.total = FilterTotal(amount: state.total?.amount, count: state.total?.count ?? 0, loading: true)
        totalTask = Task { [weak self, transactions] in
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled, let r = try? await transactions.summary(filter: f.shared.toFilter()), !Task.isCancelled else { return }
            switch onEnum(of: r) {
            case .ok(let ok):
                let s = ok.value as? TransactionSummary
                self?.state.total = FilterTotal(amount: Formatters.shared.money(cents: s?.total ?? 0), count: Int((s?.count ?? 0) - (s?.excludedCount ?? 0)))
            case .err:
                self?.state.total = FilterTotal(failed: true)
            }
        }
    }

    private func remap() {
        state = TransactionsUiState.map(
            paged: paged, categories: categoryList, labels: labelList, accounts: accountList,
            reviewCount: reviewCount, today: clock.today(), local: state
        )
    }
}
