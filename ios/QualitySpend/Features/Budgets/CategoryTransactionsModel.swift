import Foundation
@preconcurrency import Shared

/// One category's month (Android `CategoryTransactionsUiState`).
struct CategoryTransactionsUiState {
    /// "Dining out"; blank until something that knows it has loaded.
    var categoryName = ""
    /// Spent, budget and what's left; nil when the month's budgets didn't load.
    var summary: CategoryMonthSummary?
    /// The month's graph; nil with nothing to draw (no graph, no gear).
    var chart: SpendingChartModel?
    /// Which graph this device shows, the same choice as Overview's.
    var graph: SpendingGraph = .total
    var graphPickerOpen = false
    var groups: [TransactionDayRows] = []
    /// "No purchases yet" / "Nothing in Dining out for December 2026."
    var emptyTitle = ""
    var emptyBody = ""
    var loading = false
    var loadingMore = false
    var endReached = true
    var error: String?
    var staleError: String?
    var syncing = false

    /// Pure mapper (Android `categoryTransactionsUiState`): the list, the month's budgets and the graph's days, which
    /// load separately, → one screen. Nil = nothing loaded or failed yet.
    static func map(
        paged: PagedState, budget: Loadable<BudgetMonth>, days: Loadable<SpendingDays>,
        categoryId: String, month: Kotlinx_datetimeYearMonth, categories: [QsCategory], labels: [QsLabel],
        today: Kotlinx_datetimeLocalDate, local: CategoryTransactionsUiState
    ) -> CategoryTransactionsUiState {
        var s = local
        let display = CategoryMonthDisplay.shared
        let name = budget.value?.lines.first { $0.categoryId == categoryId }?.categoryName
            ?? categories.first { $0.id == categoryId }?.name ?? ""
        let labelNames = Dictionary(labels.map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
        s.categoryName = name
        s.summary = budget.value.map { display.summary(budget: $0, categoryId: categoryId, name: name, today: today) }
        s.chart = SpendingChartDisplay.shared.chart(
            days: days.value, month: month, isCurrentMonth: month.year == today.year && month.month == today.month
        )
        s.groups = display.dayRows(
            items: paged.items, categoryId: categoryId, today: today,
            categoryName: TransactionRowsKt.nameLookup(categories), labelName: { labelNames[$0] }
        )
        s.emptyTitle = display.emptyTitle(month: month, today: today)
        s.emptyBody = display.emptyBody(name: name, month: month)
        // All three before the first draw, so the graph doesn't push the list down.
        let waiting = (budget.value == nil && budget.error == nil) || (days.value == nil && days.error == nil)
        s.loading = paged.error == nil && (!paged.loaded || waiting)
        s.loadingMore = paged.loadingMore
        s.endReached = paged.endReached
        s.error = paged.loaded ? nil : paged.error?.readMessage
        s.staleError = paged.loaded ? (paged.error ?? budget.error ?? days.error)?.readMessage : nil
        return s
    }
}

/// One category's month, opened from its Budgets row (Android `CategoryTransactionsViewModel`): its budget, the graph and
/// the purchases behind it. All three count the same purchases and follow edits made anywhere (a purchase recategorized
/// or split from here), also while the purchase is on top.
@MainActor @Observable
final class CategoryTransactionsModel {
    private var content = CategoryTransactionsUiState()
    var state: CategoryTransactionsUiState {
        var s = content
        s.graph = graphs.graph
        return s
    }

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let graphs: SpendingGraphChoice
    private let categoryId: String
    private let month: Kotlinx_datetimeYearMonth
    private let pager: TransactionPager
    private let observers = Observers()

    private var paged: PagedState
    private var budget: Loadable<BudgetMonth>
    private var days: Loadable<SpendingDays>
    private var categories: [QsCategory]
    private var labels: [QsLabel]
    /// The last totals seen; a change reloads the list.
    private var lastDays: SpendingDays?

