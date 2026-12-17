import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I4: Budgets, Edit budgets and Bills against FakeBackend (sample November 2026).
@MainActor
final class BudgetsTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func budgets() async throws -> BudgetsModel {
        let m = BudgetsModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.content != nil }
        return m
    }

    private func bills() async throws -> BillsModel {
        let m = BillsModel(app: app)
        m.setMonth(app.repos.clock.currentMonth())
        try await waitUntil { m.state.content != nil }
        return m
    }

    // MARK: Budgets

    func testMapsTheMonthFromSharedDisplay() async throws {
        let m = try await budgets()
        XCTAssertEqual(m.state.monthTitle, "November 2026")
        XCTAssertFalse(m.state.content?.rows.isEmpty ?? true)
        XCTAssertFalse(m.state.content?.segments.isEmpty ?? true)
    }

    func testMonthSwitcherStepsBack() async throws {
        let m = try await budgets()
        m.prevMonth()
        XCTAssertEqual(m.state.monthTitle, "October 2026")
        XCTAssertTrue(m.state.canGoNext)
    }

    func testTappingASegmentSelectsItAndTappingAgainClears() async throws {
        let m = try await budgets()
        let key = try XCTUnwrap(m.state.content?.segments.first?.key)
        m.selectSegment(key)
        XCTAssertEqual(m.state.selectedSegment, key)
        m.selectSegment(key)
        XCTAssertNil(m.state.selectedSegment)
    }

    func testTheViewIsRememberedOnThisDevice() async throws {
        let m = try await budgets()
        m.show(.bills)
        XCTAssertEqual(BudgetsModel(app: app).state.view, .bills)
    }

    func testCategoryRowPushesItsMonthAndStaysOnBudgets() async throws {
        let m = try await budgets()
        m.prevMonth()
        app.router.tab = .budgets
        var pushed: [BudgetsDestination] = []
        BudgetsActions(m, open: { pushed.append($0) }).openCategory("cat-x")
        XCTAssertEqual(pushed, [.category(id: "cat-x", month: ym(2026, 10))])
        XCTAssertEqual(app.router.tab, .budgets)
        XCTAssertNil(app.router.transactionsRequest)
        XCTAssertEqual(m.state.monthTitle, "October 2026", "back shows the same month")
    }

    func testARequestWinsOverTheSideAndMonthShownLast() async throws {
        let m = try await budgets()
        m.show(.bills)
        m.open(BudgetsRequest(view: .spending, month: ym(2026, 9)))
        XCTAssertEqual(m.state.view, .spending)
        XCTAssertEqual(m.state.monthTitle, "September 2026")
        // "All goals" has no month: the side changes, the month stays.
        m.open(BudgetsRequest(view: .saving))
        XCTAssertEqual(m.state.view, .saving)
        XCTAssertEqual(m.state.monthTitle, "September 2026")
    }

    // MARK: Edit budgets

    private func edit() async throws -> BudgetEditModel {
        _ = try await app.repos.categories.refresh()
        let m = BudgetEditModel(app: app, month: app.repos.clock.currentMonth())
        await m.load()
        return m
    }

    func testABadAmountShowsTheRowErrorAndSavesNothing() async throws {
        let m = try await edit()
        let row = try XCTUnwrap(m.rows.first)
        m.setAmount(row.id, "abc")
        m.save()
        XCTAssertTrue(m.rows.first?.error ?? false)
        XCTAssertFalse(m.done)
    }

    func testSavingABudgetUpdatesTheCategory() async throws {
        let m = try await edit()
        let row = try XCTUnwrap(m.rows.first)
        m.setAmount(row.id, "321")
        m.setRollover(row.id, !row.rollover)
        m.save()
        try await waitUntil { m.done }
        let saved = try XCTUnwrap((app.repos.categories.categories.value.value as? [QsCategory])?.first { $0.id == row.id })
        XCTAssertEqual(saved.rollover, !row.rollover)
        XCTAssertEqual(app.toasts.message, "Budgets saved.")
    }

    func testAFailedSaveStaysOnTheScreen() async throws {
        let m = try await edit()
        let row = try XCTUnwrap(m.rows.first)
        m.setAmount(row.id, "321")
        backend.failNext = AppErrorOffline.shared
        m.save()
        try await waitUntil { !m.saving }
        XCTAssertFalse(m.done)
    }

    // MARK: Bills

    func testBillsMapsTheMonth() async throws {
        let m = try await bills()
        let c = try XCTUnwrap(m.state.content)
        XCTAssertFalse(c.bills.isEmpty)
        XCTAssertFalse(m.state.lockable, "this month has no lock")
    }

    func testOpeningACardLoadsItsChart() async throws {
        let m = try await bills()
        let id = try XCTUnwrap(m.state.content?.bills.first?.typeId)
        m.open(id)
        try await waitUntil { m.state.sheet?.loading == false }
        let s = try XCTUnwrap(m.state.sheet)
        XCTAssertEqual(s.points.count, 12)
        XCTAssertEqual(s.selected, 11)
        XCTAssertNotNil(s.caption)
        m.selectBar(3)
        XCTAssertEqual(m.state.sheet?.selected, 3)
    }

    func testABadAmountShowsTheSheetError() async throws {
        let m = try await bills()
        let card = try XCTUnwrap(m.state.content?.withholding.first)
        m.open(card.typeId)
        m.editAmount("-5")
        m.saveAmount()
        XCTAssertEqual(m.state.sheet?.amountError, true)
    }

    func testSavingWithholdingClosesTheSheet() async throws {
        let m = try await bills()
        let card = try XCTUnwrap(m.state.content?.withholding.first)
        m.open(card.typeId)
        m.editAmount("123.45")
        m.saveAmount()
        try await waitUntil { m.state.sheet == nil }
        try await waitUntil { m.state.content?.withholding.first?.amount == "$123.45" }
    }

    func testBalanceBeforeRejectsTextAndSavesAnAmount() async throws {
        let m = try await bills()
        m.editBalance("lots")
        m.saveBalance()
        XCTAssertTrue(m.state.balanceError)
        m.editBalance("5000")
        m.saveBalance()
        try await waitUntil { m.state.content?.balanceBefore == "$5,000.00" }
        XCTAssertNotNil(m.state.content?.left)
    }

    func testComingBackToBudgetsShowsWhatChangedMeanwhile() async throws {
        let m = try await bills()
        m.stop()
        let other = try await bills()
        other.editBalance("5000")
        other.saveBalance()
        try await waitUntil { other.state.content?.balanceBefore == "$5,000.00" }
        XCTAssertNotEqual(m.state.content?.balanceBefore, "$5,000.00")

        m.resume()
        try await waitUntil { m.state.content?.balanceBefore == "$5,000.00" }
        // And it keeps watching.
        other.editBalance("6000")
        other.saveBalance()
        try await waitUntil { m.state.content?.balanceBefore == "$6,000.00" }
    }

    func testPastMonthsAreLockedUntilTappedOpen() async throws {
        let m = BillsModel(app: app)
        m.setMonth(MonthSteps.shared.previous(month: app.repos.clock.currentMonth()))
        try await waitUntil { m.state.content != nil }
        XCTAssertTrue(m.state.lockable)
        XCTAssertTrue(m.state.locked)
        m.toggleLock()
        XCTAssertFalse(m.state.locked)
    }
}
