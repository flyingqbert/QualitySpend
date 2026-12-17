import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// One category's month, opened from its Budgets row, against FakeBackend (sample November 2026).
@MainActor
final class CategoryTransactionsTests: XCTestCase {
    private let dining = FakeQualitySpendData.companion.CAT_DINING
    private let kids = FakeQualitySpendData.companion.CAT_KIDS
    private let household = FakeQualitySpendData.companion.CAT_HOUSEHOLD
    private var backend: FakeBackend!
    private var app: AppContainer!

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    private func opened(_ month: Kotlinx_datetimeYearMonth = ym(2026, 11)) async throws -> CategoryTransactionsModel {
        let m = CategoryTransactionsModel(app: app, categoryId: dining, month: month)
        try await waitUntil { !m.state.loading }
        return m
    }

    private func rows(_ m: CategoryTransactionsModel) -> [TransactionRowModel] { m.state.groups.flatMap(\.rows) }

    func testShowsTheCategorysBudgetGraphAndPurchases() async throws {
        let m = try await opened()
        XCTAssertEqual(m.state.categoryName, "Dining out")
        XCTAssertEqual(m.state.summary?.spent, "$389.40")
        XCTAssertEqual(m.state.summary?.status, "Over by $39.40")
        XCTAssertEqual(m.state.chart?.totals.last?.int64Value, 38_940)
        XCTAssertEqual(rows(m).map(\.merchant), ["Chipotle", "Caribou Coffee"])
        XCTAssertNil(m.state.error)
        XCTAssertNil(m.state.staleError)
    }

    func testEditsMadeElsewhereShowWithNoScreenWatching() async throws {
        // No view (and so no `.task`) here: like while the purchase's own screen is on top.
        let m = try await opened()
        _ = try await app.repos.transactions.categorize(id: "txn-caribou", categoryId: kids, markReviewed: false)
        try await waitUntil { self.rows(m).map(\.merchant) == ["Chipotle"] }
        _ = try await app.repos.transactions.setSplits(id: "txn-chipotle", splits: [
            Split(categoryId: dining, amount: 1_000), Split(categoryId: household, amount: 1_385),
        ])
        try await waitUntil { self.rows(m).first?.amount == "$10.00" }
        XCTAssertEqual(rows(m).first?.splitCategories, "Part of $23.85 · rest in Household")
        _ = try await app.repos.transactions.categorize(id: "txn-caribou", categoryId: dining, markReviewed: false)
        try await waitUntil { self.rows(m).count == 2 }
    }

    func testTheGearsChoiceIsTheOneOverviewUses() async throws {
        let overview = OverviewModel(app: app)
        let m = try await opened()
        XCTAssertEqual(m.state.graph, .total)
        m.openGraphPicker()
        XCTAssertTrue(m.state.graphPickerOpen)
        m.pickGraph(.daily)
        XCTAssertFalse(m.state.graphPickerOpen)
        XCTAssertEqual(m.state.graph, .daily)
        XCTAssertEqual(overview.state.spendingGraph, .daily, "already open: it changes too")
        XCTAssertEqual(app.prefs.spendingGraph, .daily)
        overview.pickGraph(SpendingGraph.none)
        XCTAssertEqual(m.state.graph, SpendingGraph.none)
    }

    func testASwipeMarksReviewedWithUndo() async throws {
        let m = try await opened()
        XCTAssertTrue(rows(m).first?.needsReview ?? false)
        m.markReviewed("txn-chipotle")
        try await waitUntil { self.rows(m).first?.needsReview == false && self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "Chipotle marked reviewed.")
        app.toasts.action?.run()
        try await waitUntil { self.rows(m).first?.needsReview == true }
    }

    func testAMonthThatHasntStartedIsEmptyWithNoGraph() async throws {
        let m = try await opened(ym(2026, 12))
        XCTAssertTrue(m.state.groups.isEmpty)
        XCTAssertNil(m.state.chart)
        XCTAssertEqual(m.state.summary?.spent, "$0.00")
        XCTAssertNil(m.state.summary?.daysLeft)
        XCTAssertEqual(m.state.emptyBody, "Nothing in Dining out for December 2026.")
    }

    func testPullToRefreshSyncsAndReportsReadErrors() async throws {
        let m = try await opened()
        backend.failNext = AppErrorOffline.shared
        await m.sync()
        XCTAssertFalse(m.state.syncing)
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.readMessage)
    }

    func testLoadingFailedAndStale() throws {
        let nov = ym(2026, 11)
        let offline = AppErrorOffline.shared
        let budget = app.repos.budgets.month(month: nov).value
        let days = app.repos.budgets.categoryDays(month: nov, categoryId: dining).value
        func page(_ items: [QsTransaction] = [], loaded: Bool = false, error: AppError? = nil) -> PagedState {
            PagedState(items: items, loading: false, loadingMore: false, endReached: true, error: error, loaded: loaded)
        }
        func map(_ paged: PagedState, _ days: Loadable<SpendingDays>) -> CategoryTransactionsUiState {
            .map(paged: paged, budget: budget, days: days, categoryId: dining, month: nov, categories: backend.data.categories, labels: [], today: backend.data.today, local: .init())
        }
        let items = [backend.data.chipotle]
        let noDays = Loadable<SpendingDays>(value: nil, loading: false, error: nil)
        let failedDays = Loadable<SpendingDays>(value: nil, loading: false, error: offline)

        XCTAssertTrue(map(page(), days).loading)
        XCTAssertTrue(map(page(items, loaded: true), noDays).loading, "waits for the graph, so it doesn't push the list down")
        XCTAssertFalse(map(page(items, loaded: true), days).loading)

        let failed = map(page(error: offline), noDays)
        XCTAssertFalse(failed.loading)
        XCTAssertEqual(failed.error, offline.readMessage)

        // The graph failed: the list still shows, with the banner.
        let noGraph = map(page(items, loaded: true), failedDays)
        XCTAssertNil(noGraph.error)
        XCTAssertNil(noGraph.chart)
        XCTAssertEqual(noGraph.staleError, offline.readMessage)
        XCTAssertEqual(noGraph.groups.count, 1)
        let stale = map(page(items, loaded: true, error: offline), days)
        XCTAssertNil(stale.error)
        XCTAssertEqual(stale.staleError, offline.readMessage)
    }
}
