import SwiftUI
@preconcurrency import Shared

struct EditCategoryState {
    let id: String
    let originalName: String
    var form: CategoryFormState
}

struct MergeConfirmState: Identifiable {
    let sourceId: String
    let sourceName: String
    let targetId: String
    let targetName: String
    var id: String { sourceId + targetId }
}

struct ManageCategoriesUiState {
    var rows: ManageCategoryRows?
    var loading = true
    var error: String?
    var staleError: String?
    /// Reorder mode: rows show up/down buttons instead of opening the editor.
    var reordering = false
    var editing: EditCategoryState?
    /// Merge into…: the category being merged (the picker lists the others).
    var mergeSource: (id: String, name: String)?
    var mergeOptions: [CategoryPickOption] = []
    var confirmMerge: MergeConfirmState?
}

/// Manage categories (Android `ManageCategoriesViewModel`): reorder, rename / budget / rollover, archive (undoable),
/// merge into… (confirmed).
@MainActor @Observable
final class ManageCategoriesModel {
    private(set) var state = ManageCategoriesUiState()
    private var source: Loadable<NSArray>?
    private var local = ManageCategoriesUiState()
    private let repo: CategoriesRepository
    private let toasts: ToastCenter

    init(app: AppContainer) {
        repo = app.repos.categories
        toasts = app.toasts
        source = repo.allCategories.value as? Loadable<NSArray>
        remap()
    }

    func run() async {
        Task { [repo] in _ = try? await repo.refresh() }
        await repo.allCategories.observe { [weak self] in
            self?.source = $0 as? Loadable<NSArray>
            self?.remap()
        }
    }

    private var all: [QsCategory] { (source?.value as? [QsCategory]) ?? [] }
    private func find(_ id: String) -> QsCategory? { all.first { $0.id == id } }

    private func remap() {
        var s = local
        let list = source?.value as? [QsCategory]
        let err = source?.error?.readMessage
        s.rows = list.map { CategoriesRowsKt.manageCategoryRows(all: $0) }
        s.loading = list == nil && err == nil
        s.error = list == nil ? err : nil
        s.staleError = list != nil ? err : nil
        state = s
    }

    private func update(_ f: (inout ManageCategoriesUiState) -> Void) {
        f(&local)
        remap()
    }

    func retry() { Task { [repo] in _ = try? await repo.refresh() } }
    func toggleReorder() { update { $0.reordering.toggle() } }

    func move(_ id: String, by delta: Int) {
        guard let ids = state.rows?.active.map(\.id), let moved = CategoriesRowsKt.movedIds(ids: ids, id: id, delta: Int32(delta)) else { return }
        Task { [repo, toasts] in
            let r = try? await repo.reorder(ids: moved)
            if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    // MARK: Edit

    func edit(_ id: String) {
        guard let c = find(id) else { return }
        update { $0.editing = EditCategoryState(id: c.id, originalName: c.name, form: .from(c)) }
    }

    func setForm(_ form: CategoryFormState) { update { $0.editing?.form = form } }
    func closeEdit() { update { $0.editing = nil } }

    func saveEdit() {
        guard var edit = local.editing, !edit.form.saving, let original = find(edit.id) else { return }
        guard let input = edit.form.validate() else {
            update { $0.editing = edit }
            return
        }
        edit.form.saving = true
        update { $0.editing = edit }
        // An immutable Kotlin `Money` boxed as `Any`.
        nonisolated(unsafe) let budget = input.budget
        Task { [repo] in
            var steps: [() async throws -> ApiResult] = []
            if input.name != original.name { steps.append { try await repo.rename(id: original.id, name: input.name) } }
            if original.budgetChangedTo(budget: budget) { steps.append { try await repo.setBudget(id: original.id, monthlyBudget: budget) } }
            if input.rollover != original.rollover { steps.append { try await repo.setRollover(id: original.id, rollover: input.rollover) } }
            for step in steps {
                let r = try? await step()
                if let r, case .ok = onEnum(of: r) { continue }
                let error: AppError = (r.flatMap { if case .err(let e) = onEnum(of: $0) { e.error } else { nil } }) ?? AppErrorOffline.shared
                var form = self.local.editing?.form ?? edit.form
                let toast = form.failed(error, all: self.all, exceptId: original.id)
                self.update { $0.editing?.form = form }
                if let toast { self.toasts.show(toast) }
                return
            }
            self.update { $0.editing = nil }
            self.toasts.show("Saved \(input.name).")
        }
    }

    // MARK: Archive

    func archiveEditing() {
        guard let edit = local.editing else { return }
        update { $0.editing = nil }
        setArchived(edit.id, true)
    }

    func restore(_ id: String) { setArchived(id, false) }

    private func setArchived(_ id: String, _ archived: Bool, announce: Bool = true) {
        guard let name = find(id)?.name else { return }
        Task { [repo, toasts] in
            let r = try? await repo.setArchived(id: id, archived: archived)
            guard let r, case .ok = onEnum(of: r) else {
                if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) } else { toasts.show(AppErrorOffline.shared.writeMessage) }
                return
            }
            guard announce else { return }
            if archived {
                toasts.show("Archived \(name). Past transactions keep it.", undo: { [weak self] in self?.setArchived(id, false, announce: false) })
            } else {
                toasts.show("Restored \(name).")
            }
        }
    }