    init(app: AppContainer, categoryId: String, month: Kotlinx_datetimeYearMonth) {
        repos = app.repos
        toasts = app.toasts
        graphs = app.graphs
        self.categoryId = categoryId
        self.month = month
        let pager = app.repos.transactions.pager(filter: CategoryMonthDisplay.shared.filter(categoryId: categoryId, month: month))
        self.pager = pager
        paged = pager.state.value
        budget = app.repos.budgets.month(month: month).value
        days = app.repos.budgets.categoryDays(month: month, categoryId: categoryId).value
        categories = (app.repos.categories.allCategories.value.value as? [QsCategory]) ?? []
        labels = (app.repos.labels.labels.value.value as? [QsLabel]) ?? []
        remap()
        observe()
        refresh()
        Task { [repos] in _ = try? await repos.categories.refresh() }
        Task { [repos] in _ = try? await repos.labels.refresh() }
    }

    private func observe() {
        let pages = pager.state
        observers.start("pager") { [weak self] in
            await pages.observe { [weak self] in self?.paged = $0; self?.remap() }
        }
        let budgets = repos.budgets.month(month: month)
        observers.start("budget") { [weak self] in
            await budgets.observe { [weak self] in self?.budget = $0; self?.remap() }
        }
        let totals = repos.budgets.categoryDays(month: month, categoryId: categoryId)
        observers.start("days") { [weak self] in
            await totals.observe { [weak self] in self?.show(days: $0) }
        }
        let cats = repos.categories.allCategories
        observers.start("categories") { [weak self] in
            await cats.observe { [weak self] in self?.categories = ($0.value as? [QsCategory]) ?? []; self?.remap() }
        }
        let labs = repos.labels.labels
        observers.start("labels") { [weak self] in
            await labs.observe { [weak self] in self?.labels = ($0.value as? [QsLabel]) ?? []; self?.remap() }
        }
    }

    /// The totals changed (an edit here or anywhere, a sync): the list may have gained a purchase it never loaded.
    private func show(days d: Loadable<SpendingDays>) {
        days = d
        remap()
        guard let now = d.value else { return }
        if let lastDays, !lastDays.isEqual(now) { reloadList() }
        lastDays = now
    }

    private func remap() {
        content = CategoryTransactionsUiState.map(
            paged: paged, budget: budget, days: days, categoryId: categoryId, month: month,
            categories: categories, labels: labels, today: repos.clock.today(), local: content
        )
    }

    private func reloadList() { Task { [pager] in try? await pager.refresh() } }

    private func refresh() {
        reloadList()
        Task { [repos, month] in _ = try? await repos.budgets.refresh(month: month) }
        Task { [repos, month, categoryId] in _ = try? await repos.budgets.refreshCategoryDays(month: month, categoryId: categoryId) }
    }

    // MARK: Actions

    func retry() { refresh() }
    func loadMore() { Task { [pager] in try? await pager.loadMore() } }

    func sync() async {
        guard !content.syncing else { return }
        content.syncing = true
        let r = try? await repos.connections.syncAll()
        refresh()
        content.syncing = false
        toasts.show(TransactionsModel.syncMessage(r))
    }

    /// The card's gear.
    func openGraphPicker() { content.graphPickerOpen = true }
    func closeGraphPicker() { content.graphPickerOpen = false }

    /// Shows `graph` here and on Overview (remembered on this device) and closes the sheet.
    func pickGraph(_ graph: SpendingGraph) {
        graphs.pick(graph)
        content.graphPickerOpen = false
    }

    /// Swipe (or the VoiceOver action) on a needs-review row; Undo puts it back.
    func markReviewed(_ id: String) {
        let merchant = paged.items.first { $0.id == id }?.merchant ?? ""
        TransactionsModel.markReviewed(id, merchant: merchant, in: repos.transactions, toasts: toasts)
    }
}
