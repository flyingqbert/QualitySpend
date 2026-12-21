import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

// Bills setup (design/bills-setup/plan.md §9): the same households as Android's BillsSnapshotTest, on Sun, Dec 20, 2026.

private let december = Kotlinx_datetimeYearMonth(year: 2026, month: 12)
private let november = Kotlinx_datetimeYearMonth(year: 2026, month: 11)
private let plainLabels = [QsLabel(id: "car", name: "Car"), QsLabel(id: "kids", name: "Kids"), QsLabel(id: "utilities", name: "Utilities")]

private func clock(_ millis: Int64, _ day: Kotlinx_datetimeLocalDate) -> AppClock {
    FakeAppClock(instant: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: millis), date: day)
}
private let dec20 = clock(1_797_789_600_000, Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 20))
private let nov28 = clock(1_795_888_800_000, Kotlinx_datetimeLocalDate(year: 2026, month: 11, day: 28))

private func server(
    _ cards: [FakeBillCard] = [], _ labels: [QsLabel] = [], entries: [FakeBillEntry] = [], sums: [FakeLabeledSum] = [], hidden: Set<String> = []
) -> FakeBillsServer {
    FakeBillsServer(cards: cards, labels: labels, entries: entries, sums: sums, balances: [:], hidden: hidden, date: nil, chartExtras: { @Sendable _, _ in nil })
}

private func bill(_ id: String, _ position: Int32, label: String? = nil, labelFrom: Kotlinx_datetimeYearMonth? = nil,
                  start: Kotlinx_datetimeYearMonth? = december, end: Kotlinx_datetimeYearMonth? = nil) -> FakeBillCard {
    FakeBillCard(id: id, name: id, kind: .bill, position: position, labelId: label, labelFrom: labelFrom, start: start, end: end)
}

/// Cards, suggestions and charts as the server (the fake one, which follows its rules) sends them.
@MainActor
private struct Household {
    let repo: BillsRepository
    let labels: [QsLabel]
    let clock: AppClock

    init(_ server: FakeBillsServer, _ labels: [QsLabel], clock: AppClock = dec20) {
        repo = FakeBillsRepository(failNext: { @Sendable in nil }, server: server, clock: clock)
        self.labels = labels
        self.clock = clock
    }

    func month(_ m: Kotlinx_datetimeYearMonth) async throws -> BillMonth {
        let r = try await repo.refresh(month: m)
        guard case .ok(let ok) = onEnum(of: r), let month = ok.value as? BillMonth else { throw XCTSkip("no month") }
        return month
    }

    func state(_ m: Kotlinx_datetimeYearMonth = december, local: BillsLocal = BillsLocal()) async throws -> BillsUiState {
        let month = try await month(m)
        return billsUiState(source: Loadable(value: month, loading: false, error: nil), labels: labels, local: local, month: m, today: clock.today(), me: nil)
    }

    /// `m` with a card's sheet open: its chart, or (with `setup`) as it opens right after Add.
    func sheet(_ card: String, _ m: Kotlinx_datetimeYearMonth = december, setup: BillAddResult? = nil, over: BillsOver? = nil,
               saving: LabelSave? = nil, selected: Int? = nil) async throws -> BillsUiState {
        let cards = try await month(m).cards
        let c = try XCTUnwrap(cards.first { $0.name == card })
        var s = BillSheetState(card: c, month: m, setup: setup, loading: setup == nil, labelSave: saving)
        if setup == nil {
            let r = try await repo.history(typeId: c.typeId, month: m)
            guard case .ok(let ok) = onEnum(of: r), let h = ok.value as? BillHistory else { throw XCTSkip("no chart") }
            s = s.with(history: h)
            if let selected { s.selected = selected }
        }
        return try await state(m, local: BillsLocal(sheet: s, over: over))
    }
}

@MainActor private func firstVisit() -> Household { Household(server(), plainLabels) }

