import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Bills' Edit and Done, and the page going to a card that was just added (design/bills-setup/edit-mode.md §4, §6). Today
/// is Nov 28, 2026 unless a test moves it.
@MainActor
final class BillsEditModeTests: XCTestCase {
    private var app: AppContainer!
    private var line: Line!
    private var windows: [UIWindow] = []

    override func setUp() async throws {
        app = AppContainer.fake()
        line = Line()
    }

    override func tearDown() async throws {
        line.release()
        for w in windows {
            w.rootViewController?.dismiss(animated: false)
            w.isHidden = true
        }
        windows = []
    }

    // MARK: Fixtures

    private let september = ym(2026, 9)
    private let october = ym(2026, 10)
    private let november = ym(2026, 11)
    private let december = ym(2026, 12)

    private func card(_ id: String, _ name: String, _ kind: BillKind = .bill, start: Kotlinx_datetimeYearMonth? = ym(2026, 9),
                      end: Kotlinx_datetimeYearMonth? = nil, label: String? = nil) -> FakeBillCard {
        FakeBillCard(id: id, name: name, kind: kind, position: 0, labelId: label, labelFrom: nil, start: start, end: end)
    }
    private var phone: FakeBillCard { card("p", "Phone") }
    private var mortgage: FakeBillCard { card("m", "Mortgage", .withholding) }
    /// Someone in the family has Water/Sewer in December, which refuses it here once the server answers.
    private var waterTaken: FakeBillCard { card("w", "Water/Sewer", start: ym(2026, 12), end: ym(2027, 1)) }

    private func model(_ cards: [FakeBillCard] = [], labels: [QsLabel] = [], entries: [FakeBillEntry] = [], hidden: Set<String> = []) -> BillsModel {
        let server = FakeBillsServer(cards: cards, labels: labels, entries: entries, sums: [], balances: [:], hidden: hidden, date: nil, chartExtras: { @Sendable _, _ in nil })
        return model(on: server)
    }

    private func model(on server: FakeBillsServer) -> BillsModel {
        let line = self.line!
        return BillsModel(app: app, bills: FakeBillsRepository(failNext: { @Sendable in line.next() }, server: server, clock: line), clock: line)
    }

    private func loaded(_ cards: [FakeBillCard] = [], hidden: Set<String> = [], month: Kotlinx_datetimeYearMonth? = nil) async throws -> BillsModel {
        let m = model(cards, hidden: hidden)
        m.setMonth(month ?? november)
        try await waitUntil { m.state.content != nil }
        try await settle()
        return m
    }

    /// Lets every reply under way arrive.
    private func settle() async throws { try await Task.sleep(for: .milliseconds(150)) }

    private func fill(_ m: BillsModel, _ kind: BillKind, _ name: String) {
        m.openAdd(kind)
        m.editAddName(name)
        if kind == .withholding { m.editAddAmount("850") }
    }

    private func isAdd(_ m: BillsModel) -> Bool { if case .add = m.state.over { true } else { false } }

    // MARK: Edit and Done

    func testEditAndDoneTurnOneSectionOnAndOff() async throws {
        let m = try await loaded([phone, mortgage])
        XCTAssertEqual(m.bills.button, .edit)
        XCTAssertEqual(m.withholding.button, .edit)
        XCTAssertFalse(m.bills.tools || m.withholding.tools)
        m.toggleEditing(.bill)
        XCTAssertEqual(m.withholding.button, .edit)
        m.toggleEditing(.withholding)
        XCTAssertEqual(m.bills.button, .done)
        XCTAssertEqual(m.withholding.button, .done)
        XCTAssertTrue(m.bills.suggestions)
        // Sheets don't end it.
        m.open("p")
        m.closeSheet()
        m.toggleEditing(.bill)
        XCTAssertEqual(m.bills.button, .edit)
        XCTAssertEqual(m.withholding.button, .done)
    }

    func testChangingMonthLeavingBillsAndLockingEndEditingAndUnlockingDoesntStartIt() async throws {
        let m = try await loaded([phone, mortgage])
        func edit() { m.toggleEditing(.bill); m.toggleEditing(.withholding) }
        func buttons() -> [BillsEditButton?] { [m.bills.button, m.withholding.button] }
        edit()
        m.setMonth(november)
        XCTAssertEqual(buttons(), [.done, .done], "the same month changes nothing")
        m.setMonth(december)
        try await waitUntil { m.state.content != nil }
        XCTAssertEqual(buttons(), [.edit, .edit])
        edit()
        m.leftBills()
        XCTAssertEqual(buttons(), [.edit, .edit])
        edit()
        m.stop()
        m.resume()
        XCTAssertEqual(buttons(), [.edit, .edit], "another tab")

        m.setMonth(october)
        try await waitUntil { m.state.content != nil }
        XCTAssertEqual(buttons(), [nil, nil])
        m.toggleLock()
        XCTAssertEqual(buttons(), [.edit, .edit])
        edit()
        XCTAssertEqual(buttons(), [.done, .done])
        m.toggleLock()
        XCTAssertEqual(buttons(), [nil, nil])
        XCTAssertFalse(m.bills.tools || m.withholding.tools)
        m.toggleLock()
        XCTAssertEqual(buttons(), [.edit, .edit])
    }

