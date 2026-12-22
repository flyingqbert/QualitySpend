import SwiftUI
@preconcurrency import Shared

/// The add / edit rule sheet (Android `RuleEditor`).
struct RuleEditor {
    var ruleId: String?
    var field: RuleField = .merchant
    var op: RuleOp = .contains
    var value = ""
    var categoryId: String?
    var labelIds: [String] = []
    var enabled = true
    var applyToPast = true
    var valueError: String?
    var thenError: String?
    var saving = false
    var confirmDelete = false

    var draft: RuleDraft { RuleDraft(field: field, op: op, value: value, categoryId: categoryId, labelIds: labelIds, enabled: enabled) }

    /// What Save would flag: the value's error and the "Then" error.
    var errors: (value: String?, then: String?) {
        let problems = draft.problems()
        let value: String? = problems.contains(.value) ? "Enter what to match." : problems.contains(.amount) ? "Enter an amount like 50 or 49.99." : nil
        return (value, problems.contains(.then) ? "Choose a category or at least one label." : nil)
    }

    var canSave: Bool { draft.problems().isEmpty }
}

struct RulesUiState {
    var rows: [RuleRowModel] = []
    var loading = true
    var error: String?
    var staleError: String?
    var reordering = false
    var runningAll = false
    var editor: RuleEditor?
    /// Editor choices: categories, labels and accounts (for "Account is …").
    var categories: [QsCategory] = []
    var labels: [QsLabel] = []
    var accounts: [Account] = []
    /// The search box's text (shown from `RULES_SEARCH_MIN` rules, shared `showsRuleSearch`).
    var query = ""

    var showsSearch: Bool { !reordering && RulesRowsKt.showsRuleSearch(ruleCount: Int32(rows.count), query: query) }
    var searching: Bool { showsSearch && !query.trimmingCharacters(in: .whitespaces).isEmpty }
    /// The rows a search matches (shared `filterRuleRows`); every row when not searching.
    var shownRows: [RuleRowModel] { searching ? RulesRowsKt.filterRuleRows(rows: rows, query: query) : rows }
}

