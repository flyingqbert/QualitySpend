import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I4: Budgets (Spending, Bills), Edit budgets and a bill's sheet on the fake sample November.
@MainActor
final class BudgetsSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func wait(_ done: () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !done() {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
    }

    func testBudgets() async throws {
        let app = AppContainer.fake()
        let m = BudgetsModel(app: app)
        run = Task { await m.run() }
        try await wait { m.state.content != nil }
        snap(BudgetsContentView(state: m.state, actions: .init()).environment(app), named: "budgets", fullScreen: false)
    }

    // MARK: Total budget card (design/total-budget/plan.md §3b), on the sample November edited in place

    private let data = FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)

    /// The sample month with each line changed by `f`; the month's total spent follows the lines.
    private func edited(totalBudget: Int64? = nil, _ f: (BudgetLine) -> BudgetLine) -> BudgetMonth {
        let b = data.budget
        let lines = b.lines.map(f)
        let delta = lines.reduce(Int64(0)) { $0 + $1.spent } - b.lines.reduce(Int64(0)) { $0 + $1.spent }
        return BudgetMonth(
            month: b.month, lines: lines, totalBudget: totalBudget ?? b.totalBudget, totalSpent: b.totalSpent + delta,
            uncategorized: b.uncategorized, figures: nil
        )
    }

    private func line(_ l: BudgetLine, name: String? = nil, budget: Int64?? = .none, spent: Int64? = nil) -> BudgetLine {
        let newBudget: Int64? = budget ?? cents(l.budget)
        let newSpent = spent ?? l.spent
        return BudgetLine(
            categoryId: l.categoryId, categoryName: name ?? l.categoryName, budget: newBudget.map { KotlinLong(value: $0) },
            carryIn: l.carryIn, spent: newSpent, remaining: newBudget.map { KotlinLong(value: $0 + l.carryIn - newSpent) },
            rollover: l.rollover, colorSlot: l.colorSlot, figures: nil
        )
    }

    /// A nullable `Money` reaches Swift as an opaque Kotlin box (`Any`), so its cents are read back from `Money.toString()` ("$1,234.56").
    private func cents(_ money: Any?) -> Int64? {
        guard let money else { return nil }
        if let n = money as? NSNumber { return n.int64Value }
        let digits = String(describing: money).filter { $0.isNumber || $0 == "-" }
        return Int64(digits)
    }

    private func state(_ month: BudgetMonth, uncategorized: Int? = nil) -> BudgetsUiState {
        let count = uncategorized ?? data.transactions.filter(\.isUncategorized).count
        return BudgetsUiState.map(
            source: Loadable(value: month, loading: false, error: nil), month: data.month, today: data.today,
            uncategorizedCount: count, local: BudgetsUiState()
        )
    }

    private func snapState(_ s: BudgetsUiState, named name: String, testName: String = #function) {
        snap(BudgetsContentView(state: s, actions: .init()).environment(AppContainer.fake()), named: name, fullScreen: false, testName: testName)
    }

    /// Over: warning fill plus "Over by $12.00" with its icon (Dining out raised by $627.63).
    func testBudgetsOver() {
        let dining = FakeQualitySpendData.companion.CAT_DINING
        let month = edited { $0.categoryId == dining ? line($0, spent: $0.spent + 62_763) : $0 }
        let s = state(month)
        XCTAssertEqual(s.content?.totalBudget?.over, true)
        snapState(s, named: "budgets_over")
    }

    /// The 1st of the month: no spending bar, the card at "$0.00 of $2,800 · 0%".
    func testBudgetsNothingSpent() {
        let b = edited { line($0, spent: 0) }
        let month = BudgetMonth(month: b.month, lines: b.lines, totalBudget: b.totalBudget, totalSpent: 0, uncategorized: 0, figures: nil)
        snapState(state(month, uncategorized: 0), named: "budgets_nothing_spent")
    }

    /// No budgets: the card is hidden and the subtitle is only days left.
    func testBudgetsNoBudgets() {
        let s = state(edited(totalBudget: 0) { line($0, budget: .some(nil)) })
        XCTAssertNil(s.content?.totalBudget)
        snapState(s, named: "budgets_no_budgets")
    }

    // MARK: "Only categories with budgets" on the spending bar

    private func budgetedOnly(_ month: BudgetMonth) -> BudgetsUiState {
        var local = BudgetsUiState()
        local.budgetedOnly = true
        return BudgetsUiState.map(
            source: Loadable(value: month, loading: false, error: nil), month: data.month, today: data.today,
            uncategorizedCount: data.transactions.filter(\.isUncategorized).count, local: local
        )
    }

    /// The switch on, Dining out without a budget: the bar, headline and caption are budgeted categories only.
    func testBudgetsOnlyBudgeted() {
        let dining = FakeQualitySpendData.companion.CAT_DINING
        let diningBudget = cents(data.budget.lines.first { $0.categoryId == dining }!.budget)!
        let month = edited(totalBudget: data.budget.totalBudget - diningBudget) { $0.categoryId == dining ? line($0, budget: .some(nil)) : $0 }
        let s = budgetedOnly(month)
        XCTAssertTrue(s.barBudgetedOnly)
        XCTAssertNotEqual(s.barSpentText, s.content?.spentText)
        XCTAssertFalse(s.barSegments.contains { $0.key == dining })
        snapState(s, named: "budgets_only_budgeted")
    }

    /// The switch on and no budgeted category has spent: a muted line in place of the bar; the switch stays.
    func testBudgetsOnlyBudgetedNothingSpent() {
        let groceries = FakeQualitySpendData.companion.CAT_GROCERIES
        let budget = cents(data.budget.lines.first { $0.categoryId == groceries }!.budget)!
        let month = edited(totalBudget: budget) { $0.categoryId == groceries ? line($0, spent: 0) : line($0, budget: .some(nil)) }
        let s = budgetedOnly(month)
        XCTAssertTrue(s.barSegments.isEmpty)
        XCTAssertFalse(s.content?.segments.isEmpty ?? true)
        snapState(s, named: "budgets_only_budgeted_empty")
    }

    /// One budget with a long name, and spending in categories without one: the caption names it, adds the suffix and wraps.
    func testBudgetsOneBudgetLongName() {
        let groceries = FakeQualitySpendData.companion.CAT_GROCERIES
        let budget = cents(data.budget.lines.first { $0.categoryId == groceries }!.budget)!
        let month = edited(totalBudget: budget) {
            $0.categoryId == groceries ? line($0, name: "Groceries, household basics & 100% of the *Costco* runs") : line($0, budget: .some(nil))
        }
        let s = state(month)
        XCTAssertEqual(
            s.content?.totalBudget?.caption,
            "Only Groceries, household basics & 100% of the *Costco* runs has a budget. Spending in categories without a budget isn't counted."
        )
        snapState(s, named: "budgets_one_budget_long_name")
    }

    func testBills() async throws {
        let app = AppContainer.fake()
        let b = BillsModel(app: app)
        b.setMonth(app.repos.clock.currentMonth())
        try await wait { b.state.content != nil }
        var s = BudgetsUiState()
        s.view = .bills
        s.monthTitle = "November 2026"
        s.loading = false
        snap(
            BudgetsContentView(state: s, actions: .init(), bills: { _ in AnyView(BillsContentView(state: b.state, actions: .init())) }).environment(app),
            named: "bills", fullScreen: false
        )
    }

    func testBillSheet() async throws {
        let app = AppContainer.fake()
        let b = BillsModel(app: app)
        b.setMonth(app.repos.clock.currentMonth())
        try await wait { b.state.content != nil }
        b.open(try XCTUnwrap(b.state.content?.bills.first?.typeId))
        try await wait { b.state.sheet?.loading == false }
        snap(BillSheetView(sheet: try XCTUnwrap(b.state.sheet)).environment(app), named: "bill_sheet", fullScreen: false, looks: [.light, .largeFont])
    }

    func testBudgetEdit() async throws {
        let app = AppContainer.fake()
        _ = try await app.repos.categories.refresh()
        let m = BudgetEditModel(app: app, month: app.repos.clock.currentMonth())
        await m.load()
        snap(BudgetEditScreen(model: m, onBack: {}).environment(app), named: "budget_edit")
    }
}
