import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I2 screens on the fake sample data: Transactions (All, Needs review), Transaction detail and Split.
@MainActor
final class ReviewLoopSnapshotTests: XCTestCase {
    private var runs: [Task<Void, Never>] = []

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func app() async throws -> AppContainer {
        let app = AppContainer.fake()
        try await app.repos.transactions.refreshReviewQueue()
        _ = try await app.repos.categories.refresh()
        _ = try await app.repos.labels.refresh()
        _ = try await app.repos.connections.refresh()
        return app
    }

    private func settle(_ condition: @MainActor () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !condition() {
            if Date() > end { XCTFail("timed out"); return }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
    }

    func testTransactionsAll() async throws {
        let app = try await app()
        let m = TransactionsModel(app: app)
        runs.append(Task { await m.run() })
        try await settle { !m.state.loading && !m.state.groups.isEmpty }
        snap(TransactionsScreen(model: m).environment(app), named: "transactions_all")
    }

    func testTransactionsNeedsReview() async throws {
        let app = try await app()
        let m = TransactionsModel(app: app, needsReview: true)
        runs.append(Task { await m.run() })
        try await settle { !m.state.loading && !m.state.groups.isEmpty }
        snap(TransactionsScreen(model: m).environment(app), named: "transactions_review")
    }

    func testDetailNeedsReview() async throws {
        let app = try await app()
        let first = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first)
        let m = TransactionDetailModel(app: app, id: first.id)
        runs.append(Task { await m.run() })
        try await settle { m.state.merchant != "" && !m.state.categoryOptions.isEmpty }
        snap(TransactionDetailScreen(model: m, onBack: {}).environment(app), named: "detail_review")
    }

    func testSplit() async throws {
        let app = try await app()
        let t = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first { !$0.isSplit && $0.amount >= 1000 })
        let m = SplitModel(app: app, id: t.id)
        runs.append(Task { await m.run() })
        try await settle { m.lines.count == 2 }
        m.pickerFor = 1
        m.pick(FakeQualitySpendData.companion.CAT_HOUSEHOLD)
        m.editAmount(0, SplitText.shared.plain(cents: t.amount - 1000))
        snap(SplitScreen(model: m, onBack: {}).environment(app), named: "split")
    }
}
