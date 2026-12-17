import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Upcoming expenses (design/upcoming-expenses/plan.md §9): Overview's card on its own (whole at large text; Overview's
/// own snapshot shows it in place), the Upcoming screen and the series sheet, on the sample series (Sat, Nov 28, 2026).
/// Every state comes from shared `upcomingCard` / `upcomingScreen` / `upcomingSheet`, like Android's Paparazzi tests.
@MainActor
final class UpcomingSnapshotTests: XCTestCase {
    private let data = FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    private lazy var backend = FakeBackend(data: data)
    /// The day after the sample's: yesterday's list is stale.
    private let tomorrow = Kotlinx_datetimeLocalDate(year: 2026, month: 11, day: 29)

    private func loadable(_ list: UpcomingList?, loading: Bool = false, error: AppError? = nil) -> Loadable<UpcomingList> {
        Loadable(value: list, loading: loading, error: error)
    }

    // MARK: Card

    private func card(_ name: String, _ model: UpcomingCardModel?, testName: String = #function) throws {
        let m = try XCTUnwrap(model)
        snap(UpcomingCard(card: m).padding(QsSpacing.l), named: name, fullScreen: false, testName: testName)
    }

    private func cardFor(_ source: Loadable<UpcomingList>, today: Kotlinx_datetimeLocalDate? = nil) -> UpcomingCardModel? {
        UpcomingViewsKt.upcomingCard(source: source, localToday: today ?? data.today, isCurrentMonth: true)
    }

    /// Spotify late (at most 1 Late, first), then the next three by date; "About $2,356 in the next 30 days".
    func testCard() throws { try card("upcoming_card", cardFor(loadable(data.upcoming))) }

    /// Series exist but nothing is due in 30 days: the Late row stays, then the one muted line.
    func testCardNothingDue() throws {
        let l = data.upcoming
        let list = l.doCopy(today: l.today, horizonDays: l.horizonDays, items: l.items.filter { $0.section != .next30 }, total: 0, totalApprox: false, dismissed: l.dismissed)
        try card("upcoming_card_nothing_due", cardFor(loadable(list)))
    }

    /// First load failed, nothing cached: the read error and "Try again".
    func testCardLoadError() throws { try card("upcoming_card_error", cardFor(loadable(nil, error: AppErrorOffline.shared))) }

    /// Yesterday's list after midnight with the refetch failing: no rows, no total, the error and "Try again".
    func testCardStale() throws { try card("upcoming_card_stale", cardFor(loadable(data.upcoming, error: AppErrorOffline.shared), today: tomorrow)) }

    /// Yesterday's list while its refetch is in flight: one placeholder row, never a header-only card.
    func testCardStaleRefetching() throws { try card("upcoming_card_stale_refetching", cardFor(loadable(data.upcoming, loading: true), today: tomorrow)) }

    /// Nothing recurring, or a past month: no card at all.
    func testCardHidden() {
        let l = data.upcoming
        let empty = l.doCopy(today: l.today, horizonDays: l.horizonDays, items: [], total: 0, totalApprox: false, dismissed: [])
        XCTAssertNil(cardFor(loadable(empty)))
        XCTAssertNil(UpcomingViewsKt.upcomingCard(source: loadable(l), localToday: data.today, isCurrentMonth: false))
        XCTAssertNil(cardFor(loadable(nil, loading: true)))
    }

    // MARK: Screen

    private func screen(_ name: String, _ source: Loadable<UpcomingList>, today: Kotlinx_datetimeLocalDate? = nil, dismissedOpen: Bool = false, testName: String = #function) {
        var local = UpcomingUiState()
        local.dismissedOpen = dismissedOpen
        let state = UpcomingUiState.map(source: source, localToday: today ?? data.today, local: local)
        // A fixed height that fits it all: a scroll view only guesses its own.
        for (looks, height) in [([Look.light, .dark], 1100), ([.largeFont], 2300)] as [([Look], CGFloat)] {
            snap(UpcomingContent(state: state).frame(height: height), named: name, fullScreen: false, looks: looks, testName: testName)
        }
    }

