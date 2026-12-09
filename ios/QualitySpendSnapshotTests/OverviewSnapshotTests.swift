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

    func testOverviewBanksOpen() async throws {
        let app = AppContainer.fake()
        let m = try await loaded(app)
        m.toggleBanks()
        snap(OverviewContent(state: m.state, actions: .init()).environment(app), named: "overview_banks_open", fullScreen: false, looks: [.light])
    }
}
