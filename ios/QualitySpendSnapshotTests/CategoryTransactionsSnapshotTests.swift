import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// One category's month, opened from its Budgets row (sample November 2026).
@MainActor
final class CategoryTransactionsSnapshotTests: XCTestCase {
    private let dining = FakeQualitySpendData.companion.CAT_DINING
    private let groceries = FakeQualitySpendData.companion.CAT_GROCERIES
    private let household = FakeQualitySpendData.companion.CAT_HOUSEHOLD
    private var app: AppContainer!

    override func setUp() async throws { app = AppContainer.fake() }

    private func loaded(_ id: String, month: Kotlinx_datetimeYearMonth? = nil, graph: SpendingGraph = .total) async throws -> CategoryTransactionsUiState {
        let m = CategoryTransactionsModel(app: app, categoryId: id, month: month ?? app.repos.clock.currentMonth())
        let end = Date().addingTimeInterval(3)
        while m.state.loading {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        var s = m.state
        s.graph = graph
        return s
    }

    private func all(_ name: String, _ state: CategoryTransactionsUiState, testName: String = #function) {
        // A fixed height that fits it all: the lazy list only guesses its own.
        for (looks, height) in [([Look.light, .dark], 844), ([.largeFont], 1200)] as [([Look], CGFloat)] {
            snap(CategoryTransactionsContent(state: state).environment(app).frame(height: height), named: name, fullScreen: false, looks: looks, testName: testName)
        }
    }

    /// The month's summary with this one line changed.
    private func summary(_ id: String, budget: Int64?, carryIn: Int64 = 0, spent: Int64, remaining: Int64?) -> CategoryMonthSummary {
        let month = app.repos.budgets.month(month: app.repos.clock.currentMonth()).value.value!
        let name = month.lines.first { $0.categoryId == id }?.categoryName ?? ""
        let line = BudgetLine(
            categoryId: id, categoryName: name, budget: budget.map { KotlinLong(value: $0) }, carryIn: carryIn, spent: spent,
            remaining: remaining.map { KotlinLong(value: $0) }, rollover: carryIn != 0, colorSlot: nil, figures: nil
        )
        let changed = BudgetMonth(month: month.month, lines: [line], totalBudget: month.totalBudget, totalSpent: month.totalSpent, uncategorized: month.uncategorized, figures: nil)
        return CategoryMonthDisplay.shared.summary(budget: changed, categoryId: id, name: name, today: app.repos.clock.today())
    }

    /// Under budget, with a split purchase showing Household's part of it.
    func testSplitPart() async throws { all("category_split_part", try await loaded(household)) }

    func testOverBudgetDaily() async throws { all("category_over_daily", try await loaded(dining, graph: .daily)) }

    /// The gear stays, so the graph can come back. Rollover money is said under the budget.
    func testNoGraphCarriedOver() async throws {
        var s = try await loaded(groceries, graph: SpendingGraph.none)
        s.summary = summary(groceries, budget: 90_000, carryIn: 5_000, spent: 74_218, remaining: 20_782)
        all("category_no_graph_carried_over", s)
    }

    func testTrackOnly() async throws {
        var s = try await loaded(dining)
        s.summary = summary(dining, budget: nil, spent: 38_940, remaining: nil)
        all("category_track_only", s)
    }

    /// Nothing spent: no graph and no gear.
    func testFutureMonth() async throws { all("category_future_month", try await loaded(dining, month: Kotlinx_datetimeYearMonth(year: 2026, month: 12))) }

    func testLoading() { all("category_loading", CategoryTransactionsUiState(categoryName: "Dining out", loading: true)) }

    func testError() { all("category_error", CategoryTransactionsUiState(categoryName: "Dining out", error: AppErrorOffline.shared.readMessage)) }

    func testStaleError() async throws {
        var s = try await loaded(dining)
        s.staleError = AppErrorOffline.shared.readMessage
        all("category_stale_error", s)
    }
}