/// Rules (Android `RulesViewModel`): ordered list, on/off, move up/down, add / edit sheet, apply to past, Run all.
@MainActor @Observable
final class RulesModel {
    private(set) var state = RulesUiState()
    private var local = RulesUiState()
    private let repos: SharedRepositories
    private let toasts: ToastCenter

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        remap()
    }

    func run() async {
        load()
        let observers = [
            Task { await repos.rules.rules.observe { [weak self] _ in self?.remap() } },
            Task { await repos.categories.categories.observe { [weak self] _ in self?.remap() } },
            Task { await repos.labels.labels.observe { [weak self] _ in self?.remap() } },
            Task { await repos.connections.connections.observe { [weak self] _ in self?.remap() } },
        ]
        while !Task.isCancelled { try? await Task.sleep(for: .seconds(3600)) }
        observers.forEach { $0.cancel() }
    }

    private func load() {
        Task { [repos] in
            async let a = try? repos.rules.refresh()
            async let b = try? repos.categories.refresh()
            async let c = try? repos.labels.refresh()
            _ = await (a, b, c)
        }
    }

    private var rules: [Rule] { (repos.rules.rules.value.value as? [Rule]) ?? [] }

    private func remap() {
        var s = local
        let source = repos.rules.rules.value
        let list = source.value as? [Rule]
        let err = source.error?.readMessage
        s.categories = (repos.categories.categories.value.value as? [QsCategory]) ?? []
        s.labels = (repos.labels.labels.value.value as? [QsLabel]) ?? []
        s.accounts = ((repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts)
        s.rows = RulesRowsKt.ruleRows(rules: list ?? [], categories: s.categories, labels: s.labels, accounts: s.accounts)
        s.loading = list == nil && err == nil
        s.error = list == nil ? err : nil
        s.staleError = list != nil ? err : nil
        state = s
    }

    private func update(_ f: (inout RulesUiState) -> Void) {
        f(&local)
        remap()
    }

    private func show(_ r: ApiResult?, ok: String) {
        if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) } else if r == nil { toasts.show(AppErrorOffline.shared.writeMessage) } else { toasts.show(ok) }
    }

    // MARK: List

    func retry() { load() }
    func toggleReorder() { update { $0.reordering.toggle() } }
    func search(_ query: String) { update { $0.query = query } }

    func move(_ id: String, by delta: Int) {
        guard let moved = CategoriesRowsKt.movedIds(ids: state.rows.map(\.id), id: id, delta: Int32(delta)) else { return }
        Task { [repos, toasts] in
            let r = try? await repos.rules.reorder(ids: moved)
            if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    func setEnabled(_ id: String, _ on: Bool) {
        Task { [repos] in
            let r = try? await repos.rules.setEnabled(id: id, enabled: on)
            self.show(r, ok: on ? "Rule turned on." : "Rule turned off.")
        }
    }

    func runAll() {
        guard !local.runningAll else { return }
        update { $0.runningAll = true }
        Task { [repos] in
            let r = try? await repos.rules.applyAll()
            self.update { $0.runningAll = false }
            if let r, case .ok(let ok) = onEnum(of: r), let applied = ok.value as? ApplyResult {
                self.toasts.show(RulesRowsKt.rulesRanMessage(updated: applied.updated))
            } else {
                self.show(r, ok: "")
            }
        }
    }

    // MARK: Editor

    func add() { update { $0.editor = RuleEditor() } }

    func edit(_ id: String) {
        guard let r = rules.first(where: { $0.id == id }) else { return }
        update { $0.editor = RuleEditor(ruleId: r.id, field: r.field, op: r.op, value: r.value, categoryId: r.categoryId, labelIds: r.labelIds, enabled: r.enabled, applyToPast: false) }
    }

    /// Keeps the operator valid for the field and clears errors the edit fixed.
    func change(_ e: RuleEditor) {
        let prev = local.editor
        let fieldChanged = prev.map { $0.field != e.field } ?? false
        let n = e.draft.normalized(previousField: prev?.field)
        var e = e
        e.op = n.op
        e.value = n.value
        if prev?.value != e.value || fieldChanged { e.valueError = nil }
        if prev?.categoryId != e.categoryId || prev?.labelIds != e.labelIds { e.thenError = nil }
        update { $0.editor = e }
    }

    func dismiss() { update { $0.editor = nil } }
    func requestDelete() { update { $0.editor?.confirmDelete = true } }
    func cancelDelete() { update { $0.editor?.confirmDelete = false } }

    func save() {
        guard var e = local.editor, !e.saving else { return }
        let errors = e.errors
        guard errors.value == nil, errors.then == nil, let saveValue = e.draft.saveValue() else {
            e.valueError = errors.value
            e.thenError = errors.then
            update { $0.editor = e }
            return
        }
        let draft = e.draft.doCopy(field: e.field, op: e.op, value: saveValue, categoryId: e.categoryId, labelIds: e.labelIds, enabled: e.enabled)
        e.saving = true
        update { $0.editor = e }
        Task { [repos] in
            let r: ApiResult?
            if let id = e.ruleId {
                r = try? await repos.rules.update(id: id, draft: draft, applyToPast: e.applyToPast)
            } else {
                r = try? await repos.rules.create(draft: draft, applyToPast: e.applyToPast)
            }
            if let r, case .ok(let ok) = onEnum(of: r), let saved = ok.value as? RuleSaved {
                self.update { $0.editor = nil }
                self.toasts.show(RulesRowsKt.ruleSavedMessage(updated: saved.applied.map { KotlinInt(int: $0.updated) }))
                return
            }
            // Same condition as another rule: say so under the value, where the fix is.
            if let r, case .err(let err) = onEnum(of: r), err.error is AppErrorDuplicateRule {
                self.update {
                    $0.editor?.saving = false
                    $0.editor?.valueError = "You already have a rule for this. Edit that one instead."
                }
                return
            }
            self.update { $0.editor?.saving = false }
            self.show(r, ok: "")
        }
    }

    func confirmDelete() {
        guard let id = local.editor?.ruleId else { return }
        update { $0.editor = nil }
        Task { [repos] in
            let r = try? await repos.rules.delete(id: id)
            self.show(r, ok: "Rule deleted.")
        }
    }
}