/// Phone's transaction has posted, Electricity has a label but nothing has posted, and Gas has no label.
@MainActor private func someAdded() -> Household {
    let labels = plainLabels + [QsLabel(id: "l-phone", name: "Bill: Phone"), QsLabel(id: "l-electricity", name: "Bill: Electricity")]
    return Household(
        server([bill("Phone", 0, label: "l-phone"), bill("Electricity", 1, label: "l-electricity"), bill("Gas", 2)], labels,
               sums: [FakeLabeledSum(labelId: "l-phone", month: december, cents: 15500, payee: "AT&T")]),
        labels
    )
}

/// The sample November, as a household imported it.
@MainActor private func imported(_ clock: AppClock = nov28) -> Household {
    let labels = FakeBills.shared.november.cards.compactMap { c in c.labelId.map { QsLabel(id: $0, name: c.labelName ?? "") } } + [QsLabel(id: "label-kids", name: "Kids")]
    return Household(FakeBills.shared.sample(), labels, clock: clock)
}

/// Dish held the label until January, then Cable until December, then TV.
@MainActor private func oldCards() -> Household {
    let labels = [QsLabel(id: "l-cable", name: "Bill: Cable"), QsLabel(id: "l-phone", name: "Bill: Phone"), QsLabel(id: "kids", name: "Kids")]
    let months = (1...11).map { Kotlinx_datetimeYearMonth(year: 2026, month: Int32($0)) }
    let sums = [FakeLabeledSum(labelId: "l-cable", month: Kotlinx_datetimeYearMonth(year: 2025, month: 12), cents: 8000, payee: "Dish Co")]
        + months.enumerated().map { i, m in FakeLabeledSum(labelId: "l-cable", month: m, cents: i < 5 ? 8500 : 8900, payee: "Metro Media") }
        + [FakeLabeledSum(labelId: "l-cable", month: december, cents: 7300, payee: "StreamBox")]
    return Household(
        server([
            bill("Dish", 0, label: "l-cable", start: nil, end: Kotlinx_datetimeYearMonth(year: 2026, month: 1)),
            bill("Cable", 1, label: "l-cable", labelFrom: Kotlinx_datetimeYearMonth(year: 2026, month: 1), start: nil, end: december),
            bill("TV", 2, label: "l-cable", labelFrom: december),
            bill("Phone", 3, label: "l-phone"),
        ], labels, sums: sums),
        labels
    )
}

/// Cable was removed and TV has just been added, without a label yet.
@MainActor private func oldLabel() -> Household {
    let labels = [QsLabel(id: "l-cable", name: "Bill: Cable"), QsLabel(id: "l-phone", name: "Bill: Phone"), QsLabel(id: "kids", name: "Kids")]
    return Household(server([bill("Cable", 0, label: "l-cable", start: nil, end: december), bill("TV", 1), bill("Phone", 2, label: "l-phone")], labels), labels)
}

/// Budgets › Bills: the cards and suggestions, adding, a card's sheet, the hints and the walkthrough.
@MainActor
final class BillsSnapshotTests: XCTestCase {
    private func content(_ name: String, _ state: BillsUiState, file: StaticString = #filePath, testName: String = #function, line: UInt = #line) {
        snap(BillsContentView(state: state, actions: .init()).padding(QsSpacing.l), named: name, fullScreen: false, file: file, testName: testName, line: line)
    }

    private func sheet(_ name: String, _ state: BillsUiState, file: StaticString = #filePath, testName: String = #function, line: UInt = #line) {
        snap(BillsSheets(state: state), named: name, fullScreen: false, file: file, testName: testName, line: line)
    }

    // MARK: The screen