    /// Every section, then the two hidden merchants (open) and the note.
    func testScreen() { screen("upcoming_screen", loadable(data.upcoming), dismissedOpen: true) }

    func testScreenEmpty() {
        let l = data.upcoming
        screen("upcoming_screen_empty", loadable(l.doCopy(today: l.today, horizonDays: l.horizonDays, items: [], total: 0, totalApprox: false, dismissed: [])))
    }

    func testScreenLoading() { screen("upcoming_screen_loading", loadable(nil, loading: true)) }

    func testScreenError() { screen("upcoming_screen_error", loadable(nil, error: AppErrorOffline.shared)) }

    /// A refresh failed over today's list: the banner above the cached rows (totals kept).
    func testScreenOffline() { screen("upcoming_screen_offline", loadable(data.upcoming, error: AppErrorOffline.shared)) }

    /// Yesterday's list, refetch failing: the banner, absolute dates ("Sun, Nov 29") and no total.
    func testScreenStale() { screen("upcoming_screen_stale", loadable(data.upcoming, error: AppErrorOffline.shared), today: tomorrow) }

    // MARK: Sheet

    private func sheet(
        _ name: String, _ id: String, list: UpcomingList? = nil, charges: Loadable<NSArray>? = nil, testName: String = #function
    ) throws {
        let categories = backend.categories
        let labels = backend.labelsRepo
        let rows = charges ?? Loadable(value: FakeUpcoming.shared.charges[id] as NSArray?, loading: false, error: nil)
        let s = try XCTUnwrap(UpcomingViewsKt.upcomingSheet(
            list: list ?? data.upcoming, id: id, localToday: data.today, charges: rows,
            categoryName: { categories.nameOf(id: $0) }, labelName: { labels.nameOf(id: $0) }
        ))
        snap(UpcomingSeriesSheet(state: s), named: name, fullScreen: false, testName: testName)
    }

    /// Xcel Energy: a date range, "about $84" and the range note over the last 6 charges.
    func testSheetVaries() throws { try sheet("upcoming_sheet_varies", FakeUpcoming.shared.XCEL) }

    /// Spotify: Next charge "Late" and when it leaves the list.
    func testSheetLate() throws { try sheet("upcoming_sheet_late", FakeUpcoming.shared.SPOTIFY) }

    /// Costco Membership: labeled Recurring by hand, no cadence yet.
    func testSheetUnknown() throws { try sheet("upcoming_sheet_unknown", FakeUpcoming.shared.COSTCO) }

    /// Netflix whose newest charge is still pending: "Charged Nov 1 · pending".
    func testSheetPending() throws {
        let l = data.upcoming
        let items = l.items.map { n in
            n.id != FakeUpcoming.shared.NETFLIX ? n : n.doCopy(
                id: n.id, merchant: n.merchant, status: n.status, section: n.section, onCard: n.onCard, cadence: n.cadence,
                stepDays: n.stepDays, expectedOn: n.expectedOn, earliest: n.earliest, latest: n.latest, dateKind: n.dateKind,
                dropAfter: n.dropAfter, usual: n.usual, amountVaries: n.amountVaries, min: n.min, max: n.max, recentCount: n.recentCount,
                lastChargedOn: n.lastChargedOn, last: n.last, lastPending: true, source: n.source
            )
        }
        let list = l.doCopy(today: l.today, horizonDays: l.horizonDays, items: items, total: l.total, totalApprox: l.totalApprox, dismissed: l.dismissed)
        try sheet("upcoming_sheet_pending", FakeUpcoming.shared.NETFLIX, list: list)
    }

    func testSheetChargesLoading() throws {
        try sheet("upcoming_sheet_charges_loading", FakeUpcoming.shared.NETFLIX, charges: Loadable(value: nil, loading: true, error: nil))
    }

    func testSheetChargesError() throws {
        try sheet("upcoming_sheet_charges_error", FakeUpcoming.shared.NETFLIX, charges: Loadable(value: nil, loading: false, error: AppErrorOffline.shared))
    }
}
