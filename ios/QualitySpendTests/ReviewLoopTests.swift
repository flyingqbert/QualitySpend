import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I2: the review loop against FakeBackend (optimistic writes, rollback on `failNext`, auto-advance, split).
@MainActor
final class ReviewLoopTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        try await app.repos.transactions.refreshReviewQueue()
        _ = try await app.repos.categories.refresh()
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private var queue: [QsTransaction] { app.repos.transactions.reviewQueue.value.items }

    private func detail(_ id: String) async throws -> TransactionDetailModel {
        let m = TransactionDetailModel(app: app, id: id)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.merchant != "" }
        return m
    }

    // MARK: Detail

    func testTappingACategoryFilesItWithoutReviewing() async throws {
        let kids = FakeQualitySpendData.companion.CAT_KIDS
        let first = try XCTUnwrap(queue.first { $0.categoryId != kids })
        let m = try await detail(first.id)
        m.pickCategory(kids)
        try await waitUntil { self.app.toasts.message?.contains("filed under Kids & school") == true }
        XCTAssertEqual(m.currentId, first.id, "a pick stays on this item")
        let now = try XCTUnwrap(queue.first { $0.id == first.id })
        XCTAssertEqual(now.categoryId, kids)
        XCTAssertTrue(now.needsReview)
        XCTAssertEqual(app.toasts.action?.label, "Undo")
    }

    func testAFailedPickRollsBack() async throws {
        let kids = FakeQualitySpendData.companion.CAT_KIDS
        let first = try XCTUnwrap(queue.first { $0.categoryId != kids })
        let before = first.categoryId
        let m = try await detail(first.id)
        backend.failNext = AppErrorOffline.shared
        m.pickCategory(kids)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(queue.first { $0.id == first.id }?.categoryId, before)
        XCTAssertNil(app.toasts.action, "no Undo on a failure")
    }

    func testMarkReviewedAdvancesToTheNextOne() async throws {
        let (first, second) = (queue[0], queue[1])
        let m = try await detail(first.id)
        let count = queue.count
        m.markReviewed()
        XCTAssertEqual(m.currentId, second.id, "advances at once, before the server answers")
        try await waitUntil { self.app.toasts.message == "\(first.merchant) marked reviewed." }
        XCTAssertEqual(queue.count, count - 1)
        XCTAssertFalse(m.finished)
    }

    func testAFailedMarkReviewedReopensTheItem() async throws {
        let first = queue[0]
        let m = try await detail(first.id)
        let count = queue.count
        backend.failNext = AppErrorOffline.shared
        m.markReviewed()
        try await waitUntil { m.currentId == first.id && self.app.toasts.message != nil }
        XCTAssertEqual(queue.count, count, "rolled back into the queue")
    }

    func testUndoAfterMarkReviewedPutsItBack() async throws {
        let first = queue[0]
        let m = try await detail(first.id)
        m.markReviewed()
        try await waitUntil { self.app.toasts.action != nil }
        app.toasts.action?.run()
        try await waitUntil { m.currentId == first.id && self.queue.contains { $0.id == first.id } }
    }

    // MARK: Transactions list

    func testNeedsReviewViewListsOnlyTheQueue() async throws {
        let m = TransactionsModel(app: app, needsReview: true)
        runs.append(Task { await m.run() })
        try await waitUntil { !m.state.loading && !m.state.groups.isEmpty }
        let ids = m.state.groups.flatMap { $0.rows.map(\.id) }
        XCTAssertEqual(Set(ids), Set(queue.map(\.id)))
    }

    func testSwipeMarkReviewedRollsBackOnFailure() async throws {
        let m = TransactionsModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { !m.state.loading }
        let first = queue[0]
        let count = queue.count
        backend.failNext = AppErrorOffline.shared
        m.markReviewed(first.id)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(queue.count, count)
    }

    // MARK: Split

    func testSplitBalancesAndSaves() async throws {
        let t = try XCTUnwrap(queue.first { !$0.isSplit && $0.amount >= 1000 })
        let m = SplitModel(app: app, id: t.id)
        runs.append(Task { await m.run() })
        try await waitUntil { m.lines.count == 2 }
        m.pickerFor = 0; m.pick(FakeQualitySpendData.companion.CAT_GROCERIES)
        m.pickerFor = 1; m.pick(FakeQualitySpendData.companion.CAT_HOUSEHOLD)
        m.editAmount(0, "5.00")
        XCTAssertEqual(m.lines[1].amountText, SplitText.shared.plain(cents: t.amount - 500), "the other line takes the rest")
        XCTAssertTrue(m.canSave)
        m.save()
        try await waitUntil { m.done }
        try await waitUntil { self.queue.first { $0.id == t.id }?.isSplit == true }
    }

    func testSplitNeedsACategoryOnEveryLine() async throws {
        let t = try XCTUnwrap(queue.first { !$0.isSplit })
        let m = SplitModel(app: app, id: t.id)
        runs.append(Task { await m.run() })
        try await waitUntil { m.lines.count == 2 }
        m.lines[0].categoryId = nil
        m.lines[1].categoryId = nil
        m.save()
        XCTAssertEqual(m.error, "Choose a category for every line.")
        XCTAssertFalse(m.saving)
    }
}

@MainActor
func waitUntil(timeout: TimeInterval = 10, _ condition: @MainActor () -> Bool, file: StaticString = #filePath, line: UInt = #line) async throws {
    let end = Date().addingTimeInterval(timeout)
    while !condition() {
        if Date() > end { XCTFail("timed out", file: file, line: line); return }
        try await Task.sleep(for: .milliseconds(20))
    }
}

