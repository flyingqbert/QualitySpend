import SwiftUI
@preconcurrency import Shared

/// Budgets › Manage categories: its sheets, the merge confirm, and the push to New category.
struct ManageCategoriesRoute: View {
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: ManageCategoriesModel?
    @State private var newCategory = false

    var body: some View {
        Group {
            if let model {
                ManageCategoriesScreen(state: model.state, actions: .init(model, onBack: { dismiss() }, onNew: { newCategory = true }))
                    .task { await model.run() }
                    .sheet(isPresented: Binding(get: { model.state.editing != nil }, set: { if !$0 { model.closeEdit() } })) {
                        if let edit = model.state.editing { EditCategorySheet(edit: edit, model: model) }
                    }
                    .sheet(isPresented: Binding(get: { model.state.mergeSource != nil }, set: { if !$0 { model.dismissMerge() } })) {
                        if let source = model.state.mergeSource {
                            PickerSheet(title: "Merge \(source.name) into…", options: model.state.mergeOptions, onClose: model.dismissMerge) {
                                if let id = $0.id { model.pickMergeTarget(id) }
                            }
                        }
                    }
                    .alert(
                        model.state.confirmMerge.map { "Merge \($0.sourceName) into \($0.targetName)?" } ?? "",
                        isPresented: Binding(get: { model.state.confirmMerge != nil }, set: { if !$0 { model.dismissMerge() } }),
                        presenting: model.state.confirmMerge
                    ) { _ in
                        Button("Cancel", role: .cancel) { model.dismissMerge() }
                        Button("Merge", role: .destructive) { model.confirmMerge() }
                    } message: { m in
                        Text("All of its transactions and rules move to \(m.targetName) and \(m.sourceName) is removed. This can't be undone.")
                    }
                    .navigationDestination(isPresented: $newCategory) {
                        NewCategoryRoute { existingId in
                            newCategory = false
                            if let existingId { model.edit(existingId) }
                        }
                    }
            } else {
                Color.clear
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .onAppear { if model == nil { model = ManageCategoriesModel(app: app) } }
    }
}

struct ManageCategoriesActions {
    var back: () -> Void = {}
    var new: () -> Void = {}
    var retry: () -> Void = {}
    var toggleReorder: () -> Void = {}
    var move: (String, Int) -> Void = { _, _ in }
    var edit: (String) -> Void = { _ in }
    var restore: (String) -> Void = { _ in }

    init() {}

    @MainActor init(_ m: ManageCategoriesModel, onBack: @escaping () -> Void, onNew: @escaping () -> Void) {
        back = onBack
        new = onNew
        retry = m.retry
        toggleReorder = m.toggleReorder
        move = { m.move($0, by: $1) }
        edit = m.edit
        restore = m.restore
    }
}

struct ManageCategoriesScreen: View {
    let state: ManageCategoriesUiState
    let actions: ManageCategoriesActions

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Categories", onBack: actions.back) {
                if (state.rows?.active.count ?? 0) > 1 {
                    QsTextButton(text: state.reordering ? "Done" : "Reorder", action: actions.toggleReorder).padding(.trailing, QsSpacing.s)
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    HelperText(text: state.reordering ? "Use the arrows to change the order." : "Your categories, in the order they appear in pickers and on Budgets.")
                    if state.loading {
                        SkeletonList(rows: 6)
                    } else if let error = state.error {
                        ErrorState(message: error, onRetry: actions.retry)
                    } else if let rows = state.rows {
                        if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
                        SectionHeader(text: "Active")
                        QsListCard {
                            ForEach(Array(rows.active.enumerated()), id: \.element.id) { i, row in
                                if i > 0 { QsDivider() }
                                ActiveRow(row: row, reordering: state.reordering, actions: actions)
                            }
                        }
                        QsSecondaryButton(text: "New category", icon: .plus, emphasis: true, action: actions.new)
                        if !rows.archived.isEmpty {
                            SectionHeader(text: "Archived").padding(.top, QsSpacing.s)
                            QsListCard {
                                ForEach(Array(rows.archived.enumerated()), id: \.element.id) { i, row in
                                    if i > 0 { QsDivider() }
                                    ArchivedRow(row: row) { actions.restore(row.id) }
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.xl)
            }
        }
        .background(QsColors.ground)
    }
}

private struct ActiveRow: View {
    let row: ManageCategoryRow
    let reordering: Bool
    let actions: ManageCategoriesActions

    private var text: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(row.name).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
            Text(row.caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    var body: some View {
        if reordering {
            HStack(spacing: QsSpacing.s) {
                text
                QsIconButton(icon: .chevronUp, accessibilityLabel: "Move \(row.name) up", tint: row.canMoveUp ? QsColors.ink : QsColors.hairline) { actions.move(row.id, -1) }
                    .disabled(!row.canMoveUp)
                QsIconButton(icon: .chevronDown, accessibilityLabel: "Move \(row.name) down", tint: row.canMoveDown ? QsColors.ink : QsColors.hairline) { actions.move(row.id, 1) }
                    .disabled(!row.canMoveDown)
            }
            .padding(.leading, QsSpacing.l)
            .padding(.trailing, QsSpacing.xs)
            .padding(.vertical, 6)
            .frame(minHeight: 56)
        } else {
            Button { actions.edit(row.id) } label: {
                HStack(spacing: QsSpacing.s) {
                    text
                    QsIconView(.chevronRight, size: 18).foregroundStyle(QsColors.muted)
                }
                .padding(.leading, QsSpacing.l)
                .padding(.trailing, QsSpacing.m)
                .padding(.vertical, 6)
                .frame(minHeight: 56)
                .contentShape(Rectangle())
            }
            .buttonStyle(QsPressStyle())
            .accessibilityElement(children: .combine)
            .accessibilityHint("Edit \(row.name)")
            .accessibilityActions {
                if row.canMoveUp { Button("Move \(row.name) up") { actions.move(row.id, -1) } }
                if row.canMoveDown { Button("Move \(row.name) down") { actions.move(row.id, 1) } }
            }
        }
    }
}

private struct ArchivedRow: View {
    let row: ManageCategoryRow
    let onRestore: () -> Void

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 0) {
                Text(row.name).qsStyle(QsType.bodyMedium)
                Text(row.caption).qsStyle(QsType.caption)
            }
            .foregroundStyle(QsColors.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            QsTextButton(text: "Restore", accessibilityLabel: "Restore \(row.name)", action: onRestore)
        }
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, QsSpacing.xs)
        .frame(minHeight: 56)
    }
}

/// Edit sheet: the New category fields, plus Archive and Merge into….
struct EditCategorySheet: View {
    let edit: EditCategoryState
    let model: ManageCategoriesModel?

