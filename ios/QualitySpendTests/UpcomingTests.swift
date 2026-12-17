import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Upcoming expenses against FakeBackend (sample series, Sat, Nov 28, 2026): Overview's card, the screen, the series
/// sheet, Not recurring with Undo, Bring back, and rollback on a failed write.
@MainActor
final class UpcomingTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []
    private let xcel = FakeUpcoming.shared.XCEL

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func overview() async throws -> OverviewModel {
        let m = OverviewModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.upcoming != nil && m.state.summary != nil }
        return m
    }

    private func rowIds(_ m: UpcomingModel) -> [String] { m.state.content.sections.flatMap { $0.rows.map(\.id) } }

    func testOverviewCardOnTheCurrentMonthOnly() async throws {
        let m = try await overview()
        let card = try XCTUnwrap(m.state.upcoming)
        XCTAssertEqual(card.total, "About $2,356 in the next 30 days")
        XCTAssertEqual(card.rows.map(\.merchant), ["Spotify", "Little Sprouts Daycare", "Netflix", "Xcel Energy"])
        m.pickMonth(Kotlinx_datetimeYearMonth(year: 2026, month: 10))
        XCTAssertNil(m.state.upcoming)
    }

    func testSheetOpensWithChargesAndNotRecurringOffersUndo() async throws {
        let m = try await overview()
        m.openUpcoming(xcel)
        try await waitUntil { m.upcomingSeries.sheet?.charges.count == 6 }
        XCTAssertEqual(m.upcomingSeries.sheet?.summary.nextCharge, "Dec 3–6")
        m.upcomingSeries.notRecurring(xcel)
        XCTAssertNil(m.upcomingSeries.sheet)
        XCTAssertEqual(app.toasts.message, "Xcel Energy won't show as upcoming.")
        try await waitUntil { m.state.upcoming?.rows.contains { $0.id == self.xcel } == false }
        XCTAssertTrue(app.repos.upcoming.list.value.value?.dismissed.contains { $0.merchant == "Xcel Energy" } ?? false)
        // Undo puts it back.
        app.toasts.action?.run()
        try await waitUntil { m.state.upcoming?.rows.contains { $0.id == self.xcel } == true }
    }

    func testFailedNotRecurringRollsBackAndSays() async throws {
        let m = try await overview()
        backend.failNext = AppErrorOffline.shared
        m.upcomingSeries.notRecurring(xcel)
        try await waitUntil { self.app.toasts.message == AppErrorOffline.shared.message }
        XCTAssertTrue(m.state.upcoming?.rows.contains { $0.id == self.xcel } ?? false)
    }

    func testScreenSectionsAndBringBack() async throws {
        let m = UpcomingModel(app: app)
        try await waitUntil { !m.state.content.sections.isEmpty }
        XCTAssertEqual(m.state.content.sections.map(\.title), ["Late", "Next 30 days · about $2,356", "Later", "Date unknown"])
        XCTAssertEqual(m.state.content.dismissed.map(\.merchant), ["Venmo", "YMCA"])
        m.toggleDismissed()
        XCTAssertTrue(m.state.dismissedOpen)
        m.series.bringBack(FakeUpcoming.shared.VENMO)
        try await waitUntil { m.state.content.dismissed.map(\.merchant) == ["YMCA"] }
        XCTAssertEqual(app.toasts.message, "Venmo is back in Upcoming.")
    }

    func testScreenNotRecurringLeavesTheList() async throws {
        let m = UpcomingModel(app: app)
        try await waitUntil { self.rowIds(m).contains(self.xcel) }
        m.series.open(xcel)
        m.series.notRecurring(xcel)
        try await waitUntil { !self.rowIds(m).contains(self.xcel) }
        XCTAssertTrue(m.state.content.dismissed.contains { $0.merchant == "Xcel Energy" })
    }

    // MARK: Parity with Android's tests

    private func hidden(_ id: String) -> Bool { app.repos.upcoming.list.value.value?.dismissed.contains { $0.id == id } ?? false }

    func testFailedUndoSaysAndTheSeriesStaysHidden() async throws {
        let m = try await overview()
        m.upcomingSeries.notRecurring(xcel)
        try await waitUntil { self.hidden(self.xcel) && self.app.repos.upcoming.list.value.value?.item(id: self.xcel) == nil }
        try await Task.sleep(for: .milliseconds(100))
        backend.failNext = AppErrorOffline.shared
        app.toasts.action?.run()
        try await waitUntil { self.app.toasts.message == AppErrorOffline.shared.message }
        XCTAssertTrue(hidden(xcel))
        XCTAssertFalse(m.state.upcoming?.rows.contains { $0.id == self.xcel } ?? true)
    }

    func testFailedBringBackSaysAndKeepsItHidden() async throws {
        let m = UpcomingModel(app: app)
        try await waitUntil { !m.state.content.dismissed.isEmpty }
        backend.failNext = AppErrorOffline.shared
        m.series.bringBack(FakeUpcoming.shared.VENMO)
        try await waitUntil { self.app.toasts.message == AppErrorOffline.shared.message }
        XCTAssertEqual(m.state.content.dismissed.map(\.merchant), ["Venmo", "YMCA"])
    }

    func testSyncNowWithAnErrorSaysSoAndKeepsTheList() async throws {
        let m = UpcomingModel(app: app)
        try await waitUntil { !m.state.content.sections.isEmpty }
        backend.failNext = AppErrorOffline.shared
        await m.sync()
        XCTAssertFalse(m.state.syncing)
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.readMessage)
        XCTAssertFalse(m.state.content.sections.isEmpty)
    }

    /// Not recurring, then Back: the screen's model is gone, and the toast's Undo still brings the series back.
    func testUndoWorksAfterTheScreenIsGone() async throws {
        weak var gone: UpcomingModel?
        do {
            let m = UpcomingModel(app: app)
            gone = m
            try await waitUntil { self.rowIds(m).contains(self.xcel) }
            m.series.notRecurring(xcel)
            try await waitUntil { self.hidden(self.xcel) }
        }
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertNil(gone)
        app.toasts.action?.run()
        try await waitUntil { self.app.repos.upcoming.list.value.value?.item(id: self.xcel) != nil && !self.hidden(self.xcel) }
    }

    /// Nothing recurring, or nothing loaded yet: no card on Overview.
    func testOverviewHidesTheCardWithNothingRecurringOrWhileLoading() async throws {
        let m = try await overview()
        let l = try XCTUnwrap(app.repos.upcoming.list.value.value)
        backend.setUpcoming(state: Loadable(value: l.doCopy(today: l.today, horizonDays: l.horizonDays, items: [], total: 0, totalApprox: false, dismissed: []), loading: false, error: nil))
        try await waitUntil { m.state.upcoming == nil }
        backend.setUpcoming(state: Loadable(value: l, loading: false, error: nil))
        try await waitUntil { m.state.upcoming != nil }
        backend.setUpcoming(state: Loadable(value: nil, loading: true, error: nil))
        try await waitUntil { m.state.upcoming == nil }
    }
}
