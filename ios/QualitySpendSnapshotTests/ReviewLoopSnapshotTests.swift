import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I2 screens on the fake sample data: Transactions (All, Needs review), Transaction detail and Split.
@MainActor
final class ReviewLoopSnapshotTests: XCTestCase {
    private var runs: [Task<Void, Never>] = []

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func app() async throws -> AppContainer {
        let app = AppContainer.fake()
        try await app.repos.transactions.refreshReviewQueue()
        _ = try await app.repos.categories.refresh()
        _ = try await app.repos.labels.refresh()
        _ = try await app.repos.connections.refresh()
        return app
    }

    private func settle(_ condition: @MainActor () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !condition() {
            if Date() > end { XCTFail("timed out"); return }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
    }

    func testTransactionsAll() async throws {
        let app = try await app()
        let m = TransactionsModel(app: app)
        runs.append(Task { await m.run() })
        try await settle { !m.state.loading && !m.state.groups.isEmpty }
        snap(TransactionsScreen(model: m).environment(app), named: "transactions_all")
    }

    func testTransactionsNeedsReview() async throws {
        let app = try await app()
        let m = TransactionsModel(app: app, needsReview: true)
        runs.append(Task { await m.run() })
        try await settle { !m.state.loading && !m.state.groups.isEmpty }
        snap(TransactionsScreen(model: m).environment(app), named: "transactions_review")
    }

    func testDetailNeedsReview() async throws {
        let app = try await app()
        let first = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first)
        let m = TransactionDetailModel(app: app, id: first.id)
        runs.append(Task { await m.run() })
        try await settle { m.state.merchant != "" && !m.state.categoryOptions.isEmpty }
        snap(TransactionDetailScreen(model: m, onBack: {}).environment(app), named: "detail_review")
    }

