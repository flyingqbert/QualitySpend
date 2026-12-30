import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Selecting several on Transactions (design/multi-select/plan.md §8): the same cases as Android's TransactionsViewModelTest.
@MainActor
final class TransactionsSelectingTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    private let words = BulkDisplay.shared
    private let groceries = FakeQualitySpendData.companion.CAT_GROCERIES
    private let dining = FakeQualitySpendData.companion.CAT_DINING
    private let november = DateFilterInMonth(month: ym(2026, 11))

    override func setUp() async throws { try await start() }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    /// `pageSize`: lists load page by page, like the server's.
    private func start(pageSize: Int32? = nil) async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        backend.txnPageSize = pageSize.map { KotlinInt(value: $0) }
        app = AppContainer.fake(backend: backend)
        _ = try await app.repos.categories.refresh()
        _ = try await app.repos.labels.refresh()
    }

    private func model(needsReview: Bool = false) async throws -> TransactionsModel {
        let m = TransactionsModel(app: app, needsReview: needsReview)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.canSelect && !m.state.bulkCategoriesReady.isEmpty }
        return m
    }

    private var said: String? { app.toasts.message }
    private func rows(_ m: TransactionsModel) -> [String] { m.state.groups.flatMap { $0.rows.map(\.id) } }
    private func tick(_ m: TransactionsModel, _ ids: String...) {
        m.startSelecting(ids[0])
        ids.dropFirst().forEach { m.toggleRow($0) }
    }
    private func file(_ m: TransactionsModel, _ category: String? = nil) { m.applyBulk(BulkChangeSetCategory(categoryId: category ?? groceries)) }
    private func row(_ id: String) -> QsTransaction {
        backend.transactions.pager(filter: TxnChoice().shared.toFilter()).state.value.items.first { $0.id == id }!
    }
    /// Past the debounce, and the answer (nothing here waits longer unless it's held).
    private func pause(_ ms: Int = 400) async throws { try await Task.sleep(for: .milliseconds(ms)) }
    private func loadPages(_ m: TransactionsModel, rows n: Int) async throws {
        while rows(m).count < n {
            let before = rows(m).count
            m.loadMore()
            try await waitUntil { self.rows(m).count > before }
        }
    }

    func testALongPressStartsWithThatRowSelectWithNoneAndCancelChangesNothing() async throws {
        let m = try await model()
        m.startSelecting("txn-chipotle")
        XCTAssertEqual(m.state.selecting?.title, "1 selected")
        XCTAssertEqual(m.state.selecting?.ticked, ["txn-chipotle"])
        m.toggleRow("txn-chipotle")
        XCTAssertEqual(m.state.selecting?.title, "0 selected", "still selecting")
        XCTAssertEqual(m.state.selecting?.canAct, false)
        m.cancelSelecting()
        XCTAssertNil(m.state.selecting)
        m.startSelecting()
        XCTAssertEqual(m.state.selecting?.title, "0 selected")
        m.selectAll()
        XCTAssertEqual(m.state.selecting?.title, "12 selected")
        m.selectAll() // Clear
        XCTAssertEqual(m.state.selecting?.title, "0 selected")
        XCTAssertNil(said)
    }

    func testApplyingEndsSelectingSaysWhatHappenedAndOffersUndo() async throws {
        let m = try await model()
        let ids = ["txn-cub", "txn-chipotle", "txn-target"]
        let before = ids.map(row)
        tick(m, "txn-cub", "txn-chipotle", "txn-target")
        m.openBulkSheet(.category)
        XCTAssertEqual(m.state.openBulkSheet?.view.categorySubtitle, "3 selected. Marks 1 reviewed. 1 split purchase keeps its split.")
        let options = m.state.bulkCategories
        XCTAssertFalse(options.isEmpty)
        XCTAssertFalse(options.contains { $0.selected || $0.id == nil })
        file(m)
        XCTAssertNil(m.state.selecting)
        XCTAssertNil(m.state.bulkSheet)
        try await waitUntil { self.said == "Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its split." }
        XCTAssertEqual(row("txn-chipotle").categoryId, groceries)
        let undo = try XCTUnwrap(app.toasts.action?.run)
        app.toasts.dismiss()
        undo()
        try await waitUntil { self.said == "Put 2 back." }
        XCTAssertEqual(ids.map(row), before)
        undo() // tapped again, just as it closed
        try await waitUntil { self.said == self.words.UNDO_CLOSED }
    }

    func testLabelsAreAddedAndRemoved() async throws {
        let m = try await model()
        let kids = FakeQualitySpendData.companion.LABEL_KIDS
        tick(m, "txn-cub", "txn-target")
        let view = try XCTUnwrap(m.state.selecting)
        XCTAssertTrue(view.addLabels.contains { $0.id == kids } && view.removeLabels.contains { $0.id == kids })
        m.applyBulk(BulkChangeAddLabel(labelId: kids))
        try await waitUntil { self.said == "Added Kids to 2." }
        tick(m, "txn-cub", "txn-target")
        m.applyBulk(BulkChangeRemoveLabel(labelId: kids))
        try await waitUntil { self.said == "Removed Kids from 2." }
    }

    func testAFailedSaveBringsTheSelectionBack() async throws {
        let m = try await model(needsReview: true)
        tick(m, "txn-chipotle", "txn-amazon")
        backend.failNext = AppErrorOffline.shared
        file(m)
        try await waitUntil { m.state.selecting != nil }
        XCTAssertEqual(m.state.selecting?.title, "2 selected")
        XCTAssertEqual(m.state.selecting?.canAct, true)
        XCTAssertEqual(said, AppErrorOffline.shared.writeMessage)
        XCTAssertNil(app.toasts.action)
        file(m) // again, and it works
        try await waitUntil { self.said == "Filed 2 as Groceries. 2 marked reviewed." }
        XCTAssertNil(m.state.selecting)
    }

    func testAFailedSaveLeavesANewerSelectionAlone() async throws {
        let m = try await model()
        tick(m, "txn-chipotle", "txn-amazon")
        backend.failNext = AppErrorOffline.shared
        backend.hold(call: .bulkSave)
        file(m)
        tick(m, "txn-cub")
        backend.release(call: .bulkSave)
        try await waitUntil { self.said != nil }
        try await pause(100)
        XCTAssertEqual(m.state.selecting?.ticked, ["txn-cub"])
    }

    func testANewCategoryAndANewLabelApplyToTheSelection() async throws {
        let m = try await model()
        tick(m, "txn-cub", "txn-chipotle")
        m.openBulkSheet(.newCategory())
        m.saveNewCategory()
        guard case .newCategory(let blank) = m.state.bulkSheet else { return XCTFail("the sheet stays") }
        XCTAssertNotNil(blank.nameError)
        m.editNewCategory(NewCategoryForm(name: "Lunch"))
        m.saveNewCategory()
        try await waitUntil { self.said == "Filed 2 as Lunch. 1 marked reviewed." }
        XCTAssertNil(m.state.bulkSheet)

        tick(m, "txn-cub")
        m.openBulkSheet(.newLabel())
        m.editNewLabel(" Work ")
        m.saveNewLabel()
        try await waitUntil { self.said == "Added Work to 1." }
        XCTAssertNil(m.state.selecting)
    }

    func testANewCategoryOrLabelThatCantBeSaved() async throws {
        let m = try await model()
        tick(m, "txn-cub")
        for (sheet, save) in [(BulkSheet.newCategory(NewCategoryForm(name: "Lunch")), m.saveNewCategory), (.newLabel(text: "Trip"), m.saveNewLabel)] {
            // Offline closes the sheet, so the message shows; the ticks stay.
            app.toasts.dismiss()
            m.openBulkSheet(sheet)
            backend.failNext = AppErrorOffline.shared
            save()
            try await waitUntil { self.said == AppErrorOffline.shared.writeMessage }
            XCTAssertNil(m.state.bulkSheet)
            XCTAssertEqual(m.state.selecting?.title, "1 selected")
        }
        // A taken name stays on the sheet, and offers that category.
        app.toasts.dismiss()
        m.openBulkSheet(.newCategory(NewCategoryForm(name: "groceries")))
        m.saveNewCategory()
        try await waitUntil { if case .newCategory(let f) = m.state.bulkSheet { f.nameError != nil } else { false } }
        guard case .newCategory(let form) = m.state.bulkSheet else { return XCTFail() }
        XCTAssertEqual(form.existing?.id, groceries)
        XCTAssertFalse(form.saving)
        XCTAssertNil(said)
    }

    func testACreateWhoseSheetWasClosedDoesntReachTheSelection() async throws {
        let m = try await model()
        tick(m, "txn-cub")
        for (sheet, save, again) in [
            (BulkSheet.newCategory(NewCategoryForm(name: "Lunch")), m.saveNewCategory, BulkSheet.newCategory()),
            (.newLabel(text: "Work"), m.saveNewLabel, .newLabel()),
        ] {
            backend.hold(call: .create)
            m.openBulkSheet(sheet)
            save()
            m.closeBulkSheet()
            m.openBulkSheet(again)
            backend.release(call: .create)
            try await pause(200)
            XCTAssertEqual(m.state.bulkSheet, again)
            XCTAssertEqual(m.state.selecting?.title, "1 selected")
            XCTAssertNil(said)
        }
    }

    func testOnlySplitPurchasesIsAMessageNotASheet() async throws {
        let m = try await model()
        tick(m, "txn-target")
        m.openBulkSheet(.category)
        XCTAssertNil(m.state.bulkSheet)
        XCTAssertEqual(said, words.ONLY_SPLITS)
        m.openBulkSheet(.labels)
        XCTAssertEqual(m.state.bulkSheet, .labels)
    }

    func testNoSyncWhileSelecting() async throws {
        let m = try await model()
        tick(m, "txn-cub")
        await m.sync()
        XCTAssertNil(said, "a sync says how it went")
        m.cancelSelecting()
        await m.sync()
        XCTAssertNotNil(said)
    }

    func testAFilterThatFindsNothingKeepsSelectingAndAnEmptiedListEndsIt() async throws {
        let m = try await model(needsReview: true)
        tick(m, "txn-chipotle")
        m.pickDates(DateFilterInYear(year: 2025))
        try await waitUntil { m.state.isEmpty }
        try await pause(100)
        XCTAssertEqual(m.state.selecting?.title, "0 selected")
        m.pickDates(nil)
        try await waitUntil { m.state.selecting?.title == "1 selected" }
        // Reviewed on another screen, one after the other.
        for id in rows(m) { _ = try await backend.transactions.markReviewed(id: id, reviewed: true) }
        try await waitUntil { m.state.selecting == nil }
    }

    func testATickOnPageThreeSurvivesAnotherFilterAndBackAndAReload() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        try await loadPages(m, rows: 6)
        let deep = try XCTUnwrap(rows(m).last)
        tick(m, deep)
        m.togglePending()
        XCTAssertEqual(m.state.selecting?.title, "0 selected")
        try await pause(100)
        m.togglePending()
        try await pause(100)
        XCTAssertEqual(rows(m).count, 6)
        XCTAssertEqual(m.state.selecting?.ticked, [deep])
        // A rule run elsewhere reloads the lists.
        backend.reloadLists()
        try await pause(100)
        XCTAssertEqual(m.state.selecting?.ticked, [deep])
        XCTAssertNil(said)
        // One row is gone: the server refuses them all, and the lists reload.
        backend.failNext = AppErrorNotFound(message: words.ROWS_GONE)
        backend.hold(call: .bulkSave)
        file(m)
        backend.reloadLists()
        backend.release(call: .bulkSave)
        try await waitUntil { m.state.selecting != nil }
        backend.reloadLists()
        try await pause(100)
        XCTAssertEqual(m.state.selecting?.ticked, [deep])
        XCTAssertEqual(said, words.ROWS_GONE)
        // Over: reloads are one page again.
        m.cancelSelecting()
        backend.reloadLists()
        try await waitUntil { self.rows(m).count == 2 }
    }

    func testTickingUnderAnotherFilterStartsOverThere() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        try await loadPages(m, rows: 6)
        tick(m, rows(m).last!)
        m.setView(.needsReview)
        try await pause(100)
        let here = rows(m)[0]
        m.toggleRow(here)
        XCTAssertEqual(m.state.selecting?.ticked, [here])
        m.setView(.all)
        try await pause(100)
        XCTAssertEqual(m.state.selecting?.title, "0 selected")
        XCTAssertNil(said)
    }

    func testARowThatLeftTheListLosesItsTickAndItsSaid() async throws {
        let m = try await model()
        tick(m, "txn-cub", "txn-chipotle")
        backend.dropTransaction(id: "txn-cub")
        try await waitUntil { m.state.selecting?.ticked == ["txn-chipotle"] }
        XCTAssertEqual(said, "1 selected purchase is no longer in this list.")
    }

    func testARefusedSaveWhereARowIsReallyGoneUnticksItAndSaysOneThing() async throws {
        for reloadedFirst in [false, true] {
            try await start(pageSize: 2)
            let m = try await model()
            let (stays, leaves) = (rows(m)[0], rows(m)[1])
            tick(m, stays, leaves)
            if !reloadedFirst { backend.failNext = AppErrorNotFound(message: words.ROWS_GONE) }
            backend.hold(call: .bulkSave)
            file(m)
            if reloadedFirst { backend.dropTransaction(id: leaves) }
            backend.release(call: .bulkSave)
            try await waitUntil { self.said == self.words.ROWS_GONE }
            if !reloadedFirst { backend.dropTransaction(id: leaves) }
            try await waitUntil { m.state.selecting?.ticked == [stays] }
            try await pause(100)
            XCTAssertEqual(said, words.ROWS_GONE)
        }
    }

    func testAllMatchingCountsEveryMatchAndTheTotalBarOnlyExpenses() async throws {
        try await start(pageSize: 2)
        _ = try await backend.transactions.setExcluded(id: "txn-costco", excluded: true) // a card payment, say
        let m = try await model()
        m.pickDates(november)
        try await waitUntil { m.state.total?.amount != nil }
        m.startSelecting()
        XCTAssertEqual(m.state.selecting?.offer?.text, "Select all 2 shown")
        try await waitUntil { m.state.selecting?.offer?.text == "Select all 12 matching" }
        XCTAssertEqual(m.state.total?.count, 11)
        m.selectAll()
        XCTAssertEqual(m.state.selecting?.title, "12 selected")
        XCTAssertEqual((m.state.selecting?.target as? BulkTargetMatching)?.expectedCount, 12)
        backend.hold(call: .summary)
        file(m)
        try await waitUntil { self.said?.hasPrefix("Filed 11 as Groceries.") == true }
        try await waitUntil { m.state.total?.loading == true } // asked again: the total may have changed
        backend.release(call: .summary)
        try await waitUntil { m.state.total?.loading == false }
    }

    func testASlowCountForTheOldFilterIsIgnored() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        backend.hold(call: .summary)
        m.startSelecting()
        try await pause(250)
        m.setView(.needsReview)
        backend.release(call: .summary)
        XCTAssertEqual(m.state.selecting?.offer?.text, "Select all 2 shown")
        try await waitUntil { m.state.selecting?.offer?.text == "Select all 6 matching" }
    }

    func testTheCountChangedSoItsAskedForAgainAndTheSelectionStays() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        m.startSelecting()
        try await waitUntil { m.state.selecting?.offer is SelectAllOfferMatching }
        m.selectAll()
        XCTAssertEqual(m.state.selecting?.title, "12 selected")
        // Not on a loaded page, so nothing here changes.
        let last = try XCTUnwrap(FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios).transactions.last)
        backend.dropTransaction(id: last.id)
        backend.hold(call: .summary)
        file(m)
        try await waitUntil { m.state.selecting != nil }
        XCTAssertEqual(said, "The list changed: 11 transactions match now, not 12. Check it and try again.")
        XCTAssertEqual(m.state.selecting?.title, words.ALL_MATCHING)
        XCTAssertEqual(m.state.selecting?.canAct, false)
        backend.release(call: .summary)
        try await waitUntil { m.state.selecting?.title == "11 selected" }
        XCTAssertEqual(m.state.selecting?.canAct, true)
    }

    func testUntickingOneOfAllMatchingSaysWhatsLeft() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        m.startSelecting()
        try await waitUntil { m.state.selecting?.offer is SelectAllOfferMatching }
        m.selectAll()
        m.toggleRow(rows(m)[0])
        XCTAssertEqual(said, "Only 1 loaded row is selected now.")
    }

    // MARK: Undo's message

    func testAnEditOnTheDetailTakesUndoAwayAndAnUnrelatedOneDoesnt() async throws {
        let m = try await model()
        tick(m, "txn-cub", "txn-chipotle")
        file(m)
        try await waitUntil { self.app.toasts.action != nil }
        _ = try await backend.transactions.setNote(id: "txn-amazon", note: "for school")
        try await pause(150)
        XCTAssertNotNil(app.toasts.action)
        _ = try await backend.transactions.categorize(id: "txn-cub", categoryId: dining, markReviewed: true)
        try await waitUntil { self.app.toasts.message == nil }
    }

    func testAnotherBulkChangesUndoIsItsOwn() async throws {
        let m = try await model()
        tick(m, "txn-cub", "txn-chipotle")
        file(m)
        try await waitUntil { self.app.toasts.action != nil }
        tick(m, "txn-cub")
        file(m, dining)
        try await waitUntil { self.said == "Filed 1 as Dining out." }
        try await pause(150)
        XCTAssertNotNil(app.toasts.action, "the older message's watch doesn't take the newer one away")
        app.toasts.action?.run()
        try await waitUntil { self.said == "Put 1 back." }
        XCTAssertEqual(row("txn-cub").categoryId, groceries)
    }

    func testAMessageThatNoLongerHoldsGoesAwayButNotTheOneAfterIt() async throws {
        let toasts = ToastCenter()
        toasts.show("Old", undo: {}, until: { try? await Task.sleep(for: .milliseconds(80)) })
        toasts.show("New")
        try await pause(200)
        XCTAssertEqual(toasts.message, "New")
        toasts.show("Closing", undo: {}, until: { try? await Task.sleep(for: .milliseconds(80)) })
        try await waitUntil { toasts.message == nil && toasts.action == nil }
    }

    func testAHandOffFromElsewhereEndsSelecting() async throws {
        let m = try await model()
        tick(m, "txn-cub")
        m.openBulkSheet(.labels)
        m.open(TransactionsRequest(view: .needsReview))
        XCTAssertNil(m.state.selecting)
        XCTAssertNil(m.state.bulkSheet)
    }

    // MARK: The total bar (bugs Android had)

    /// The dated list's total, settled.
    private func dated(_ m: TransactionsModel) async throws -> FilterTotal {
        m.pickDates(november)
        try await waitUntil { m.state.total?.loading == false }
        return try XCTUnwrap(m.state.total)
    }

    func testCancellingWhileTheCountIsAskedForDoesntLeaveTheTotalLoading() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        let total = try await dated(m)
        backend.hold(call: .summary)
        m.startSelecting()
        try await waitUntil { m.state.total?.loading == true }
        m.cancelSelecting()
        try await pause(250)
        backend.release(call: .summary)
        try await waitUntil { m.state.total == total }
    }

    func testRowsThatChangeAndChangeBackDontLeaveTheTotalLoading() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        let total = try await dated(m)
        backend.hold(call: .summary)
        _ = try await backend.transactions.setExcluded(id: "txn-cub", excluded: true)
        try await waitUntil { m.state.total?.loading == true }
        _ = try await backend.transactions.setExcluded(id: "txn-cub", excluded: false)
        try await pause(250)
        backend.release(call: .summary)
        try await waitUntil { m.state.total == total }
    }

    func testClearingTheDateFilterAndPickingItAgainBringsTheTotalBack() async throws {
        try await start(pageSize: 2)
        let m = try await model()
        let total = try await dated(m)
        m.pickDates(nil)
        try await pause(250)
        XCTAssertNil(m.state.total)
        m.pickDates(november)
        try await waitUntil { m.state.total == total }
    }
}

private extension TransactionsUiState {
    /// The filter sheet's categories have arrived (the bulk list is only made while selecting).
    var bulkCategoriesReady: [CategoryPickOption] { categoryOptions.filter { $0.id != nil } }
}