    func testFirstVisit() async throws {
        let s = try await firstVisit().state()
        var b = BudgetsUiState()
        b.view = .bills
        b.monthTitle = "December 2026"
        b.loading = false
        snap(BudgetsContentView(state: b, actions: .init(), bills: { _ in AnyView(BillsContentView(state: s, actions: .init())) }), named: "bills_first_visit")
    }
    func testFirstVisitWhole() async throws { content("bills_first_visit_whole", try await firstVisit().state()) }
    func testSomeAdded() async throws { content("bills_some_added", try await someAdded().state()) }
    func testImportedWhole() async throws { content("bills_whole", try await imported().state(november)) }

    private func editing(_ m: Kotlinx_datetimeYearMonth, _ kind: BillKind) -> BillsLocal {
        BillsLocal(editing: BillsEditing(month: m, sections: [kind]))
    }

    /// Tools between the header and the cards.
    func testEditing() async throws { content("bills_editing", try await someAdded().state(local: editing(december, .bill))) }
    func testEditingWithholding() async throws {
        content("bills_editing_withholding", try await imported().state(november, local: editing(november, .withholding)))
    }
    /// Every suggestion hidden: Show suggestions, also right after Hide all.
    func testEditingAllHidden() async throws {
        let h = Household(server([bill("Phone", 0), bill("Gas", 1)], plainLabels, hidden: FakeBillsServer.companion.SUGGESTION_KEYS), plainLabels)
        content("bills_editing_all_hidden", try await h.state(local: editing(december, .bill)))
    }
    /// 360pt wide, with long totals beside both words.
    func testEditingSmallPhone() async throws {
        func typed(_ id: String, _ cents: Int64) -> FakeBillEntry { FakeBillEntry(typeId: id, month: december, cents: cents, payee: nil, typed: true, paid: false) }
        let house = FakeBillCard(id: "House", name: "House", kind: .withholding, position: 2, labelId: nil, labelFrom: nil, start: december, end: nil)
        let h = Household(
            server([bill("Mortgage", 0), bill("Electricity", 1), house], plainLabels, entries: [typed("Mortgage", 1_234_567), typed("House", 1_098_765)]),
            plainLabels
        )
        let s = try await h.state(local: editing(december, .bill))
        snap(BillsContentView(state: s, actions: .init()).padding(QsSpacing.l).frame(width: 360), named: "bills_editing_small", fullScreen: false)
    }

    func testNineAndSuggestions() async throws {
        let names = ["Phone", "Electricity", "Gas", "HOA", "Lawn care", "Gym", "Streaming", "Storage unit", "Daycare"]
        let h = Household(
            server(names.enumerated().map { bill($1, Int32($0)) }, plainLabels, entries: [FakeBillEntry(typeId: "HOA", month: december, cents: 9500, payee: nil, typed: true, paid: false)]),
            plainLabels
        )
        content("bills_nine_and_suggestions", try await h.state())
    }

    /// Nothing added and every suggestion hidden: "Show suggestions" brings them back.
    func testAllHidden() async throws {
        content("bills_all_hidden", try await Household(server(hidden: FakeBillsServer.companion.SUGGESTION_KEYS), plainLabels).state())
    }

    func testLocked() async throws { content("bills_locked", try await imported(dec20).state(november)) }
    func testPastEmpty() async throws { content("bills_past_empty", try await firstVisit().state(Kotlinx_datetimeYearMonth(year: 2026, month: 10))) }

    // MARK: Right after Add

    func testSetup() async throws {
        let h = Household(server([bill("Electricity", 0)], plainLabels), plainLabels)
        sheet("bills_setup", try await h.sheet("Electricity", setup: .theNew))
    }

    func testSetupSaving() async throws {
        let h = Household(server([bill("Electricity", 0)], plainLabels), plainLabels)
        sheet("bills_setup_saving", try await h.sheet("Electricity", setup: .theNew, saving: .creating))
    }