func ym(_ year: Int32, _ month: Int32) -> Kotlinx_datetimeYearMonth { Kotlinx_datetimeYearMonth(year: year, month: month) }

/// I3: Overview against FakeBackend (sample November 2026, a re-auth bank).
@MainActor
final class OverviewTests: XCTestCase {
    private var app: AppContainer!
    private var model: OverviewModel!
    private var run: Task<Void, Never>?

    override func setUp() async throws {
        app = AppContainer.fake()
        model = OverviewModel(app: app)
        let m = model!
        run = Task { await m.run() }
        try await waitUntil { m.state.summary != nil }
    }

    override func tearDown() async throws { run?.cancel() }

    func testMapsTheMonthFromSharedDisplay() {
        let s = model.state
        XCTAssertEqual(s.monthLabel, "Nov 2026")
        XCTAssertEqual(s.summary?.monthName, "November")
        XCTAssertEqual(s.topCategories.count, 4)
        XCTAssertEqual(s.spentLink?.opensReview, true)
        XCTAssertFalse(s.reauth.isEmpty, "the sample re-auth bank is pinned first")
        XCTAssertEqual(s.connections.first?.state, .needsReauth)
    }

    func testReviewLinkOpensTransactionsNeedsReviewForTheMonth() throws {
        model.openSpentLink()
        XCTAssertEqual(app.router.tab, .transactions)
        let r = try XCTUnwrap(app.router.transactionsRequest)
        XCTAssertEqual(r.view, .needsReview)
        XCTAssertEqual(r.month.map { Formatters.shared.monthShort(ym: $0) }, "Nov 2026")
    }

    func testCategoryRowOpensItsMonthOnOverview() throws {
        let id = try XCTUnwrap(model.state.topCategories.first?.categoryId)
        model.openCategory(id)
        XCTAssertEqual(model.destination, .category(id: id, month: try XCTUnwrap(model.state.month)))
        XCTAssertNil(app.router.transactionsRequest)
        XCTAssertEqual(app.router.tab, .overview)
    }

    func testBanksSummaryOpenIsRememberedOnThisDevice() {
        XCTAssertFalse(model.state.banksExpanded)
        model.toggleBanks()
        XCTAssertTrue(model.state.banksExpanded)
        XCTAssertTrue(app.prefs.banksExpanded("overview"))
        XCTAssertTrue(OverviewModel(app: app).state.banksExpanded)
    }

    func testGraphPickIsRememberedOnThisDeviceAndNoGraphKeepsTheGear() throws {
        XCTAssertEqual(model.state.spendingGraph, .total)
        XCTAssertNotNil(model.state.spendingChart)
        model.openGraphPicker()
        XCTAssertTrue(model.state.graphPickerOpen)
        model.pickGraph(SpendingGraph.none)
        XCTAssertFalse(model.state.graphPickerOpen)
        XCTAssertEqual(model.state.spendingGraph, SpendingGraph.none)
        XCTAssertNotNil(model.state.spendingChart, "the gear stays, so a graph can come back")
        XCTAssertEqual(OverviewModel(app: app).state.spendingGraph, SpendingGraph.none)
        let october = try XCTUnwrap(model.state.monthOptions.first { $0.title == "October 2026" })
        model.pickMonth(october.month)
        XCTAssertNil(model.state.spendingChart, "nothing spent: nothing to draw")
    }

    func testSeeAllBudgetsOpensSpendingOnTheMonthShownWithNothingPushed() throws {
        app.prefs.budgetsView = "bills"
        app.router.budgetsPath.append(BudgetsDestination.manageCategories)
        model.pickMonth(ym(2026, 10))
        model.openBudgets()
        XCTAssertEqual(app.router.tab, .budgets)
        XCTAssertTrue(app.router.budgetsPath.isEmpty)
        let r = try XCTUnwrap(app.router.budgetsRequest)
        XCTAssertEqual(r.view, .spending)
        XCTAssertEqual(r.month, ym(2026, 10))
        // "All goals" still opens Saving, on whatever month Budgets shows.
        model.openSaving()
        XCTAssertEqual(app.router.budgetsRequest?.view, .saving)
        XCTAssertNil(app.router.budgetsRequest?.month)
    }

    func testAMonthOnYearInReviewComesBackToOverviewOnIt() async throws {
        model.pickMonth(ym(2025, 12))
        model.openYear()
        XCTAssertEqual(model.destination, .yearInReview(2025))
        model.showMonth(ym(2025, 4))
        XCTAssertNil(model.destination)
        XCTAssertEqual(model.state.monthTitle, "April 2025")
        try await waitUntil { self.model.state.summary?.monthName == "April" }
    }

    func testPickingAMonthLoadsIt() async throws {
        let october = try XCTUnwrap(model.state.monthOptions.first { $0.title == "October 2026" })
        model.pickMonth(october.month)
        XCTAssertEqual(model.state.monthLabel, "Oct 2026")
        XCTAssertNil(model.state.spentLink.flatMap { $0.opensReview ? nil : $0 }, "past months never offer Recent")
    }

    func testRecentSheetGroupsTheLastDays() async throws {
        model.openRecent()
        let m = model!
        try await waitUntil { m.state.recent?.loading == false }
        XCTAssertFalse(m.state.recent?.days.isEmpty ?? true)
        m.closeRecent()
        XCTAssertNil(m.state.recent)
    }

    func testPullToSyncShowsTheResult() async {
        await model.sync()
        XCTAssertFalse(model.state.syncing)
        XCTAssertNotNil(app.toasts.message)
    }
}
