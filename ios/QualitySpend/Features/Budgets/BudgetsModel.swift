import SwiftUI
@preconcurrency import Shared

/// The sides of Budgets, in switch order (Android `BudgetsView`).
enum BudgetsView: String, CaseIterable {
    case spending, saving, bills

    var title: String {
        switch self {
        case .spending: "Spending"
        case .saving: "Saving"
        case .bills: "Bills"
        }
    }
}

/// Budgets' screen state (Android `BudgetsUiState`); the month's content comes from shared `budgetsContent`.
struct BudgetsUiState {
    var month: Kotlinx_datetimeYearMonth?
    /// "November 2026"
    var monthTitle = ""
    var prevTitle = ""
    var nextTitle = ""
    var canGoNext = false
    var content: BudgetsContent?
    var loading = true
    var error: String?
    var staleError: String?
    var syncing = false
    var view: BudgetsView = .spending
    /// The spending bar piece that's selected (a category id or "other"); cleared on a new month.
    var selectedSegment: String?
    var colorsInfoOpen = false
    /// "Only categories with budgets" on the spending bar (remembered on this device; off = every category).
    var budgetedOnly = false

    var isEmpty: Bool { content.map { $0.rows.isEmpty && $0.trackOnly.isEmpty } ?? false }

    /// The switch shows only when the month has budgets; without them the bar is every category, whatever it's set to.
    var showsBudgetedSwitch: Bool { content?.totalBudget != nil }
    /// The bar shows budgeted categories only: the switch is on and showing.
    var barBudgetedOnly: Bool { budgetedOnly && showsBudgetedSwitch }
    /// The spending bar's pieces and headline, per the switch.
    var barSegments: [SpendSegmentModel] { (barBudgetedOnly ? content?.budgetedSegments : content?.segments) ?? [] }
    var barSpentText: String { (barBudgetedOnly ? content?.budgetedSpentText : content?.spentText) ?? "" }

    /// Pure mapper (Android `budgetsUiState`).
    static func map(
        source: Loadable<BudgetMonth>, month: Kotlinx_datetimeYearMonth, today: Kotlinx_datetimeLocalDate,
        uncategorizedCount: Int?, local: BudgetsUiState
    ) -> BudgetsUiState {
        var s = local
        let f = Formatters.shared
        s.month = month
        s.monthTitle = f.monthTitle(ym: month)
        s.prevTitle = f.monthTitle(ym: MonthSteps.shared.previous(month: month))
        s.nextTitle = f.monthTitle(ym: MonthSteps.shared.next(month: month))
        s.canGoNext = MonthSteps.shared.canGoNext(month: month, today: today)
        let b = source.value
        let err = source.error?.readMessage
        s.loading = b == nil && err == nil
        s.error = b == nil ? err : nil
        s.staleError = b != nil ? err : nil
        s.content = b?.budgetsContent(today: today, uncategorizedCount: uncategorizedCount.map { KotlinInt(value: Int32($0)) })
        return s
    }
}

/// Budgets (Android `BudgetsViewModel`): `/v1/budget` for the month on screen; pull to refresh = Sync now.
@MainActor @Observable
final class BudgetsModel {
    private(set) var state = BudgetsUiState()

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let prefs: AppPreferences
    private let router: AppRouter
    private(set) var month: Kotlinx_datetimeYearMonth
    private var source: Loadable<BudgetMonth>
    private var uncategorizedCount: Int?
    private var local = BudgetsUiState()
    private var monthTask: Task<Void, Never>?
    private var countTask: Task<Void, Never>?

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        prefs = app.prefs
        router = app.router
        let m = app.repos.clock.currentMonth()
        month = m
        source = app.repos.budgets.month(month: m).value
        local.view = BudgetsView(rawValue: app.prefs.budgetsView) ?? .spending
        local.budgetedOnly = app.prefs.budgetsBudgetedOnly
        remap()
    }

    func run() async {
        observeMonth()
        // Lives as long as the screen's task; the month's observers stop with it.
        while !Task.isCancelled { try? await Task.sleep(for: .seconds(3600)) }
        monthTask?.cancel()
        countTask?.cancel()
    }

    private func observeMonth() {
        monthTask?.cancel()
        countTask?.cancel()
        let m = month
        let flow = repos.budgets.month(month: m)
        let overview = repos.overview.overview(month: m)
        Task { [repos] in _ = try? await repos.budgets.refresh(month: m) }
        Task { [repos] in _ = try? await repos.overview.refresh(month: m) }
        monthTask = Task { [weak self] in
            await flow.observe { [weak self] in
                self?.source = $0
                self?.remap()
            }
        }
        // The Uncategorized card's count comes from the month's overview.
        countTask = Task { [weak self] in
            await overview.observe { [weak self] in
                self?.uncategorizedCount = ($0.value?.uncategorizedCount).map(Int.init)
                self?.remap()
            }
        }
    }

    private func remap() {
        state = BudgetsUiState.map(source: source, month: month, today: repos.clock.today(), uncategorizedCount: uncategorizedCount, local: local)
    }

    private func update(_ change: (inout BudgetsUiState) -> Void) {
        change(&local)
        remap()
    }

    private func go(to m: Kotlinx_datetimeYearMonth) {
        month = m
        source = repos.budgets.month(month: m).value
        local.selectedSegment = nil
        remap()
        observeMonth()
    }

    // MARK: Actions

    func prevMonth() { go(to: MonthSteps.shared.previous(month: month)) }
    func nextMonth() { if state.canGoNext { go(to: MonthSteps.shared.next(month: month)) } }

    func retry() { observeMonth() }

    func sync() async {
        guard !local.syncing else { return }
        update { $0.syncing = true }
        let r = try? await repos.connections.syncAll()
        _ = try? await repos.budgets.refresh(month: month)
        // A sync also sets savings contributions aside on the server.
        _ = try? await repos.goals.refresh()
        update { $0.syncing = false }
        toasts.show(TransactionsModel.syncMessage(r))
    }

    func show(_ view: BudgetsView) {
        prefs.budgetsView = view.rawValue
        update { $0.view = view }
    }

    /// Overview's "See all budgets" (Spending, on its month) or "All goals" (Saving): wins over the side shown last.
    func open(_ r: BudgetsRequest) {
        show(r.view)
        if let m = r.month, !m.isEqual(month) { go(to: m) }
    }

    /// A piece of the spending bar: select it (its rows stay, the rest fade), or clear it when tapped again.
    func selectSegment(_ key: String?) { update { $0.selectedSegment = $0.selectedSegment == key ? nil : key } }

    /// The "Only categories with budgets" switch: remembered on this device; the selected piece clears (it may be gone).
    func setBudgetedOnly(_ on: Bool) {
        prefs.budgetsBudgetedOnly = on
        update {
            $0.budgetedOnly = on
            $0.selectedSegment = nil
        }
    }

    func openColorsInfo() { update { $0.colorsInfoOpen = true } }
    func closeColorsInfo() { update { $0.colorsInfoOpen = false } }

    func reviewUncategorized() { router.openTransactions(TransactionsRequest(view: .needsReview)) }
}
