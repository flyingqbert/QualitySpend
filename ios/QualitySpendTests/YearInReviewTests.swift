import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Year in review against FakeBackend (November 2026; spending began in March 2025).
@MainActor
final class YearInReviewTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    func testOpensOnTheYearAskedForWithOverviewsTotal() throws {
        let s = YearInReviewModel(app: app, year: 2026).state
        XCTAssertFalse(s.loading)
        XCTAssertEqual(s.switcher.title, "2026")
        let months = try XCTUnwrap(s.review?.months)
        XCTAssertEqual(months[10].amount, "$2,219")
        XCTAssertEqual(months[10].note, "so far")
        XCTAssertTrue(months[10].canOpen)
        XCTAssertFalse(months[11].canOpen)
        XCTAssertNil(months[11].amount)
    }

    func testTheArrowsStopAtThisYearAndTheFirstWithSpending() {
        let m = YearInReviewModel(app: app, year: 2026)
        m.nextYear()
        XCTAssertEqual(m.state.switcher.title, "2026")
        m.previousYear()
        XCTAssertEqual(m.state.switcher.title, "2025")
        XCTAssertEqual(m.state.review?.heading, "Spent in 2025")
        m.previousYear()
        XCTAssertEqual(m.state.switcher.title, "2025", "nothing before March 2025")
        m.nextYear()
        XCTAssertEqual(m.state.switcher.title, "2026")
    }

    func testTheServersTotalIsShownNotTheSumOfTheCards() {
        let months = (1...12).map { SpendingMonth(month: ym(2026, $0), total: $0 == 12 ? 5_000 : 1_000) }
        let year = SpendingYear(year: 2026, months: months, total: 16_000, firstYear: 2026)
        let s = YearInReviewUiState.map(year: 2026, source: Loadable(value: year, loading: false, error: nil), firstYear: nil, today: backend.data.today)
        XCTAssertEqual(s.review?.total, "$160.00")
        XCTAssertNil(s.review?.months[11].amount)
    }

    func testLoadingFailedAndStaleKeepTheArrows() {
        let offline = AppErrorOffline.shared
        func map(_ value: SpendingYear?, _ error: AppError?, first: Int32?) -> YearInReviewUiState {
            .map(year: 2025, source: Loadable(value: value, loading: false, error: error), firstYear: first.map { KotlinInt(value: $0) }, today: backend.data.today)
        }
        let loading = map(nil, nil, first: nil)
        XCTAssertTrue(loading.loading)
        XCTAssertNil(loading.switcher.previousYear, "how far back isn't known yet")
        XCTAssertEqual(loading.switcher.nextYear?.intValue, 2026)
        XCTAssertEqual(map(nil, nil, first: 2024).switcher.previousYear?.intValue, 2024, "carried over from the year before")

        let failed = map(nil, offline, first: 2024)
        XCTAssertFalse(failed.loading)
        XCTAssertEqual(failed.error, offline.readMessage)
        XCTAssertEqual(failed.switcher.nextYear?.intValue, 2026)

        let stale = map(app.repos.overview.spendingYear(year: 2025).value.value, offline, first: nil)
        XCTAssertNil(stale.error)
        XCTAssertEqual(stale.staleError, offline.readMessage)
        XCTAssertNotNil(stale.review)
    }

    func testFollowsEditsWithNoScreenWatching() async throws {
        let m = YearInReviewModel(app: app, year: 2026)
        let before = try XCTUnwrap(m.state.review?.total)
        // A purchase paid from savings leaves November's total.
        _ = try await app.repos.goals.payFromGoal(transactionId: "txn-chipotle", goalId: FakeQualitySpendData.companion.GOAL_COUCH)
        try await waitUntil { m.state.review?.total != before }
    }

    func testPullToRefreshSyncsAndReportsReadErrors() async {
        let m = YearInReviewModel(app: app, year: 2026)
        backend.failNext = AppErrorOffline.shared
        await m.sync()
        XCTAssertFalse(m.state.syncing)
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.readMessage)
    }
}