    // MARK: Merge

    func startMerge() {
        guard let edit = local.editing else { return }
        let options = CategoryOptionsKt.categoryOptions(categories: all, selectedId: nil, suggestedId: nil, includeUncategorized: false)
            .filter { ($0.id as String?) != edit.id }
            .map { CategoryPickOption($0) }
        update {
            $0.editing = nil
            $0.mergeSource = (edit.id, edit.originalName)
            $0.mergeOptions = options
        }
    }

    func pickMergeTarget(_ targetId: String) {
        guard let source = local.mergeSource, let target = find(targetId) else { return }
        update {
            $0.mergeSource = nil
            $0.confirmMerge = MergeConfirmState(sourceId: source.id, sourceName: source.name, targetId: target.id, targetName: target.name)
        }
    }

    func dismissMerge() {
        update {
            $0.mergeSource = nil
            $0.confirmMerge = nil
        }
    }

    func confirmMerge() {
        guard let m = local.confirmMerge else { return }
        update { $0.confirmMerge = nil }
        Task { [repo, toasts] in
            let r = try? await repo.merge(id: m.sourceId, intoId: m.targetId)
            if let r, case .ok = onEnum(of: r) {
                toasts.show("Merged \(m.sourceName) into \(m.targetName).")
            } else if let r, case .err(let e) = onEnum(of: r) {
                toasts.show(e.error.writeMessage)
            }
        }
    }
}

/// New category from Manage categories (Android `NewCategoryViewModel` without a transaction to file).
@MainActor @Observable
final class NewCategoryModel {
    var form = CategoryFormState()
    private(set) var done = false
    /// "Use Groceries": go back and open that category's editor.
    private(set) var openExistingId: String?
    private let repo: CategoriesRepository
    private let toasts: ToastCenter

    init(app: AppContainer) {
        repo = app.repos.categories
        toasts = app.toasts
    }

    func useExisting(_ id: String) { openExistingId = id }

    func save() {
        guard !form.saving, let input = form.validate() else { return }
        form.saving = true
        nonisolated(unsafe) let budget = input.budget
        Task { [repo] in
            let r = try? await repo.create(name: input.name, monthlyBudget: budget, rollover: input.rollover)
            if let r, case .ok(let ok) = onEnum(of: r) {
                self.form.saving = false
                self.done = true
                self.toasts.show("Created \((ok.value as? QsCategory)?.name ?? input.name).")
                return
            }
            let error: AppError = (r.flatMap { if case .err(let e) = onEnum(of: $0) { e.error } else { nil } }) ?? AppErrorOffline.shared
            let all = (repo.allCategories.value.value as? [QsCategory]) ?? []
            if let toast = self.form.failed(error, all: all) { self.toasts.show(toast) }
        }
    }
}
