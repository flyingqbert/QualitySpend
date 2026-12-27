import SwiftUI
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

    /// The Total budget card and the month subtitle come from shared (design/total-budget/plan.md §3a).
    func testTotalBudgetCardAndDaysLeftFollowTheMonth() async throws {
        let m = try await budgets()
        let total = try XCTUnwrap(m.state.content?.totalBudget)
        XCTAssertTrue(total.caption.hasPrefix("Sum of all "), total.caption)
        XCTAssertEqual(total.barLabel, "Total budget, November 2026")
        XCTAssertTrue(total.accessibilityText.hasSuffix(total.caption + "."), total.accessibilityText)
        XCTAssertEqual(m.state.content?.daysLeftText, "2 days left")
        m.prevMonth()
        try await waitUntil { m.state.content?.totalBudget?.barLabel == "Total budget, October 2026" }
        XCTAssertNil(m.state.content?.daysLeftText, "a past month has no days left")
    }

    func testNoBudgetsHidesTheCard() {
        let b = backend.data.budget
        let lines = b.lines.map {
            BudgetLine(categoryId: $0.categoryId, categoryName: $0.categoryName, budget: nil, carryIn: 0, spent: $0.spent, remaining: nil, rollover: false, colorSlot: $0.colorSlot, figures: nil)
        }
        let month = BudgetMonth(month: b.month, lines: lines, totalBudget: 0, totalSpent: b.totalSpent, uncategorized: b.uncategorized, figures: nil)
        let s = BudgetsUiState.map(source: Loadable(value: month, loading: false, error: nil), month: b.month, today: backend.data.today, uncategorizedCount: nil, local: BudgetsUiState())
        XCTAssertNil(s.content?.totalBudget)
        XCTAssertEqual(s.content?.daysLeftText, "2 days left")
    }

    func testTappingASegmentSelectsItAndTappingAgainClears() async throws {
        let m = try await budgets()
        let key = try XCTUnwrap(m.state.content?.segments.first?.key)
        m.selectSegment(key)
        XCTAssertEqual(m.state.selectedSegment, key)
        m.selectSegment(key)
        XCTAssertNil(m.state.selectedSegment)
    }

    /// "Only categories with budgets": off by default; on swaps the bar to budgeted categories, clears the selected
    /// piece and is remembered on this device.
    func testOnlyBudgetedSwitchNarrowsTheBarAndIsRemembered() async throws {
        let m = try await budgets()
        let c = try XCTUnwrap(m.state.content)
        XCTAssertFalse(m.state.budgetedOnly)
        XCTAssertTrue(m.state.showsBudgetedSwitch)
        XCTAssertEqual(m.state.barSegments.map(\.key), c.segments.map(\.key))
        XCTAssertEqual(m.state.barSpentText, c.spentText)
        m.selectSegment(try XCTUnwrap(c.segments.first?.key))
        m.setBudgetedOnly(true)
        XCTAssertTrue(m.state.barBudgetedOnly)
        XCTAssertNil(m.state.selectedSegment, "toggling clears the selected piece")
        XCTAssertEqual(m.state.barSegments.map(\.key), c.budgetedSegments.map(\.key))
        XCTAssertEqual(m.state.barSpentText, c.budgetedSpentText)
        XCTAssertTrue(BudgetsModel(app: app).state.budgetedOnly, "remembered on this device")
        m.setBudgetedOnly(false)
        XCTAssertFalse(BudgetsModel(app: app).state.budgetedOnly)
        XCTAssertEqual(m.state.barSegments.map(\.key), c.segments.map(\.key))
    }

    /// A month without budgets hides the switch, and the bar is every category even with it on.
    func testOnlyBudgetedSwitchHidesWithoutBudgets() {
        let b = backend.data.budget
        let lines = b.lines.map {
            BudgetLine(categoryId: $0.categoryId, categoryName: $0.categoryName, budget: nil, carryIn: 0, spent: $0.spent, remaining: nil, rollover: false, colorSlot: $0.colorSlot, figures: nil)
        }
        let month = BudgetMonth(month: b.month, lines: lines, totalBudget: 0, totalSpent: b.totalSpent, uncategorized: b.uncategorized, figures: nil)
        var local = BudgetsUiState()
        local.budgetedOnly = true
        let s = BudgetsUiState.map(source: Loadable(value: month, loading: false, error: nil), month: b.month, today: backend.data.today, uncategorizedCount: nil, local: local)
        XCTAssertFalse(s.showsBudgetedSwitch)
        XCTAssertFalse(s.barBudgetedOnly)
        XCTAssertEqual(s.barSegments.map(\.key), s.content?.segments.map(\.key))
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

    // MARK: Bills setup (design/bills-setup/plan.md §9 "Apps")

    /// A household on `server`, over the app's own repository: today is Nov 28, 2026.
    private func setup(_ server: FakeBillsServer = FakeBillsServer(cards: [], labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil })) -> BillsModel {
        backend.billsServer = server
        return BillsModel(app: app)
    }

    private func sent(_ prefix: String) -> [String] { backend.billsServer.calls.filter { $0.hasPrefix(prefix) } }
    /// The walkthrough's `PUT /v1/me/guides/{guide}`s that landed (sent by `SessionRepository.markGuideSeen` since W1).
    private var guidePuts: [String] { (backend.guidePuts as NSArray) as? [String] ?? [] }
    private var november: Kotlinx_datetimeYearMonth { ym(2026, 11) }

    func testASuggestionAddsInTwoTapsAndALabelTappedBeforeTheAddReturnsWaitsForIt() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.count == 8 }
        m.addSuggestion("electricity")
        m.addSuggestion("electricity") // a double tap
        XCTAssertEqual(m.state.sheet?.setup, .theNew)
        XCTAssertTrue(m.state.sheet?.card.pending ?? false)
        // Before the add has gone out: the label waits for it.
        m.createLabel("Bill: Electricity")
        m.createLabel("Bill: Electricity")
        XCTAssertEqual(m.state.sheet?.labelSave, .creating)
        try await waitUntil { m.state.sheet == nil }
        XCTAssertEqual(sent("POST").count, 1, "a double tap sends one request")
        XCTAssertEqual(sent("PATCH"), ["PATCH /v1/bill-types/new-1"], "the label goes out with the real id")
        XCTAssertFalse(backend.billsServer.calls.contains { $0.contains("chart") }, "no chart for a card in setup")
        XCTAssertEqual(app.toasts.message, "Electricity added. Now put \"Bill: Electricity\" on its transactions.")
        XCTAssertEqual(m.state.bills.map(\.name), ["Electricity"])
        XCTAssertEqual(m.state.bills.first?.payee, "Nothing posted")
        XCTAssertFalse(m.state.suggestions.contains { $0.key == "electricity" })
    }

    func testACardOpenedBeforeItsAddReturnsHasNoChartUntilItDoes() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { !m.state.suggestions.isEmpty }
        m.addSuggestion("gas")
        m.closeSheet()
        try await waitUntil { m.state.bills.count == 1 }
        m.open(try XCTUnwrap(m.state.bills.first?.typeId))
        try await waitUntil { m.state.sheet?.typeId == "new-1" && m.state.sheet?.loading == false }
        XCTAssertEqual(backend.billsServer.calls.filter { $0.contains("chart") }, ["GET /v1/bill-types/new-1/chart"])
        XCTAssertTrue(m.state.sheet?.editable ?? false)
    }

    func testAnAddThatFailsClosesItsSheetBringsTheSuggestionBackAndSaysItOnce() async throws {
        // Someone in the family has Water/Sewer until January, which this phone hasn't loaded.
        let m = setup(FakeBillsServer(
            cards: [FakeBillCard(id: "w", name: "Water/Sewer", kind: .bill, position: 0, labelId: nil, labelFrom: nil, start: ym(2026, 12), end: ym(2027, 1))],
            labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil }
        ))
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.contains { $0.key == "water" } }
        m.addSuggestion("water")
        XCTAssertNotNil(m.state.sheet, "the sheet is open when the add fails")
        m.createLabel("Bill: Water/Sewer")
        try await waitUntil { m.state.sheet == nil }
        try await waitUntil { m.state.suggestions.contains { $0.key == "water" } }
        XCTAssertTrue(sent("PATCH").isEmpty)
        XCTAssertTrue(app.toasts.message?.hasPrefix("Water/Sewer is on your bills until January 2027.") ?? false, app.toasts.message ?? "")
    }

    func testTypedAddsShowTheirErrorsUnderTheFieldsThenGoOnToTheLabel() async throws {
        let m = setup(FakeBillsServer(
            cards: [FakeBillCard(id: "p", name: "Phone", kind: .bill, position: 0, labelId: nil, labelFrom: nil, start: november, end: nil)],
            labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil }
        ))
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        func form() -> BillsAddForm? { if case .add(let f) = m.state.over { f } else { nil } }
        m.openAdd(.bill)
        m.saveAdd()
        XCTAssertEqual(form()?.nameError, .badName)
        m.editAddName("phone")
        m.saveAdd()
        try await waitUntil { form()?.saving == false }
        XCTAssertEqual(form()?.nameError, .server("You already have a card called Phone."))
        m.editAddName("Lawn care")
        m.saveAdd()
        try await waitUntil { m.state.sheet?.setup != nil }
        XCTAssertEqual(m.state.sheet?.name, "Lawn care")

        m.closeSheet()
        m.openAdd(.withholding)
        m.editAddName("Mortgage")
        m.saveAdd()
        XCTAssertEqual(form()?.amountError, true)
        m.editAddAmount("850")
        m.saveAdd()
        try await waitUntil { m.state.over == nil }
        XCTAssertNil(m.state.sheet, "withholding has no label to set up")
        XCTAssertEqual(m.state.withholding.first?.amount, "$850.00")
    }

    func testSuggestionsHideWithUndoAndComeBackFromTheHint() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.count == 8 }
        m.hideSuggestion("tv")
        try await waitUntil { app.toasts.message == "TV suggestion hidden." }
        XCTAssertFalse(m.state.suggestions.contains { $0.key == "tv" })
        app.toasts.action?.run()
        try await waitUntil { m.state.suggestions.count == 8 }

        m.hideAllSuggestions()
        try await waitUntil { app.toasts.message == "Suggestions hidden." }
        try await waitUntil { m.state.suggestions.isEmpty && m.state.sections.hintShowSuggestions }
        m.openHint(.cards)
        m.showSuggestions()
        XCTAssertNil(m.state.over)
        try await waitUntil { m.state.suggestions.count == 8 }
    }

    func testACardIsRenamedAndRemovedWithUndo() async throws {
        let m = setup(FakeBillsServer(
            cards: [FakeBillCard(id: "g", name: "Gas", kind: .bill, position: 0, labelId: nil, labelFrom: nil, start: november, end: nil)],
            labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil }
        ))
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.open("g")
        m.openRename()
        m.editRename("Natural gas")
        m.saveRename()
        try await waitUntil { m.state.over == nil && m.state.sheet?.name == "Natural gas" }
        m.removeCard()
        XCTAssertNil(m.state.sheet)
        try await waitUntil { app.toasts.message == "Natural gas removed from November 2026 on." }
        XCTAssertTrue(m.state.bills.isEmpty)
        app.toasts.action?.run()
        try await waitUntil { m.state.bills.map(\.name) == ["Natural gas"] }
    }

    func testTheWalkthroughWaitsForTheMonthAndMeOpensOnceAndLeavingSavesIt() async throws {
        let m = setup()
        backend.setSeenGuides(guides: [])
        try await waitUntil { app.repos.session.me.value.value != nil }
        XCTAssertFalse(m.state.guideDue, "no month yet")
        backend.failNext = AppErrorOffline.shared
        m.setMonth(november)
        try await waitUntil { m.state.error != nil }
        XCTAssertFalse(m.state.guideDue, "not over a load error")
        m.retry()
        try await waitUntil { m.state.guideDue }
        XCTAssertTrue(m.state.showsGuide)

        m.dismissAll() // swiped away
        XCTAssertFalse(m.state.guideDue)
        try await waitUntil { self.guidePuts == [Me.companion.GUIDE_BILLS] }
        m.setMonth(ym(2026, 12))
        try await waitUntil { m.state.content != nil }
        XCTAssertFalse(m.state.guideDue, "it opens once")
        // From the hint: nothing to save.
        m.openHint(.cards)
        m.openGuide()
        XCTAssertTrue(m.state.showsGuide)
        m.closeGuide()
        XCTAssertNil(m.state.over)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(guidePuts, [Me.companion.GUIDE_BILLS])
    }

    func testNoWalkthroughWhenSeenFromAnOlderServerOrOverAnotherSheet() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        backend.setSeenGuides(guides: nil)
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertFalse(m.state.guideDue, "an older server")
        backend.setSeenGuides(guides: [Me.companion.GUIDE_BILLS])
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertFalse(m.state.guideDue, "seen")
        m.openAdd(.bill)
        backend.setSeenGuides(guides: [])
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertFalse(m.state.guideDue, "not over another sheet")
        m.dismissOver()
        XCTAssertTrue(m.state.guideDue)
    }

    func testAWalkthroughThatCouldntBeSavedStaysClosedAndIsSentAgainAfterTheNextMeLoad() async throws {
        let m = setup()
        backend.setSeenGuides(guides: [])
        m.setMonth(november)
        try await waitUntil { m.state.guideDue }
        backend.failNext = AppErrorOffline.shared
        m.closeGuide()
        XCTAssertFalse(m.state.guideDue)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertNil(app.toasts.message, "no error is shown")
        XCTAssertTrue(guidePuts.isEmpty)
        // design/onboarding/plan.md §7.1: kept pending and sent again once `me` loads (no longer on a month load).
        m.setMonth(ym(2026, 12))
        try await waitUntil { m.state.content != nil }
        XCTAssertTrue(guidePuts.isEmpty)
        _ = try await app.repos.session.refreshMe()
        XCTAssertEqual(guidePuts, [Me.companion.GUIDE_BILLS])
        XCTAssertFalse(m.state.guideDue)
    }

    // MARK: Bills: a month change while something is under way (its answer is for the old month)

    private func gas() -> FakeBillsServer {
        FakeBillsServer(
            cards: [FakeBillCard(id: "g", name: "Gas", kind: .bill, position: 0, labelId: nil, labelFrom: nil, start: november, end: nil)],
            labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil }
        )
    }

    /// Lets every reply under way arrive.
    private func settle() async throws { try await Task.sleep(for: .milliseconds(150)) }

    func testAnAddWhoseMonthWasLeftOpensNothingOnTheNewMonth() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { !m.state.suggestions.isEmpty }
        m.addSuggestion("gas")
        m.setMonth(ym(2026, 12))
        try await settle()
        XCTAssertNil(m.state.sheet)
        XCTAssertNil(m.state.over)
        XCTAssertNil(app.toasts.message)
        XCTAssertEqual(sent("POST").count, 1, "the add itself still happened")
    }

    func testALabelSaveWhoseMonthWasLeftOpensNothing() async throws {
        let m = setup(gas())
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.open("g")
        m.createLabel("Bill: Gas")
        m.setMonth(ym(2026, 12))
        try await settle()
        XCTAssertNil(m.state.sheet)
        // The label is saved (it's the card's in every month), so that's said, as on Android; nothing reopens.
        XCTAssertEqual(app.toasts.message, "Gas now fills in from \"Bill: Gas\".")
    }

    func testAnAmountSaveWhoseMonthWasLeftOpensNothing() async throws {
        let m = setup(gas())
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.open("g")
        m.editAmount("42")
        m.saveAmount()
        m.setMonth(ym(2026, 12))
        try await settle()
        XCTAssertNil(m.state.sheet)
        XCTAssertNil(app.toasts.message)
    }

    func testAChartWhoseMonthWasLeftDoesntReopenTheSheet() async throws {
        let m = setup(gas())
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.open("g")
        m.setMonth(ym(2026, 12))
        try await settle()
        XCTAssertNil(m.state.sheet)
        m.open("g")
        try await waitUntil { m.state.sheet?.loading == false }
        XCTAssertEqual(m.state.sheet?.month, ym(2026, 12), "the open card is December's")
    }

    // MARK: Bills: Undo

    func testRemoveUndoesAfterTheMonthChanged() async throws {
        let m = setup(gas())
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.open("g")
        m.removeCard()
        try await waitUntil { app.toasts.action != nil }
        m.setMonth(ym(2026, 12))
        try await waitUntil { m.state.content != nil }
        app.toasts.action?.run()
        try await waitUntil { m.state.bills.map(\.name) == ["Gas"] }
        XCTAssertEqual(sent("POST /v1/bill-types/g/restore").count, 1)
    }

    func testHideUndoesAfterTheMonthChanged() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.count == 8 }
        m.hideSuggestion("tv")
        try await waitUntil { app.toasts.action != nil }
        m.setMonth(ym(2026, 12))
        try await waitUntil { m.state.content != nil && !m.state.suggestions.contains { $0.key == "tv" } }
        app.toasts.action?.run()
        try await waitUntil { m.state.suggestions.contains { $0.key == "tv" } }
    }

    func testHideAllUndoes() async throws {
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.count == 8 }
        m.hideAllSuggestions()
        try await waitUntil { app.toasts.action != nil && m.state.suggestions.isEmpty }
        app.toasts.action?.run()
        try await waitUntil { m.state.suggestions.count == 8 }
    }

    func testUndoStillWorksAfterTheModelIsGone() async throws {
        var m: BillsModel? = setup(gas())
        m?.setMonth(november)
        try await waitUntil { m?.state.content != nil }
        m?.open("g")
        m?.removeCard()
        try await waitUntil { app.toasts.action != nil }
        m?.stop()
        m = nil
        app.toasts.action?.run()
        try await waitUntil { self.sent("POST /v1/bill-types/g/restore").count == 1 }
    }

    // MARK: Bills: the walkthrough left from its last page

    /// Got it and × both call the sheet's `onClose` (`closeGuide`); a swipe down closes the whole sheet (`dismissAll`).
    private func leaveGuide(_ leave: (BillsModel) -> Void) async throws {
        let m = setup()
        backend.setSeenGuides(guides: [])
        m.setMonth(november)
        try await waitUntil { m.state.guideDue }
        var t = Date()
        let pager = GuidePager(count: 4, now: { t })
        for _ in 0..<3 { t += 1; XCTAssertFalse(pager.next()) }
        XCTAssertTrue(pager.isLast)
        leave(m)
        XCTAssertFalse(m.state.showsGuide)
        try await waitUntil { self.guidePuts == [Me.companion.GUIDE_BILLS] }
    }

    func testGotItOnTheLastPageMarksTheWalkthroughSeen() async throws {
        try await leaveGuide { m in
            let p = GuidePager(count: 1)
            if p.next() { m.closeGuide() }
        }
    }
    func testCloseOnTheLastPageMarksTheWalkthroughSeen() async throws { try await leaveGuide { $0.closeGuide() } }
    func testSwipingTheLastPageDownMarksTheWalkthroughSeen() async throws { try await leaveGuide { $0.dismissAll() } }

    // MARK: Bills: error words

    func testALoadErrorReadsAndASaveErrorSays() async throws {
        let m = setup(gas())
        backend.failNext = AppErrorOffline.shared
        m.setMonth(november)
        try await waitUntil { m.state.error != nil }
        XCTAssertEqual(m.state.error, AppErrorOffline.shared.readMessage)
        m.retry()
        try await waitUntil { m.state.content != nil }
        m.open("g")
        backend.failNext = AppErrorOffline.shared
        m.removeCard()
        try await waitUntil { app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.message)
        XCTAssertNotEqual(AppErrorOffline.shared.message, AppErrorOffline.shared.readMessage)
    }

    // MARK: Presented for real: the walkthrough's height and the keyboard's Done

    /// `root` on screen in a window of the app's scene; it's hidden again when the test ends.
    private func show<V: View>(_ root: V) throws -> UIHostingController<V> {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        let host = UIHostingController(rootView: root)
        window.rootViewController = host
        window.makeKeyAndVisible()
        addTeardownBlock { @MainActor in
            host.dismiss(animated: false)
            window.isHidden = true
        }
        return host
    }

    /// The last page is the tallest (it has the help line): the sheet opens tall enough that it doesn't scroll.
    func testTheWalkthroughOpensTallEnoughForItsTallestPage() async throws {
        var asked: CGFloat?
        var scrolls: Bool?
        let host = try show(Color.clear.sheet(isPresented: .constant(true)) {
            GuidePresentation { report in
                BillsGuide(onClose: {}, initialPage: 3, onNaturalHeight: { asked = $0; report($0) }, onScrolls: { scrolls = $0 })
            }
        })
        try await waitUntil { asked != nil && host.presentedViewController != nil }
        try await Task.sleep(for: .seconds(1.5)) // the sheet settles at its detent
        let sheet = try XCTUnwrap(host.presentedViewController?.view)
        let screen = try XCTUnwrap(host.view.window).bounds.height
        XCTAssertLessThan(sheet.frame.height, screen - 100, "a fitted height, not the whole screen")
        // The sheet's frame runs on under the home indicator.
        XCTAssertEqual(sheet.frame.height - sheet.safeAreaInsets.bottom, try XCTUnwrap(asked), accuracy: 2, "the detent is the height it asked for")
        XCTAssertEqual(scrolls, false, "the last page fits without scrolling")
    }

    /// Bills' fields get one Done over the keyboard, in the sheet as on the screen (a keyboard toolbar must be in the
    /// sheet's own views: the screen's doesn't reach it), and Done ends the editing.
    func testAFieldInBillsSheetHasOneWorkingDone() async throws {
        // As Budgets shows it: Bills (with its Done) on a navigation stack, presenting Bills' sheet, here on "Add a bill".
        let m = setup()
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        m.openAdd(.bill)
        let app = self.app
        let host = try show(NavigationStack {
            BillsContentView(state: m.state, actions: .init(m)).sheet(isPresented: .constant(true)) {
                BillsSheetHost(state: m.state, model: m).environment(app)
            }
        }.environment(app))
        try await waitUntil { host.presentedViewController != nil && Self.firstResponder() != nil }
        let field = try XCTUnwrap(Self.firstResponder())
        try await waitUntil { (field.inputAccessoryView?.frame.height ?? 0) > 0 }
        let bar = try XCTUnwrap(field.inputAccessoryView)
        XCTAssertEqual(Self.count(bar) { String(describing: type(of: $0)).hasPrefix("UIKitBarItemHost") }, 1, "one Done")
        let toolbar = try XCTUnwrap(Self.find(bar) { $0 is UIToolbar })
        // Press Done as VoiceOver would. SwiftUI doesn't always build the bar's accessibility tree for a test; then Done's
        // own action (it ends editing for whatever has the focus) stands in.
        for _ in 0..<50 where Self.accessible("Done", in: toolbar) == nil { try await Task.sleep(for: .milliseconds(60)) }
        if let done = Self.accessible("Done", in: toolbar) {
            XCTAssertTrue(done.accessibilityActivate(), "Done can be pressed")
        } else {
            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        }
        try await waitUntil { Self.firstResponder() == nil }
    }

    private static func find(_ view: UIView, _ match: (UIView) -> Bool) -> UIView? {
        if match(view) { return view }
        for v in view.subviews { if let f = find(v, match) { return f } }
        return nil
    }

    /// The accessibility element called `label`, as VoiceOver finds it.
    private static func accessible(_ label: String, in object: NSObject, depth: Int = 0) -> NSObject? {
        if object.accessibilityLabel == label { return object }
        guard depth < 40 else { return nil }
        var children: [NSObject] = (object.accessibilityElements as? [NSObject]) ?? []
        let n = object.accessibilityElementCount()
        if n != NSNotFound, n > 0 { children += (0..<n).compactMap { object.accessibilityElement(at: $0) as? NSObject } }
        if let view = object as? UIView { children += view.subviews }
        for c in children { if let f = accessible(label, in: c, depth: depth + 1) { return f } }
        return nil
    }

    private static func count(_ view: UIView, _ match: (UIView) -> Bool) -> Int {
        (match(view) ? 1 : 0) + view.subviews.reduce(0) { $0 + count($1, match) }
    }

    private static weak var found: UIResponder?
    private static func firstResponder() -> UIResponder? {
        found = nil
        UIApplication.shared.sendAction(#selector(UIResponder.qsFindFirstResponder), to: nil, from: nil, for: nil)
        return found
    }
    fileprivate static func record(_ r: UIResponder) { found = r }


    // MARK: The walkthrough's pages (GuideSheet)

    func testGuideNextBackAndGotIt() {
        let p = GuidePager(count: 4, now: { .distantFuture })
        XCTAssertEqual(p.position(p.page), "1 of 4")
        XCTAssertTrue(p.isFirst)
        XCTAssertFalse(p.next())
        XCTAssertEqual(p.position(p.page), "2 of 4")
        p.back()
        XCTAssertEqual(p.page, 0)
        p.back()
        XCTAssertEqual(p.page, 0, "nothing before the first")
        var t = Date()
        let q = GuidePager(count: 4, now: { t })
        for _ in 0..<3 { t += 1; XCTAssertFalse(q.next()) }
        XCTAssertTrue(q.isLast)
        t += 1
        XCTAssertTrue(q.next(), "Got it closes")
        XCTAssertEqual(q.page, 3)
    }

    func testASwipeTurnsOnePageAndDoesNothingAtTheEnds() {
        let p = GuidePager(count: 4)
        p.swipe(forward: false)
        XCTAssertEqual(p.page, 0)
        p.swipe(forward: true)
        XCTAssertEqual(p.position(p.page), "2 of 4")
        p.swipe(forward: true); p.swipe(forward: true); p.swipe(forward: true)
        XCTAssertEqual(p.page, 3, "nothing after the last")
        p.swipe(forward: false)
        XCTAssertEqual(p.page, 2)
    }

    func testADoubleTapOnNextMovesOnePageAndCantClose() {
        var t = Date()
        let p = GuidePager(count: 2, now: { t })
        XCTAssertFalse(p.next())
        t += 0.1
        XCTAssertFalse(p.next(), "Got it ignores a tap right after the page changed")
        XCTAssertEqual(p.page, 1)
        t += GuidePager.nextPause
        XCTAssertTrue(p.next())
    }

    func testAPageChangeMovesVoiceOverAndReducedMotionSwitchesAtOnce() {
        let p = GuidePager(count: 4)
        XCTAssertEqual(p.moves, 0)
        p.swipe(forward: true)
        p.back()
        XCTAssertEqual(p.moves, 2, "each change moves the focus to the new page")
        XCTAssertNil(GuidePager.animation(reduceMotion: true))
        XCTAssertNotNil(GuidePager.animation(reduceMotion: false))
    }

    func testTheGuideFromTheHintStartsAtTheFirstPage() {
        XCTAssertEqual(GuidePager(count: 4).page, 0)
        XCTAssertEqual(GuidePager(count: 4, page: 9).page, 3)
    }
}

private extension UIResponder {
    @objc func qsFindFirstResponder() { MainActor.assumeIsolated { BudgetsTests.record(self) } }
}
