import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I4: Manage categories (edit, archive + undo, restore, merge, reorder, new) and Rules against FakeBackend.
@MainActor
final class CategoriesRulesTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    // MARK: Manage categories

    private func categories() async throws -> ManageCategoriesModel {
        let m = ManageCategoriesModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.rows != nil }
        return m
    }

    private func activeNames(_ m: ManageCategoriesModel) -> [String] { m.state.rows?.active.map(\.name) ?? [] }

    func testListsActiveCategoriesInOrder() async throws {
        let m = try await categories()
        XCTAssertEqual(activeNames(m).first, "Groceries")
        XCTAssertFalse(m.state.rows?.active.first?.canMoveUp ?? true)
        XCTAssertFalse(m.state.rows?.active.last?.canMoveDown ?? true)
    }

    func testMoveDownSwapsWithTheNextCategory() async throws {
        let m = try await categories()
        let names = activeNames(m)
        let id = try XCTUnwrap(m.state.rows?.active.first?.id)
        m.move(id, by: 1)
        try await waitUntil { self.activeNames(m).first == names[1] }
        XCTAssertEqual(activeNames(m)[1], names[0])
    }

    func testEditRenamesAndCloses() async throws {
        let m = try await categories()
        let id = try XCTUnwrap(m.state.rows?.active.first?.id)
        m.edit(id)
        var form = try XCTUnwrap(m.state.editing?.form)
        form.name = "Food at home"
        m.setForm(form)
        m.saveEdit()
        try await waitUntil { m.state.editing == nil }
        try await waitUntil { self.activeNames(m).contains("Food at home") }
    }

    func testEditToAnotherCategorysNameShowsTheErrorAndKeepsTheSheet() async throws {
        let m = try await categories()
        let rows = try XCTUnwrap(m.state.rows?.active)
        m.edit(rows[0].id)
        var form = try XCTUnwrap(m.state.editing?.form)
        form.name = rows[1].name
        m.setForm(form)
        m.saveEdit()
        try await waitUntil { m.state.editing?.form.nameError != nil }
        XCTAssertEqual(m.state.editing?.form.existingId, rows[1].id)
    }

    func testArchiveMovesItToArchivedAndUndoRestores() async throws {
        let m = try await categories()
        let row = try XCTUnwrap(m.state.rows?.active.first)
        m.edit(row.id)
        m.archiveEditing()
        try await waitUntil { m.state.rows?.archived.contains { $0.id == row.id } == true }
        XCTAssertNil(m.state.editing)
        let undo = try XCTUnwrap(app.toasts.action)
        undo.run()
        try await waitUntil { m.state.rows?.active.contains { $0.id == row.id } == true }
    }

    func testRestoreBringsAnArchivedCategoryBack() async throws {
        let m = try await categories()
        let row = try XCTUnwrap(m.state.rows?.active.last)
        m.edit(row.id)
        m.archiveEditing()
        try await waitUntil { m.state.rows?.archived.contains { $0.id == row.id } == true }
        m.restore(row.id)
        try await waitUntil { m.state.rows?.active.contains { $0.id == row.id } == true }
    }

    func testMergeAsksThenMovesTransactionsAndRemovesTheSource() async throws {
        let m = try await categories()
        let rows = try XCTUnwrap(m.state.rows?.active)
        m.edit(rows[1].id)
        m.startMerge()
        XCTAssertFalse(m.state.mergeOptions.contains { $0.id == rows[1].id })
        m.pickMergeTarget(rows[0].id)
        XCTAssertEqual(m.state.confirmMerge?.targetName, rows[0].name)
        m.confirmMerge()
        try await waitUntil { m.state.rows?.active.contains { $0.id == rows[1].id } == false }
        XCTAssertNil(m.state.confirmMerge)
    }

    func testNewCategoryCreatesIt() async throws {
        _ = try await categories()
        let n = NewCategoryModel(app: app)
        n.form.name = "Pets"
        n.form.budgetText = "120"
        n.save()
        try await waitUntil { n.done }
        XCTAssertEqual(app.toasts.message, "Created Pets.")
    }

    func testNewCategoryWithAnExistingNameOffersUseExisting() async throws {
        let m = try await categories()
        let groceries = try XCTUnwrap(m.state.rows?.active.first)
        let n = NewCategoryModel(app: app)
        n.form.name = "groceries"
        n.form.noBudget = true
        n.save()
        try await waitUntil { n.form.nameError != nil }
        XCTAssertFalse(n.done)
        XCTAssertEqual(n.form.existingId, groceries.id)
        n.useExisting(groceries.id)
        XCTAssertEqual(n.openExistingId, groceries.id)
    }

    // MARK: Rules

    private func rules() async throws -> RulesModel {
        let m = RulesModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { !m.state.rows.isEmpty && !m.state.categories.isEmpty }
        return m
    }

    func testRulesListShowsConditionAndCategoryInOrder() async throws {
        let m = try await rules()
        XCTAssertEqual(m.state.rows.map(\.number), [1, 2, 3])
        XCTAssertEqual(m.state.rows.last?.categoryName, "Groceries")
    }

    func testSaveWithNothingFlagsValueAndThen() async throws {
        let m = try await rules()
        m.add()
        m.save()
        XCTAssertNotNil(m.state.editor?.valueError)
        XCTAssertNotNil(m.state.editor?.thenError)
    }

    func testCreateAddsTheRuleAndSaysHowManyWereUpdated() async throws {
        let m = try await rules()
        m.add()
        var e = try XCTUnwrap(m.state.editor)
        e.value = "Target"
        e.categoryId = m.state.categories.first?.id
        m.change(e)
        m.save()
        try await waitUntil { m.state.editor == nil }
        try await waitUntil { m.state.rows.count == 4 }
        XCTAssertEqual(app.toasts.message, RulesRowsKt.ruleSavedMessage(updated: KotlinInt(int: 0)))
    }

    func testTheSameConditionAsAnotherRuleSaysSoUnderTheValue() async throws {
        let m = try await rules()
        m.add()
        var e = try XCTUnwrap(m.state.editor)
        e.value = "Costco"
        e.categoryId = m.state.categories.first?.id
        m.change(e)
        m.save()
        try await waitUntil { m.state.editor?.valueError != nil }
        XCTAssertEqual(m.state.editor?.valueError, "You already have a rule for this. Edit that one instead.")
        XCTAssertEqual(m.state.rows.count, 3)
    }

    func testSwitchingARuleOff() async throws {
        let m = try await rules()
        let id = try XCTUnwrap(m.state.rows.first?.id)
        m.setEnabled(id, false)
        try await waitUntil(timeout: 6) { self.app.toasts.message == "Rule turned off." }
        try await waitUntil { m.state.rows.first { $0.id == id }?.enabled == false }
    }

    func testMoveUpReordersRules() async throws {
        let m = try await rules()
        let last = try XCTUnwrap(m.state.rows.last)
        m.move(last.id, by: -1)
        try await waitUntil { m.state.rows[1].id == last.id }
    }

    func testRunAllSaysHowManyWereUpdated() async throws {
        let m = try await rules()
        m.runAll()
        try await waitUntil { self.app.toasts.message?.hasPrefix("Rules ran.") == true }
        XCTAssertFalse(m.state.runningAll)
    }

    func testDeleteAsksThenRemovesTheRule() async throws {
        let m = try await rules()
        let id = try XCTUnwrap(m.state.rows.first?.id)
        m.edit(id)
        m.requestDelete()
        XCTAssertTrue(m.state.editor?.confirmDelete ?? false)
        m.confirmDelete()
        try await waitUntil { m.state.rows.count == 2 }
        XCTAssertEqual(app.toasts.message, "Rule deleted.")
    }
}