    var body: some View {
        ScrollView {
            QsSheetContent(title: "Edit category", subtitle: edit.originalName, onClose: { model?.closeEdit() }) {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    CategoryFormFields(form: Binding(get: { edit.form }, set: { model?.setForm($0) }), onSubmit: { model?.saveEdit() })
                    QsDivider()
                    VStack(alignment: .leading, spacing: 2) {
                        QsTextButton(text: "Archive category", icon: .archive) { model?.archiveEditing() }
                        InfoNote(text: "Archiving hides it from pickers and Budgets. It keeps its past transactions, and you can restore it here.", icon: .clock)
                            .padding(.leading, QsSpacing.m)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        QsTextButton(text: "Merge into…", icon: .merge) { model?.startMerge() }
                        InfoNote(text: "Moves every transaction and split line to another category, then removes this one.", icon: .split)
                            .padding(.leading, QsSpacing.m)
                    }
                }
            } footer: {
                QsPrimaryButton(text: "Save changes", loading: edit.form.saving, loadingText: "Saving…") { model?.saveEdit() }
            }
        }
        .qsSheetChrome()
    }
}

/// New category (from Manage categories): full screen, Cancel / Create category pinned at the bottom.
struct NewCategoryRoute: View {
    /// Called when done; with an id after "Use Groceries" (Manage opens that one's editor).
    let onFinish: (String?) -> Void
    @Environment(AppContainer.self) private var app
    @State private var model: NewCategoryModel?

    var body: some View {
        Group {
            if let model {
                NewCategoryScreen(model: model, onCancel: { onFinish(nil) })
                    .onChange(of: model.done) { if model.done { onFinish(nil) } }
                    .onChange(of: model.openExistingId) { if let id = model.openExistingId { onFinish(id) } }
            } else {
                Color.clear
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .onAppear { if model == nil { model = NewCategoryModel(app: app) } }
    }
}

struct NewCategoryScreen: View {
    @Bindable var model: NewCategoryModel
    let onCancel: () -> Void
    var autoFocus = true
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "New category", onBack: onCancel, backLabel: "Cancel") { EmptyView() }
            ScrollView {
                CategoryFormFields(form: $model.form, onSubmit: model.save, onUseExisting: model.useExisting, autoFocusName: autoFocus)
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.vertical, QsSpacing.s)
            }
        }
        .background(QsColors.ground)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            let stacked = typeSize.isLargeFontScale
            let layout = stacked ? AnyLayout(VStackLayout(spacing: QsSpacing.s)) : AnyLayout(QsWeightedRow(weights: [1, 2]))
            layout {
                if stacked { create }
                QsSecondaryButton(text: "Cancel", size: .large, action: onCancel)
                if !stacked { create }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.vertical, QsSpacing.m)
            .background(QsColors.surface)
            .overlay(alignment: .top) { QsDivider() }
            .qsToastsStayAbove()
        }
    }

    private var create: some View {
        QsPrimaryButton(text: "Create category", loading: model.form.saving, loadingText: "Creating…", action: model.save)
            .disabled(model.form.nameError != nil)
    }
}
