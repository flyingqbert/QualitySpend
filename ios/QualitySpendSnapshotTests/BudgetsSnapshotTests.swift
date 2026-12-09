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
            BudgetsContentView(state: s, actions: .init(), bills: AnyView(BillsContentView(state: b.state, actions: .init()))).environment(app),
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
        snap(BillSheetView(sheet: try XCTUnwrap(b.state.sheet), state: b.state).environment(app), named: "bill_sheet", fullScreen: false, looks: [.light, .largeFont])
    }

    func testBudgetEdit() async throws {
        let app = AppContainer.fake()
        _ = try await app.repos.categories.refresh()
        let m = BudgetEditModel(app: app, month: app.repos.clock.currentMonth())
        await m.load()
        snap(BudgetEditScreen(model: m, onBack: {}).environment(app), named: "budget_edit")
    }
}
