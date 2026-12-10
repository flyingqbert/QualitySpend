import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I3: Overview on the fake sample data (November 2026, a re-auth bank, 2+ banks summary).
@MainActor
final class OverviewSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func loaded(_ app: AppContainer = .fake()) async throws -> OverviewModel {
        let m = OverviewModel(app: app)
        run = Task { await m.run() }
        let end = Date().addingTimeInterval(3)
        while m.state.summary == nil || !m.state.canManageBanks {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        return m
    }

    func testOverview() async throws {
        let app = AppContainer.fake()
        let m = try await loaded(app)
        snap(OverviewContent(state: m.state, actions: .init()).environment(app), named: "overview", fullScreen: false)
    }

    /// The Spent card's other looks: daily bars, and a refund day with nothing last month to compare with.
    func testSpentCardGraphs() async throws {
        let s = try await loaded().state
        let summary = try XCTUnwrap(s.summary)
        func longs(_ v: [Int64]) -> [KotlinLong] { v.map { KotlinLong(value: $0) } }
        let edges = SpendingChartDisplay.shared.chart(
            days: SpendingDays(totals: longs([4_000, 9_000, 6_500, 6_500, 12_000]), previousTotals: []),
            month: try XCTUnwrap(s.month), isCurrentMonth: true
        )
        snap(VStack(spacing: QsSpacing.m) {
            SummaryCard(summary: summary, link: nil, chart: s.spendingChart, graph: .total, onOpenLink: {})
            SummaryCard(summary: summary, link: nil, chart: s.spendingChart, graph: .daily, onOpenLink: {})
            SummaryCard(summary: summary, link: nil, chart: s.spendingChart, graph: SpendingGraph.none, onOpenLink: {})
            SummaryCard(summary: summary, link: nil, chart: edges, graph: .daily, onOpenLink: {})
        }.padding(QsSpacing.l), named: "spent_card_graphs", fullScreen: false)
    }

    func testGraphPicker() {
        snap(GraphPickerSheet(selected: .total, onPick: { _ in }, onClose: {}), named: "graph_picker")
    }

    func testOverviewBanksOpen() async throws {
        let app = AppContainer.fake()
        let m = try await loaded(app)
        m.toggleBanks()
        snap(OverviewContent(state: m.state, actions: .init()).environment(app), named: "overview_banks_open", fullScreen: false, looks: [.light])
    }
}
