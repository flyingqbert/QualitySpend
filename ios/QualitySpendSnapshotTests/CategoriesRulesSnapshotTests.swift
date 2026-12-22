import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I4: Manage categories, its edit sheet, New category, Rules and the rule editor on the fake sample data.
@MainActor
final class CategoriesRulesSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func wait(_ done: () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !done() {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
    }

    private func categories(_ app: AppContainer) async throws -> ManageCategoriesModel {
        let m = ManageCategoriesModel(app: app)
        run = Task { await m.run() }
        try await wait { m.state.rows != nil }
        return m
    }

    private func rules(_ app: AppContainer) async throws -> RulesModel {
        let m = RulesModel(app: app)
        run = Task { await m.run() }
        try await wait { !m.state.rows.isEmpty && !m.state.categories.isEmpty }
        return m
    }

    func testManageCategories() async throws {
        let app = AppContainer.fake()
        let m = try await categories(app)
        snap(ManageCategoriesScreen(state: m.state, actions: .init()).environment(app), named: "manage_categories")
    }

    func testManageCategoriesReordering() async throws {
        let app = AppContainer.fake()
        let m = try await categories(app)
        m.toggleReorder()
        snap(ManageCategoriesScreen(state: m.state, actions: .init()).environment(app), named: "manage_categories_reorder", looks: [.light, .largeFont])
    }

    func testEditCategorySheet() async throws {
        let app = AppContainer.fake()
        let m = try await categories(app)
        m.edit(try XCTUnwrap(m.state.rows?.active.first?.id))
        snap(EditCategorySheet(edit: try XCTUnwrap(m.state.editing), model: nil).environment(app), named: "edit_category", fullScreen: false)
    }

    func testNewCategory() async throws {
        let app = AppContainer.fake()
        let n = NewCategoryModel(app: app)
        n.form.name = "Groceries"
        n.form.nameError = "You already have a category called Groceries."
        n.form.existingId = "x"
        n.form.existingName = "Groceries"
        snap(NewCategoryScreen(model: n, onCancel: {}, autoFocus: false).environment(app), named: "new_category")
    }

    func testRules() async throws {
        let app = AppContainer.fake()
        let m = try await rules(app)
        snap(RulesScreen(state: m.state, actions: .init()).environment(app), named: "rules")
    }

    /// Eight rules (search shows from six) searched for "groceries": run numbers stay, Reorder and Run all hide.
    func testRulesSearch() async throws {
        let app = AppContainer.fake()
        let m = try await rules(app)
        var s = try searchState(app, m, query: "groceries")
        snap(RulesScreen(state: s, actions: .init()).environment(app), named: "rules_search")
        s.query = "Netflix subscription"
        snap(RulesScreen(state: s, actions: .init()).environment(app), named: "rules_search_none", looks: [.light, .largeFont])
    }

    private func searchState(_ app: AppContainer, _ m: RulesModel, query: String) throws -> RulesUiState {
        let base = (app.repos.rules.rules.value.value as? [Rule]) ?? []
        let groceries = FakeQualitySpendData.companion.CAT_GROCERIES
        let more = [
            Rule(id: "r-tj", field: .merchant, op: .startsWith, value: "Trader Joe's", categoryId: groceries, labelIds: [], position: 3, enabled: true),
            Rule(id: "r-amt", field: .amount, op: .greaterThan, value: "200.00", categoryId: FakeQualitySpendData.companion.CAT_SHOPPING, labelIds: [], position: 4, enabled: true),
            Rule(id: "r-aldi", field: .merchant, op: .contains, value: "Aldi", categoryId: groceries, labelIds: [], position: 5, enabled: false),
            Rule(id: "r-shell", field: .merchant, op: .contains, value: "Shell", categoryId: FakeQualitySpendData.companion.CAT_GAS, labelIds: [], position: 6, enabled: true),
            Rule(id: "r-bank", field: .plaidCategory, op: .startsWith, value: "FOOD_AND_DRINK", categoryId: groceries, labelIds: [], position: 7, enabled: true),
        ]
        var s = m.state
        s.rows = RulesRowsKt.ruleRows(rules: base + more, categories: s.categories, labels: s.labels, accounts: s.accounts)
        s.query = query
        XCTAssertTrue(s.showsSearch)
        return s
    }

    func testRuleEditor() async throws {
        let app = AppContainer.fake()
        let m = try await rules(app)
        m.edit(try XCTUnwrap(m.state.rows.last?.id))
        snap(RuleEditorSheet(editor: try XCTUnwrap(m.state.editor), state: m.state, model: nil).environment(app), named: "rule_editor", fullScreen: false)
    }
}