    func testAFailedFirstLoadShowsNoSectionsAndAFailedRefreshKeepsTheCardsAndTheMode() async throws {
        let m = model([phone])
        line.fail()
        m.setMonth(november)
        try await waitUntil { m.state.error != nil }
        XCTAssertFalse(m.bills.tools || m.withholding.shown || m.bills.empty != nil || m.bills.button != nil)
        m.retry()
        try await waitUntil { m.state.content != nil }
        m.toggleEditing(.bill)
        line.fail()
        m.retry()
        try await waitUntil { self.line.failed }
        try await settle()
        XCTAssertNil(m.state.error)
        XCTAssertEqual(m.state.bills.map(\.name), ["Phone"])
        XCTAssertEqual(m.bills.button, .done)
    }

    // MARK: Adding

    func testTheFirstSuggestionsToolsStayFromTheTapToTheSavedCardAlsoWhenItFails() async throws {
        let m = try await loaded([waterTaken])
        let states = Recorder(m)
        line.hold()
        m.addSuggestion("water")
        try await waitUntil { m.state.bills.first?.typeId.hasPrefix("pending-") == true }
        XCTAssertEqual(m.bills.button, .done)
        line.release()
        try await waitUntil { m.state.bills.isEmpty && m.state.suggestions.contains { $0.key == "water" } }
        XCTAssertNil(m.bills.button)
        m.addSuggestion("gas")
        try await waitUntil { m.state.bills.first?.typeId == "new-1" }
        try await settle()
        XCTAssertEqual(m.bills.button, .done)
        XCTAssertGreaterThan(states.all.count, 4)
        XCTAssertTrue(states.all.allSatisfy { $0.sections.bills.suggestions }, "the tools never go away")
        // Done, then the last card removed: they show by themselves, and Undo brings the card back as it was.
        m.closeSheet()
        m.toggleEditing(.bill)
        m.open("new-1")
        m.removeCard()
        try await waitUntil { m.state.bills.isEmpty && self.app.toasts.action != nil }
        XCTAssertTrue(m.bills.suggestions && m.bills.button == nil)
        app.toasts.action?.run()
        try await waitUntil { !m.state.bills.isEmpty }
        XCTAssertEqual(m.bills.button, .edit)
    }

    func testWithCardsASuggestionThatFailsLeavesTheSectionOpen() async throws {
        let m = try await loaded([phone, waterTaken])
        m.toggleEditing(.bill)
        m.addSuggestion("water")
        try await waitUntil { self.app.toasts.message != nil }
        try await waitUntil { m.state.bills.map(\.name) == ["Phone"] }
        XCTAssertEqual(m.bills.button, .done)
        XCTAssertTrue(m.bills.suggestions && m.state.suggestions.contains { $0.key == "water" })
    }

    func testATypedAddTurnsEditingOnAtSaveNotBeforeAndKeepsItOnWhenItFails() async throws {
        for kind in [BillKind.bill, .withholding] {
            for hasCards in [false, true] {
                let m = try await loaded(hasCards ? [phone, mortgage] : [])
                func button() -> BillsEditButton? { kind == .bill ? m.bills.button : m.withholding.button }
                func other() -> BillsEditButton? { kind == .bill ? m.withholding.button : m.bills.button }
                let closed: BillsEditButton? = hasCards ? .edit : nil
                m.openAdd(kind)
                m.saveAdd() // nothing typed
                XCTAssertEqual(button(), closed)
                m.dismissOver()
                fill(m, kind, "Lawn care")
                XCTAssertEqual(button(), closed)
                let states = Recorder(m)
                line.fail()
                m.saveAdd()
                try await waitUntil { if case .add(let f) = m.state.over { !f.saving } else { false } }
                XCTAssertEqual(button(), hasCards ? .done : nil)
                XCTAssertEqual(other(), closed)
                m.saveAdd()
                try await waitUntil { !self.isAdd(m) }
                try await settle()
                XCTAssertEqual(button(), .done)
                XCTAssertEqual(other(), closed)
                // From Save on, never cards without the tools.
                let after = states.all.drop { if case .add(let f) = $0.over { !f.saving } else { true } }
                XCTAssertFalse(after.isEmpty)
                XCTAssertTrue(after.allSatisfy { kind == .bill ? $0.sections.bills.tools || $0.sections.bills.empty != nil : $0.sections.withholding.tools })
            }
        }
    }