    func testSplit() async throws {
        let app = try await app()
        let t = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first { !$0.isSplit && $0.amount >= 1000 })
        let m = SplitModel(app: app, id: t.id)
        runs.append(Task { await m.run() })
        try await settle { m.lines.count == 2 }
        m.pickerFor = 1
        m.pick(FakeQualitySpendData.companion.CAT_HOUSEHOLD)
        m.editAmount(0, SplitText.shared.plain(cents: t.amount - 1000))
        snap(SplitScreen(model: m, onBack: {}).environment(app), named: "split")
    }

    // MARK: Selecting several (design/multi-select/mockups.html)

    private static let three: Set<String> = ["txn-cub", "txn-chipotle", "txn-target"]

    /// `ticked` nil: not selecting. `matching`: what the server says match; more than `items` = more to load.
    private func state(
        _ filters: TxnChoice = TxnChoice(), items: [QsTransaction]? = nil, ticked: Set<String>? = nil, allMatching: Bool = false, matching: Int32? = nil
    ) -> TransactionsUiState {
        let data = data
        let items = items ?? data.transactions.filter { filters.view == .all || $0.needsReview }
        var local = TransactionsUiState(filters: filters, searchText: filters.search)
        local.selection = ticked.map { TransactionSelection(filters: filters.shared, ids: $0, allMatching: allMatching, shownFor: nil, goneSaid: false) }
        local.matching = matching.map { MatchingCount(filters: filters.shared, count: $0) }
        return .map(
            paged: PagedState(items: items, loading: false, loadingMore: false, endReached: (matching ?? 0) <= Int32(items.count), error: nil, loaded: true),
            categories: data.categories, labels: data.labels, accounts: data.connections.flatMap(\.accounts),
            reviewCount: data.transactions.filter(\.needsReview).count, today: data.today, local: local
        )
    }

    private func screen(_ s: TransactionsUiState) -> TransactionsContent { TransactionsContent(state: s, search: .constant(s.searchText)) }

    private var data: FakeQualitySpendData {
        FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    }

    private func copy(_ t: QsTransaction, _ id: String, amount: Int64, day: Int64) -> QsTransaction {
        t.doCopy(
            id: id, accountId: t.accountId, date: Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: day), merchant: t.merchant, amount: amount,
            pending: t.pending, categoryId: t.categoryId, categorySource: t.categorySource, plaidCategory: t.plaidCategory, excluded: t.excluded,
            needsReview: t.needsReview, note: t.note, labelIds: t.labelIds, splits: t.splits, paidFromGoal: t.paidFromGoal, bankOrder: t.bankOrder
        )
    }

    /// Frames F, L1, P. Rows sit where `transactions_all` has them.
    func testSelecting() { snap(screen(state(ticked: Self.three)), named: "transactions_selecting") }

    /// Frames N, Q3.
    func testSelectingNone() { snap(screen(state(ticked: [])), named: "transactions_selecting_none") }

    /// Frame G. Rows sit where `transactions_review` has them.
    func testSelectingReview() {
        snap(screen(state(TxnChoice(view: .needsReview), ticked: ["txn-chipotle", "txn-amazon"])), named: "transactions_selecting_review")
    }

    /// Frame J.
    func testSelectingAllMatching() throws {
        let costco = try XCTUnwrap(data.transactions.first { $0.merchant == "Costco" })
        let today = data.today.toEpochDays()
        let rows = zip([21_263, 14_820, 9_677, 18_841], [3, 10, 18, 24]).enumerated().map { copy(costco, "costco-\($0.offset)", amount: Int64($0.element.0), day: today - Int64($0.element.1)) }
        let s = state(TxnChoice(search: "costco"), items: rows, ticked: Set(rows.map(\.id)), allMatching: true, matching: 62)
        snap(screen(s), named: "transactions_selecting_all_matching")
    }

    /// Frame I: the action bar where the total bar was.
    func testSelectingDate() {
        var s = state(TxnChoice(dates: DateFilterInYear(year: 2026)), ticked: Self.three, matching: 214)
        s.total = FilterTotal(amount: "$18,406.52", count: 201)
        snap(screen(s), named: "transactions_selecting_date")
    }

    /// Frame O.
    func testSelectingTooMany() {
        snap(screen(state(ticked: Set(data.transactions.map(\.id)), matching: 1214)), named: "transactions_selecting_too_many", looks: [.light, .largeFont])
    }

    /// Over 1,000 ticked by hand: why the buttons are off must show, at large text too.
    func testSelectingOverLimit() {
        let cub = data.transactions[0], today = data.today.toEpochDays()
        let rows = (0...1000).map { copy(cub, "t\($0)", amount: cub.amount, day: today - Int64($0 / 2)) } // two a day
        snap(screen(state(items: rows, ticked: Set(rows.map(\.id)))), named: "transactions_selecting_over_limit", looks: [.light, .largeFont])
    }

    private func sheet(_ sheet: BulkSheet, named name: String, testName: String = #function) throws {
        var s = state(ticked: Self.three)
        s.bulkSheet = sheet
        snap(BulkSheetContent(state: try XCTUnwrap(s.openBulkSheet)), named: name, fullScreen: false, testName: testName)
    }

    /// Frames C, Q2.
    func testBulkCategory() throws { try sheet(.category, named: "transactions_bulk_category") }
    /// Frames D, L2.
    func testBulkLabels() throws { try sheet(.labels, named: "transactions_bulk_labels") }

    func testBulkNewCategoryTaken() throws {
        var form = NewCategoryForm(name: "groceries", nameError: "You already have a category called groceries.")
        form.existing = ("cat-groceries", "Groceries")
        try sheet(.newCategory(form), named: "transactions_bulk_new_category")
    }

    /// Frames E, H: selecting has ended; the message sits above the total bar.
    func testBulkResult() async throws {
        let app = try await app()
        var s = state(TxnChoice(dates: DateFilterInYear(year: 2026)))
        s.total = FilterTotal(amount: "$18,406.52", count: 201)
        app.toasts.show("Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its split.", undo: {})
        // The bar's height, as `qsToastsStayAbove` reports it in the app.
        for (look, bar) in [(Look.light, 53), (.largeFont, 63)] as [(Look, CGFloat)] {
            snap(screen(s).qsToasts(app.toasts, bottomInset: bar), named: "transactions_bulk_result", looks: [look])
        }
    }

    /// A long-pressed row stays under the finger: nothing above the list and no row in it changes height when selecting
    /// starts, at any text size.
    func testNothingMovesWhenSelectingStarts() async throws {
        func layout(_ s: TransactionsUiState, _ size: DynamicTypeSize) async throws -> (top: CGFloat, height: CGFloat) {
            // Tall enough that the lazy list lays out every row.
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 9000))
            let host = UIHostingController(rootView: screen(s).environment(\.dynamicTypeSize, size).environment(\.qsStaticVisuals, true))
            window.rootViewController = host
            window.isHidden = false
            host.view.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(150))
            func lists(_ v: UIView) -> [UIScrollView] { v.subviews.flatMap { ($0 as? UIScrollView).map { [$0] } ?? lists($0) } }
            let list = try XCTUnwrap(lists(host.view).max { $0.contentSize.height < $1.contentSize.height })
            return (list.convert(CGPoint.zero, to: host.view).y - list.contentOffset.y, list.contentSize.height)
        }
        for size in [DynamicTypeSize.large, .xxLarge, .xxxLarge, .accessibility1, .accessibility3, .accessibility5] {
            for view in [TxnView.all, .needsReview] {
                let filters = TxnChoice(view: view)
                let before = try await layout(state(filters), size)
                XCTAssertGreaterThan(before.height, 500)
                for ticked in [[], Self.three] {
                    let after = try await layout(state(filters, ticked: ticked), size)
                    XCTAssertEqual(before.top, after.top, accuracy: 0.5, "the list's top, \(size) \(view)")
                    XCTAssertEqual(before.height, after.height, accuracy: 0.5, "the rows, \(size) \(view)")
                }
            }
        }
    }
}