    /// "Bill: Electricity" exists and is free; "Bill: Phone" is in use.
    func testSetupUse() async throws {
        let labels = plainLabels + [QsLabel(id: "l-phone", name: "Bill: Phone"), QsLabel(id: "l-electricity", name: "Bill: Electricity")]
        let h = Household(server([bill("Phone", 0, label: "l-phone"), bill("Electricity", 1)], labels), labels)
        sheet("bills_setup_use", try await h.sheet("Electricity", setup: .back))
    }

    func testSetupOldLabel() async throws { sheet("bills_setup_old_label", try await oldLabel().sheet("TV", setup: .theNew)) }

    // MARK: Typed adds, rename, labels

    func testAddBillError() async throws {
        var form = BillsAddForm(kind: .bill, month: december)
        form.name = "Phone"
        form.nameError = .server("You already have a card called Phone.")
        sheet("bills_add_error", try await someAdded().state(local: BillsLocal(over: .add(form))))
    }

    func testAddWithholding() async throws {
        var form = BillsAddForm(kind: .withholding, month: december)
        form.name = "Mortgage"
        form.amount = "850"
        sheet("bills_add_withholding", try await someAdded().state(local: BillsLocal(over: .add(form))))
    }

    func testAddWithholdingErrors() async throws {
        var form = BillsAddForm(kind: .withholding, month: december)
        form.nameError = .badName
        form.amountError = true
        sheet("bills_add_withholding_errors", try await someAdded().state(local: BillsLocal(over: .add(form))))
    }

    func testRename() async throws {
        sheet("bills_rename", try await someAdded().sheet("Gas", over: .rename(BillsRenameForm(typeId: "Gas", cardName: "Gas", text: "Natural gas"))))
    }

    func testLabelPicker() async throws { sheet("bills_label_picker", try await someAdded().sheet("Electricity", over: .labelPicker)) }

    // MARK: A card's sheet

    /// Phone: the payee change from Verizon to AT&T is marked; with Name, Label and Remove.
    func testSheet() async throws { sheet("bills_sheet", try await imported().sheet("Phone", november)) }
    /// Withholding: the amount for this month (carries to the next), Name but no label.
    func testWithholdingSheet() async throws { sheet("bills_withholding_sheet", try await imported().sheet("Mortgage holdout", november)) }
    /// A locked month: just the chart, the name and the label.
    func testLockedSheet() async throws { sheet("bills_sheet_locked", try await imported(dec20).sheet("Phone", november)) }
    func testNoAmounts() async throws { sheet("bills_sheet_no_amounts", try await someAdded().sheet("Gas")) }
    /// TV's chart goes on from Cable's; November, the last month before TV, is picked.
    func testChartFromOldCard() async throws { sheet("bills_chart_old_card", try await oldCards().sheet("TV", selected: 10)) }
    /// Cable, opened from November: Dish before it, TV after it. A removed card has no Name, Label or Remove.
    func testChartInChain() async throws { sheet("bills_chart_chain", try await oldCards().sheet("Cable", november)) }

    // MARK: Hints and the walkthrough

    func testHintCards() async throws {
        let h = Household(server(hidden: FakeBillsServer.companion.SUGGESTION_KEYS), plainLabels)
        sheet("bills_hint_cards", try await h.state(local: BillsLocal(over: .hint(.cards))))
    }
    func testHintWithholding() async throws { sheet("bills_hint_withholding", try await firstVisit().state(local: BillsLocal(over: .hint(.withholding)))) }
    func testHintBalance() async throws { sheet("bills_hint_balance", try await firstVisit().state(local: BillsLocal(over: .hint(.balance)))) }

    func testGuide() {
        for page in 0..<4 { snap(BillsGuide(onClose: {}, initialPage: page), named: "bills_guide_\(page + 1)", fullScreen: false) }
    }

    /// A short sheet: the page scrolls, with "Scroll for more" over the pinned buttons.
    func testGuideScrolls() {
        snap(BillsGuide(onClose: {}, initialPage: 1).frame(height: 560), named: "bills_guide_small", fullScreen: false)
    }
}