    func testAnswersThatComeAfterAMonthChangeDontStartEditingThere() async throws {
        let m = try await loaded([phone], month: december)
        // A suggestion's add, a typed add and Hide all, each answered in December.
        let acts: [() -> Void] = [
            { m.addSuggestion("gas") },
            { self.fill(m, .bill, "Lawn care"); m.saveAdd() },
            { m.hideAllSuggestions() },
        ]
        for act in acts {
            m.setMonth(november)
            try await settle()
            m.toggleEditing(.bill)
            line.hold()
            act()
            try await settle()
            m.setMonth(december)
            line.release()
            try await settle()
            XCTAssertEqual(m.bills.button, .edit)
            XCTAssertNil(m.state.revealCard)
            XCTAssertNil(m.state.sheet)
        }
        // Its Undo there brings them back without starting to edit.
        try await waitUntil { self.app.toasts.action != nil }
        app.toasts.action?.run()
        try await waitUntil { m.state.suggestions.contains { $0.key == "tv" } }
        XCTAssertEqual(m.bills.button, .edit)
    }

    func testLockingAMonthWithACardPendingLeavesOnlyTheCard() async throws {
        let m = try await loaded()
        line.hold()
        m.addSuggestion("gas")
        try await waitUntil { !m.state.bills.isEmpty }
        m.closeSheet()
        line.day = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 1) // the month ends meanwhile
        m.toggleLock()
        XCTAssertEqual(m.bills.button, .done)
        m.toggleLock()
        XCTAssertTrue(m.state.locked)
        XCTAssertTrue(m.bills.button == nil && !m.bills.tools && m.bills.empty == nil)
        line.release()
        try await waitUntil { m.state.bills.first?.typeId == "new-1" }
        XCTAssertTrue(m.bills.button == nil && !m.bills.tools)
    }

    // MARK: Hiding

    func testUndoOfAHideStartsEditingAgainAlsoAfterLeavingTheMonthAndComingBack() async throws {
        let m = try await loaded([phone])
        m.toggleEditing(.bill)
        m.hideSuggestion("tv")
        try await waitUntil { self.app.toasts.action != nil }
        m.toggleEditing(.bill)
        app.toasts.action?.run()
        XCTAssertEqual(m.bills.button, .done)
        try await waitUntil { m.state.suggestions.contains { $0.key == "tv" } }

        app.toasts.dismiss()
        m.hideAllSuggestions()
        try await waitUntil { m.bills.showSuggestions && self.app.toasts.action != nil }
        let undo = try XCTUnwrap(app.toasts.action?.run)
        m.setMonth(december)
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        XCTAssertEqual(m.bills.button, .edit)
        undo()
        XCTAssertEqual(m.bills.button, .done)
        try await waitUntil { m.bills.suggestions && m.state.suggestions.contains { $0.key == "tv" } }
    }

    func testShowSuggestionsStartsEditingFromTheHintTooAndStaysOpenWhenItFails() async throws {
        let m = try await loaded([phone], hidden: FakeBillsServer.companion.SUGGESTION_KEYS)
        m.openHint(.cards)
        line.fail()
        m.showSuggestions()
        XCTAssertEqual(m.bills.button, .done)
        try await waitUntil { self.app.toasts.message != nil }
        try await waitUntil { m.state.focus == nil }
        XCTAssertTrue(m.bills.showSuggestions)
        m.showSuggestions()
        try await waitUntil { m.bills.suggestions }
        XCTAssertEqual(m.state.focus, .suggested)
        m.focusMoved()
        XCTAssertNil(m.state.focus)
    }

    // MARK: The new card

    func testClosingTheSheetAnAddOpenedShowsItsCardOnce() async throws {
        let m = model(labels: [QsLabel(id: "l", name: "Utilities")])
        m.setMonth(november)
        try await waitUntil { !m.state.suggestions.isEmpty }
        func reveals() -> String? {
            let key = m.state.revealCard
            if let key { m.cardRevealed(key) }
            XCTAssertNil(m.state.revealCard)
            return key
        }
        func saved(_ id: String) async throws { try await waitUntil { m.state.bills.contains { $0.typeId == id } && m.state.sheet?.typeId == id } }
        // "Not now".
        m.addSuggestion("gas")
        try await saved("new-1")
        XCTAssertNil(m.state.revealCard)
        m.closeSheet()
        XCTAssertEqual(reveals(), m.state.cardKey("new-1"))
        // A label.
        m.addSuggestion("tv")
        m.pickLabel("l")
        try await waitUntil { m.state.sheet == nil }
        XCTAssertEqual(reveals(), m.state.cardKey("new-2"))
        // Typed: the bill's setup sheet, swiped away, and withholding's form.
        fill(m, .bill, "Lawn care"); m.saveAdd()
        try await saved("new-3")
        XCTAssertNil(m.state.revealCard)
        m.dismissAll()
        XCTAssertEqual(reveals(), "new-3")
        fill(m, .withholding, "Mortgage"); m.saveAdd()
        try await waitUntil { m.state.over == nil }
        XCTAssertEqual(reveals(), "new-4")

        // Its sheet later, Rename, Remove and Undo don't.
        m.open("new-3")
        m.openRename()
        m.editRename("Lawn")
        m.saveRename()
        try await waitUntil { m.state.over == nil }
        m.closeSheet()
        XCTAssertNil(m.state.revealCard)
        m.open("new-3")
        app.toasts.dismiss()
        m.removeCard()
        try await waitUntil { self.app.toasts.action != nil }
        app.toasts.action?.run()
        try await waitUntil { m.state.bills.contains { $0.typeId == "new-3" } }
        XCTAssertNil(m.state.revealCard)
        // Nor a month change that closes the sheet, or leaving before the card was shown.
        m.addSuggestion("water")
        m.setMonth(december)
        try await settle()
        XCTAssertNil(m.state.revealCard)
        m.setMonth(november)
        try await settle()
        m.addSuggestion("trash")
        m.closeSheet()
        XCTAssertNotNil(m.state.revealCard)
        m.leftBills()
        XCTAssertNil(m.state.revealCard)
    }

    func testAnOldImportAddedAgainShowsItsCardWhenItsOwnSheetCloses() async throws {
        let m = model(
            [card("g", "Gas", start: nil, label: "l")], labels: [QsLabel(id: "l", name: "Bill: Gas")],
            entries: [FakeBillEntry(typeId: "g", month: ym(2026, 3), cents: 4000, payee: nil, typed: false, paid: false)]
        )
        m.setMonth(november)
        try await waitUntil { m.state.suggestions.contains { $0.key == "gas" } }
        m.addSuggestion("gas")
        try await waitUntil { m.state.sheet?.typeId == "g" }
        XCTAssertNil(m.state.sheet?.setup)
        m.closeSheet()
        let key = try XCTUnwrap(m.state.revealCard)
        XCTAssertEqual(key, m.state.cardKey("g"))
        m.cardRevealed(key)
        m.open("g")
        m.closeSheet()
        XCTAssertNil(m.state.revealCard)
    }

    func testAPendingCardKeepsItsPlaceWhenItsSavedAndOneThatFailsHandsOverToItsSuggestion() async throws {
        let m = try await loaded([waterTaken])
        let states = Recorder(m)
        line.hold()
        m.addSuggestion("gas")
        try await waitUntil { !m.state.bills.isEmpty }
        m.closeSheet()
        let key = try XCTUnwrap(m.state.revealCard)
        XCTAssertEqual(key, m.state.bills.first?.typeId)
        // Saved before the page scrolled: the same request, for the same place, at every step.
        line.release()
        try await waitUntil { m.state.bills.first?.typeId == "new-1" }
        try await settle()
        XCTAssertEqual(m.state.revealCard, key)
        XCTAssertTrue(states.all.allSatisfy { s in s.bills.allSatisfy { s.cardKey($0.typeId) == key } })
        m.cardRevealed(key)
        XCTAssertNil(m.state.revealCard)

        // Saved after it: nothing to show again.
        line.hold()
        m.addSuggestion("tv")
        try await waitUntil { m.state.bills.count == 2 }
        m.closeSheet()
        m.cardRevealed(try XCTUnwrap(m.state.revealCard))
        line.release()
        try await waitUntil { m.state.bills.contains { $0.typeId == "new-2" } }
        try await settle()
        XCTAssertNil(m.state.revealCard)

        // Fails after its sheet closed.
        line.hold()
        m.addSuggestion("water")
        try await waitUntil { m.state.bills.count == 3 }
        m.closeSheet()
        XCTAssertNotNil(m.state.revealCard)
        line.release()
        try await waitUntil { m.state.focus == .suggestion("water") }
        XCTAssertNil(m.state.revealCard)
        m.focusMoved()
        // Before: nothing.
        m.addSuggestion("water")
        try await waitUntil { m.state.sheet == nil }
        XCTAssertNil(m.state.revealCard)
        XCTAssertNil(m.state.focus)
    }

    /// Only the card its own add saved takes a pending card's place, not another with its name.
    func testACardWithAPendingOnesNameKeepsItsOwnPlace() async throws {
        func add(_ m: BillsModel) async throws {
            line.holdNext()
            m.addSuggestion("gas")
            try await waitUntil { m.state.bills.first?.typeId.hasPrefix("pending-") == true }
            m.closeSheet()
        }
        // A withholding item typed here, answered first.
        var m = try await loaded()
        try await add(m)
        fill(m, .withholding, "Gas")
        m.saveAdd()
        try await waitUntil { m.state.withholding.first?.typeId == "new-1" }
        XCTAssertEqual(m.state.cardKey("new-1"), "new-1")
        line.release()
        try await settle()
        XCTAssertEqual(m.state.cardKey("new-1"), "new-1")

        // A bill someone in the family adds meanwhile, which comes with a refetch.
        let server = FakeBillsServer(cards: [], labels: [], entries: [], sums: [], balances: [:], hidden: [], date: nil, chartExtras: { @Sendable _, _ in nil })
        m = model(on: server)
        m.setMonth(november)
        try await waitUntil { m.state.content != nil }
        try await settle()
        try await add(m)
        let family = FakeBillsRepository(failNext: { @Sendable in nil }, server: server, clock: line)
        _ = try await family.add(card: family.doNewCard(month: november, kind: .bill, name: "Gas", amount: nil, suggestionKey: nil))
        m.retry()
        try await waitUntil { m.state.bills.first?.typeId == "new-1" }
        XCTAssertEqual(m.state.cardKey("new-1"), "new-1")
        line.release()
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(m.state.bills.map(\.typeId), ["new-1"])
        XCTAssertEqual(m.state.cardKey("new-1"), "new-1")
    }

    // MARK: Balance before

    func testABalanceSavedLateLeavesWhatWasTypedSinceHereOrInAnotherMonth() async throws {
        let m = try await loaded([phone])
        func save(_ text: String) async throws {
            line.hold()
            m.editBalance(text)
            m.saveBalance()
            try await settle()
        }
        try await save("100")
        m.editBalance("1005")
        line.release()
        try await waitUntil { m.state.content?.balanceBefore == "$100.00" }
        try await settle()
        XCTAssertEqual(m.state.balanceText, "1005")
        try await save("200")
        m.setMonth(december)
        m.editBalance("200")
        line.release()
        try await settle()
        try await settle()
        XCTAssertEqual(m.state.balanceText, "200")
        XCTAssertNil(m.state.content?.balanceBefore)
        // Nothing typed since: the saved balance shows.
        m.saveBalance()
        try await waitUntil { m.state.content?.balanceBefore == "$200.00" }
        try await settle()
        m.editBalance("7")
        m.setMonth(november)
        try await waitUntil { m.state.content?.balanceBefore == "$200.00" }
        XCTAssertEqual(m.state.balanceText, "200")
    }

    // MARK: On screen: the page and VoiceOver's names

    /// Budgets on Bills as the app shows it: over the tab bar, with Bills' sheet and the app's messages.
    private struct Page: View {
        let app: AppContainer
        let model: BillsModel
        var large = false

        var body: some View {
            var budgets = BudgetsUiState()
            budgets.view = .bills
            budgets.monthTitle = "November 2026"
            budgets.loading = false
            return TabView {
                BudgetsContentView(state: budgets, actions: .init(), bills: { AnyView(BillsContentView(state: model.state, actions: .init(model), scroll: $0)) })
                    .sheet(isPresented: Binding(get: { model.state.sheetOpen }, set: { if !$0 { model.dismissAll() } }), onDismiss: model.sheetClosed) {
                        BillsSheetHost(state: model.state, model: model)
                    }
                    .tabItem { Text("Budgets") }
            }
            .qsToasts(app.toasts, bottomInset: 52)
            .environment(app)
            .environment(\.dynamicTypeSize, large ? .accessibility1 : .large)
        }
    }

    private func show(_ root: some View) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: root)
        window.makeKeyAndVisible()
        windows.append(window)
        return window
    }

    private func page(_ m: BillsModel, large: Bool = false) async throws -> UIScrollView {
        let window = try show(Page(app: app, model: m, large: large))
        var scroll: UIScrollView?
        try await waitUntil {
            scroll = Self.all(window).compactMap { $0 as? UIScrollView }.max { $0.contentSize.height < $1.contentSize.height }
            return (scroll?.contentSize.height ?? 0) > 700
        }
        try await settle()
        return try XCTUnwrap(scroll)
    }

    private static func all(_ v: UIView) -> [UIView] { [v] + v.subviews.flatMap(all) }

    /// The accessibility element whose label starts with `label`, as VoiceOver finds it.
    private func element(_ label: String, in object: NSObject, depth: Int = 0) -> NSObject? {
        if object.accessibilityLabel?.hasPrefix(label) == true { return object }
        guard depth < 60 else { return nil }
        var children: [NSObject] = (object.accessibilityElements as? [NSObject]) ?? []
        let n = object.accessibilityElementCount()
        if n != NSNotFound, n > 0 { children += (0..<n).compactMap { object.accessibilityElement(at: $0) as? NSObject } }
        if let view = object as? UIView { children += view.subviews }
        for c in children { if let f = element(label, in: c, depth: depth + 1) { return f } }
        return nil
    }

    private let eleven = (1...11).map { FakeBillCard(id: "b\($0)", name: "Bill \($0)", kind: .bill, position: Int32($0), labelId: nil, labelFrom: nil, start: ym(2026, 9), end: nil) }

    /// Where a card ends and where the part of the page nothing covers does, in the window.
    private func bottom(_ name: String, _ scroll: UIScrollView) async throws -> CGFloat {
        // SwiftUI builds the page's accessibility tree a moment after it's first asked for.
        let window = try XCTUnwrap(scroll.window)
        for _ in 0..<50 where element("\(name), ", in: window) == nil { try await Task.sleep(for: .milliseconds(60)) }
        return try XCTUnwrap(element("\(name), ", in: window), "\(name) is on the page").accessibilityFrame.maxY
    }
    private func free(_ scroll: UIScrollView) -> CGFloat {
        scroll.convert(scroll.bounds, to: nil).maxY - scroll.adjustedContentInset.bottom - app.toasts.height
    }

    private func revealed(_ m: BillsModel) async throws {
        try await waitUntil { m.state.revealCard == nil && !m.state.sheetUp }
        try await Task.sleep(for: .milliseconds(700))
    }

    func testThePageScrollsToAnOffScreenCardOnceClearOfTheTabBarAndTheMessage() async throws {
        for large in [false, true] {
            let m = try await loaded(eleven)
            m.toggleEditing(.bill)
            let scroll = try await page(m, large: large)
            let top = scroll.contentOffset.y
            m.addSuggestion("gas")
            try await waitUntil { m.state.sheet?.card.pending == false && self.windows.last?.rootViewController?.presentedViewController != nil }
            try await Task.sleep(for: .milliseconds(600))
            XCTAssertEqual(scroll.contentOffset.y, top, "not while the sheet is open")
            m.createLabel("Bill: Gas")
            try await waitUntil { m.state.sheet == nil }
            XCTAssertNotNil(m.state.revealCard)
            XCTAssertEqual(scroll.contentOffset.y, top, "not while it closes")
            try await revealed(m)
            XCTAssertNotNil(app.toasts.message)
            XCTAssertGreaterThan(app.toasts.height, 40)
            XCTAssertGreaterThan(scroll.contentOffset.y, top)
            let gas = try await bottom("Gas", scroll)
            let message = try XCTUnwrap(element(try XCTUnwrap(app.toasts.message), in: XCTUnwrap(scroll.window)))
            XCTAssertLessThan(gas, message.accessibilityFrame.minY)
            XCTAssertLessThanOrEqual(gas, free(scroll) + 1)
            XCTAssertGreaterThan(gas, free(scroll) - 40, "no further than it takes")
            // Once: the page stays where the person puts it.
            scroll.setContentOffset(CGPoint(x: 0, y: top), animated: false)
            m.open("b1")
            try await Task.sleep(for: .milliseconds(800))
            m.closeSheet()
            try await revealed(m)
            XCTAssertEqual(scroll.contentOffset.y, top)
            // Gone for good: it would show the next message too.
            windows.last?.isHidden = true
            windows.last?.rootViewController = nil
            app.toasts.dismiss()
        }
    }

    func testACardInViewDoesntMoveThePage() async throws {
        let m = try await loaded(hidden: FakeBillsServer.companion.SUGGESTION_KEYS)
        let scroll = try await page(m)
        let top = scroll.contentOffset.y
        fill(m, .bill, "Lawn care")
        m.saveAdd()
        try await waitUntil { m.state.sheet?.setup != nil }
        m.closeSheet()
        try await revealed(m)
        XCTAssertEqual(scroll.contentOffset.y, top)
        let card = try await bottom("Lawn care", scroll)
        XCTAssertLessThanOrEqual(card, free(scroll))
    }

    /// Nothing is presented, so nothing says it closed: the page doesn't wait for that.
    func testASheetClosedInTheSameMomentItOpenedDoesntHoldUpThePage() async throws {
        let m = try await loaded(eleven)
        m.toggleEditing(.bill)
        let scroll = try await page(m)
        let top = scroll.contentOffset.y
        m.addSuggestion("gas")
        m.closeSheet()
        XCTAssertFalse(m.state.sheetUp)
        let start = Date()
        try await waitUntil { m.state.revealCard == nil }
        XCTAssertLessThan(Date().timeIntervalSince(start), 1.4)
        XCTAssertNil(windows.last?.rootViewController?.presentedViewController)
        try await revealed(m)
        XCTAssertGreaterThan(scroll.contentOffset.y, top)
        // A sheet that's up is still waited for.
        m.open("b1")
        try await waitUntil { m.state.sheetUp }
        m.closeSheet()
        XCTAssertTrue(m.state.sheetUp)
        try await waitUntil { !m.state.sheetUp }
    }

    /// Past the limit a key changes nothing else, and the cursor stays where it was.
    func testNewLabelStopsAtItsLimitInsideTheEdit() async throws {
        let m = try await loaded([phone])
        m.open("p")
        m.openNewLabel()
        let window = try show(Page(app: app, model: m))
        var field: UITextField?
        try await waitUntil {
            field = window.rootViewController?.presentedViewController.flatMap { Self.all($0.view).compactMap { $0 as? UITextField }.first }
            return field != nil
        }
        let f = try XCTUnwrap(field)
        func text() -> String? { if case .newLabel(let t, _) = m.state.over { t } else { nil } }
        XCTAssertEqual(f.text, "Bill: Phone")
        XCTAssertEqual(f.autocapitalizationType, .words)
        f.becomeFirstResponder()
        f.selectAll(nil)
        // No pause between keys: each lands on the last.
        for c in "Phone" { f.insertText(String(c)) }
        XCTAssertEqual(text(), "Phone")
        f.selectedTextRange = f.textRange(from: f.beginningOfDocument, to: f.beginningOfDocument)
        f.insertText("A")
        f.insertText("B")
        XCTAssertEqual(text(), "ABPhone")
        f.selectedTextRange = f.textRange(from: f.endOfDocument, to: f.endOfDocument)
        for _ in 0..<40 { f.insertText("x") }
        XCTAssertEqual(text(), "ABPhone" + String(repeating: "x", count: 33))
        XCTAssertEqual(f.text, text())
        f.deleteBackward()
        f.insertText("y")
        XCTAssertEqual(text(), "ABPhone" + String(repeating: "x", count: 32) + "y")
    }

    func testWithholdingsCardIsScrolledToWhenItsFormCloses() async throws {
        let m = try await loaded(eleven + [mortgage])
        m.toggleEditing(.bill)
        m.toggleEditing(.withholding)
        let scroll = try await page(m)
        fill(m, .withholding, "Savings")
        try await waitUntil { self.windows.last?.rootViewController?.presentedViewController != nil }
        try await Task.sleep(for: .milliseconds(600))
        m.saveAdd()
        try await waitUntil { m.state.over == nil }
        try await revealed(m)
        let savings = try await bottom("Savings", scroll)
        XCTAssertLessThanOrEqual(savings, free(scroll) + 1)
        XCTAssertGreaterThan(savings, 200)
    }

    func testAPendingCardSavedBeforeOrAfterTheScrollIsShownOnceAndAFailedOneDoesntMoveThePage() async throws {
        let m = try await loaded(eleven + [waterTaken])
        m.toggleEditing(.bill)
        let scroll = try await page(m)
        let top = scroll.contentOffset.y
        func addAndClose(_ key: String) async throws {
            line.hold()
            m.addSuggestion(key)
            try await waitUntil { m.state.bills.contains { $0.typeId.hasPrefix("pending-") } }
            try await Task.sleep(for: .milliseconds(600))
            m.closeSheet()
        }
        // Before.
        try await addAndClose("gas")
        line.release()
        try await waitUntil { m.state.bills.contains { $0.typeId == "new-1" } }
        try await revealed(m)
        XCTAssertGreaterThan(scroll.contentOffset.y, top)
        let gas = try await bottom("Gas", scroll)
        XCTAssertLessThanOrEqual(gas, free(scroll) + 1)
        // After.
        scroll.setContentOffset(CGPoint(x: 0, y: top), animated: false)
        try await addAndClose("tv")
        try await revealed(m)
        let shown = scroll.contentOffset.y
        XCTAssertGreaterThan(shown, top)
        line.release()
        try await waitUntil { m.state.bills.contains { $0.typeId == "new-2" } }
        try await Task.sleep(for: .milliseconds(700))
        XCTAssertEqual(scroll.contentOffset.y, shown, accuracy: 1)
        // One that fails after the scroll.
        try await addAndClose("water")
        try await revealed(m)
        let before = scroll.contentOffset.y
        line.release()
        try await waitUntil { !m.state.bills.contains { $0.name == "Water/Sewer" } }
        try await waitUntil { m.state.focus == nil }
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertLessThanOrEqual(scroll.contentOffset.y, before + 1)
    }

    func testTheButtonSaysWhatItDoesAndTheHeaderStaysPut() async throws {
        let m = try await loaded([phone, mortgage])
        let window = try show(Page(app: app, model: m))
        try await waitUntil { self.element("Edit bills", in: window) != nil }
        try await Task.sleep(for: .milliseconds(500))
        let edit = try XCTUnwrap(element("Edit bills", in: window)).accessibilityFrame
        XCTAssertNotNil(element("Edit withholding", in: window))
        XCTAssertGreaterThanOrEqual(edit.height, 48)
        XCTAssertGreaterThanOrEqual(edit.width, 48)
        XCTAssertTrue(try XCTUnwrap(element("Edit bills", in: window)).accessibilityActivate())
        try await waitUntil { self.element("Done editing bills", in: window) != nil }
        try await settle()
        try await settle()
        XCTAssertEqual(try XCTUnwrap(element("Done editing bills", in: window)).accessibilityFrame.maxX, edit.maxX, accuracy: 0.5)
        XCTAssertEqual(try XCTUnwrap(element("Done editing bills", in: window)).accessibilityFrame.minY, edit.minY, accuracy: 0.5)
        XCTAssertNotNil(element("Edit withholding", in: window))
        XCTAssertNotNil(element("Tap a card to rename or remove it.", in: window))
    }

    /// The real route: Saving, and another tab, end editing.
    func testLeavingBillsEndsEditing() async throws {
        let window = try show(MainTabs().environment(app))
        try await Task.sleep(for: .milliseconds(500))
        app.router.openBudgets(.bills, month: nil)
        func edit() async throws {
            try await waitUntil { self.element("Edit bills", in: window) != nil }
            XCTAssertTrue(try XCTUnwrap(element("Edit bills", in: window)).accessibilityActivate())
            try await waitUntil { self.element("Done editing bills", in: window) != nil }
        }
        try await edit()
        app.router.openBudgets(.saving, month: nil)
        try await waitUntil { self.element("Done editing bills", in: window) == nil }
        app.router.openBudgets(.bills, month: nil)
        try await edit()
        app.router.tab = .overview
        try await Task.sleep(for: .milliseconds(500))
        app.router.tab = .budgets
        try await waitUntil { self.element("Edit bills", in: window) != nil }
    }
}

