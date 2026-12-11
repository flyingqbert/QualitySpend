import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Year in review, opened from Overview's calendar button.
@MainActor
final class YearInReviewSnapshotTests: XCTestCase {
    private var app: AppContainer!

    override func setUp() async throws { app = AppContainer.fake() }

    private func state(_ year: Int32, _ value: SpendingYear?, error: AppError? = nil, firstYear: Int32? = nil) -> YearInReviewUiState {
        .map(
            year: year, source: Loadable(value: value, loading: false, error: error),
            firstYear: firstYear.map { KotlinInt(value: $0) }, today: app.repos.clock.today()
        )
    }

    private func sample(_ year: Int32) -> SpendingYear? { app.repos.overview.spendingYear(year: year).value.value }

    private func all(_ name: String, _ state: YearInReviewUiState, testName: String = #function) {
        snap(YearInReviewContent(state: state).environment(app), named: name, fullScreen: false, testName: testName)
    }

    /// November "so far", December not started; the next arrow is off.
    func testCurrentYear() { all("year_current", state(2026, sample(2026))) }

    /// The first year with spending (it began in March): the previous arrow is off.
    func testFirstYear() { all("year_first", state(2025, sample(2025))) }

    func testEmpty() { all("year_empty", state(2024, sample(2024))) }

    /// Six-figure months and a month with more refunds than purchases.
    func testLongAmounts() {
        let totals: [Int64] = (1...12).map { $0 == 2 ? -12_345_678 : $0 == 12 ? 0 : 98_765_432 }
        let months = totals.enumerated().map { SpendingMonth(month: Kotlinx_datetimeYearMonth(year: 2026, month: Int32($0.offset + 1)), total: $0.element) }
        all("year_long_amounts", state(2026, SpendingYear(year: 2026, months: months, total: totals.reduce(0, +), firstYear: 2024)))
    }

    func testLoading() { all("year_loading", state(2025, nil, firstYear: 2024)) }

    func testError() { all("year_error", state(2026, nil, error: AppErrorOffline.shared)) }

    func testStaleError() { all("year_stale_error", state(2026, sample(2026), error: AppErrorOffline.shared)) }
}