private extension BillsModel {
    var bills: BillCardsSection { state.sections.bills }
    var withholding: WithholdingSection { state.sections.withholding }
}

/// The server's end of the line: holds calls, fails the next one, and has the date.
private final class Line: AppClock, @unchecked Sendable {
    private let lock = NSCondition()
    private var held = false
    private var holdsNext = false
    private var parked = false
    private var failNext = false
    private var today_ = Kotlinx_datetimeLocalDate(year: 2026, month: 11, day: 28)

    var day: Kotlinx_datetimeLocalDate {
        get { lock.withLock { today_ } }
        set { lock.withLock { today_ = newValue } }
    }
    var failed: Bool { lock.withLock { !failNext } }

    func hold() { lock.withLock { held = true } }
    func release() { lock.withLock { held = false; holdsNext = false; parked = false; lock.broadcast() } }
    /// Only the next call waits.
    func holdNext() { lock.withLock { holdsNext = true } }
    /// The next call gets an error from the server.
    func fail() { lock.withLock { failNext = true } }

    /// Asked before each call, off the main thread.
    func next() -> AppError? {
        lock.lock()
        defer { lock.unlock() }
        if !Thread.isMainThread {
            if holdsNext {
                holdsNext = false
                parked = true
                while parked { lock.wait() }
            }
            while held { lock.wait() }
        }
        guard failNext else { return nil }
        failNext = false
        return AppErrorServer(code: "server", message: "No.")
    }

    func now() -> KotlinInstant { KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_795_888_800_000) }
    func today() -> Kotlinx_datetimeLocalDate { day }
    func currentMonth() -> Kotlinx_datetimeYearMonth { ym(day.year, day.month.ordinal + 1) }
}

/// Every state the model has had from now on.
@MainActor
private final class Recorder {
    private(set) var all: [BillsUiState] = []
    private let model: BillsModel

    init(_ model: BillsModel) {
        self.model = model
        watch()
    }

    /// `onChange` runs just before each change, on the main actor: the state is still the old one.
    private func watch() {
        withObservationTracking { _ = model.state } onChange: { [weak self] in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.all.append(self.model.state)
                self.watch()
            }
        }
    }
}
