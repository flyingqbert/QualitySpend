import SwiftUI
@preconcurrency import Shared

/// Accounts › Rules: the list, its editor sheet and the delete confirm.
struct RulesRoute: View {
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: RulesModel?

    var body: some View {
        Group {
            if let model {
                RulesScreen(state: model.state, actions: .init(model, onBack: { dismiss() }))
                    .task { await model.run() }
                    .sheet(isPresented: Binding(get: { model.state.editor != nil }, set: { if !$0 { model.dismiss() } })) {
                        if let e = model.state.editor {
                            RuleEditorSheet(editor: e, state: model.state, model: model)
                                .alert("Delete this rule?", isPresented: Binding(get: { e.confirmDelete }, set: { if !$0 { model.cancelDelete() } })) {
                                    Button("Cancel", role: .cancel) { model.cancelDelete() }
                                    Button("Delete rule", role: .destructive) { model.confirmDelete() }
                                } message: {
                                    Text("\(e.value.isEmpty ? "…" : e.value) will stop being filed automatically. Transactions it already filed keep their category.")
                                }
                        }
                    }
            } else {
                Color.clear
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .onAppear { if model == nil { model = RulesModel(app: app) } }
    }
}

struct RulesActions {
    var back: () -> Void = {}
    var retry: () -> Void = {}
    var toggleReorder: () -> Void = {}
    var move: (String, Int) -> Void = { _, _ in }
    var setEnabled: (String, Bool) -> Void = { _, _ in }
    var add: () -> Void = {}
    var edit: (String) -> Void = { _ in }
    var runAll: () -> Void = {}
    var search: (String) -> Void = { _ in }

    init() {}

    @MainActor init(_ m: RulesModel, onBack: @escaping () -> Void) {
        back = onBack
        retry = m.retry
        toggleReorder = m.toggleReorder
        move = { m.move($0, by: $1) }
        setEnabled = m.setEnabled
        add = m.add
        edit = m.edit
        runAll = m.runAll
        search = m.search
    }
}

struct RulesScreen: View {
    let state: RulesUiState
    let actions: RulesActions

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Rules", onBack: actions.back, backLabel: "Back to accounts") {
                // Reordering a filtered list would hide where a rule lands, so Reorder waits for a cleared search.
                if state.rows.count > 1 && !state.searching {
                    QsTextButton(text: state.reordering ? "Done" : "Reorder", action: actions.toggleReorder).padding(.trailing, QsSpacing.s)
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    if state.showsSearch && state.error == nil {
                        QsSearchField(text: Binding(get: { state.query }, set: actions.search), placeholder: "Search rule, category or label", label: "Search rules")
                    }
                    HelperText(text: "Rules run on the server for every new transaction, so they apply on all your devices. Top to bottom; the first match wins. Transactions a rule files skip review.")
                    if state.loading {
                        SkeletonList(rows: 3)
                    } else if let error = state.error {
                        ErrorState(message: error, onRetry: actions.retry)
                    } else if state.rows.isEmpty {
                        EmptyState(
                            title: "No rules yet",
                            message: "Rules file new purchases for you, like “Merchant contains Costco → Groceries”.",
                            icon: .rules, actionLabel: "Add rule", onAction: actions.add
                        )
                    } else {
                        if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
                        let shown = state.shownRows
                        if state.searching && !shown.isEmpty {
                            Text("Showing \(shown.count) of \(state.rows.count) rules")
                                .qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                        }
                        if shown.isEmpty {
                            EmptyState(
                                title: "No rules match",
                                message: "No rule’s text, category or labels contain “\(state.query.trimmingCharacters(in: .whitespaces))”.",
                                icon: .search, actionLabel: "Clear search", onAction: { actions.search("") }
                            )
                        } else {
                            QsListCard {
                                ForEach(Array(shown.enumerated()), id: \.element.id) { i, row in
                                    if i > 0 { QsDivider() }
                                    RuleRow(rule: row, numberWidth: "\(state.rows.count)", reordering: state.reordering, actions: actions)
                                }
                            }
                            .accessibilityElement(children: .contain)
                            .accessibilityLabel("Rules, in the order they run")
                        }
                        QsSecondaryButton(text: "Add rule", icon: .plus, emphasis: true, action: actions.add)
                        // Run all rules runs every rule, not just the ones a search shows, so it waits for a cleared search.
                        if !state.searching {
                            QsSecondaryButton(text: "Run all rules", icon: .sync, loading: state.runningAll, loadingText: "Running rules…", action: actions.runAll)
                            HelperText(text: "Re-files every transaction you haven’t categorized by hand.")
                            HelperText(text: "Checking “Always categorize” on a transaction adds a rule here too.")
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

private struct RuleRow: View {
    let rule: RuleRowModel
    /// The widest number ("24"): every number gets its width so rows line up.
    let numberWidth: String
    let reordering: Bool
    let actions: RulesActions

    private var target: String { rule.categoryName ?? (rule.labels.isEmpty ? "No category" : rule.labels.joined(separator: ", ")) }
    private var name: String { "Rule \(rule.number): \(rule.condition) to \(target)" }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: QsSpacing.s) {
            Text(numberWidth).hidden().overlay(alignment: .trailing) { Text("\(rule.number)") }
                .qsStyle(QsType.captionStrong).foregroundStyle(QsColors.muted).monospacedDigit()
                .accessibilityHidden(true)
            Button { actions.edit(rule.id) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(rule.condition).qsStyle(QsType.bodyMedium).foregroundStyle(rule.enabled ? QsColors.ink : QsColors.muted)
                    ChipFlow(spacing: 6) {
                        QsIconView(.arrowRight, size: 16).foregroundStyle(QsColors.muted)
                        Text(rule.categoryName ?? "No category").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                        ForEach(rule.labels, id: \.self) { NeutralChip(text: $0, icon: .tag) }
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(reordering)
            .accessibilityElement(children: .combine)
            .accessibilityHint(reordering ? "" : "Edit rule \(rule.number)")
            .accessibilityActions {
                if rule.canMoveUp { Button("Move up") { actions.move(rule.id, -1) } }
                if rule.canMoveDown { Button("Move down") { actions.move(rule.id, 1) } }
            }
            if reordering {
                QsIconButton(icon: .chevronUp, accessibilityLabel: "Move \(name) up", tint: rule.canMoveUp ? QsColors.ink : QsColors.hairline) { actions.move(rule.id, -1) }
                    .disabled(!rule.canMoveUp)
                QsIconButton(icon: .chevronDown, accessibilityLabel: "Move \(name) down", tint: rule.canMoveDown ? QsColors.ink : QsColors.hairline) { actions.move(rule.id, 1) }
                    .disabled(!rule.canMoveDown)
            } else {
                Toggle(name, isOn: Binding(get: { rule.enabled }, set: { actions.setEnabled(rule.id, $0) }))
                    .labelsHidden()
                    .tint(QsColors.accent)
                    .alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + 6 }
                QsIconButton(icon: .edit, accessibilityLabel: "Edit rule \(rule.number)", tint: QsColors.muted) { actions.edit(rule.id) }
                    .alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + 6 }
            }
        }
        .padding(.leading, QsSpacing.m)
        .padding(.trailing, QsSpacing.xs)
        .padding(.vertical, QsSpacing.s)
        .frame(minHeight: 64)
    }
}

/// Add / edit rule: When <field> <condition> <value> → Then <category> + <labels>; on/off; apply to past.
struct RuleEditorSheet: View {
    let editor: RuleEditor
    let state: RulesUiState
    let model: RulesModel?
    /// The category list is its own step inside the sheet, so the editor stays one screen tall.
    @State private var pickingCategory = false
    @FocusState private var valueFocused: Bool

    private func change(_ f: (inout RuleEditor) -> Void) {
        var e = editor
        f(&e)
        model?.change(e)
    }

    var body: some View {
        ScrollView {
            if pickingCategory { categoryStep } else { form }
        }
        .qsSheetChrome()
        .onAppear { if editor.ruleId == nil && editor.value.isEmpty && editor.field != .account { valueFocused = true } }
    }

    private var categoryStep: some View {
        let options = CategoryOptionsKt.categoryOptions(categories: state.categories, selectedId: editor.categoryId, suggestedId: nil, includeUncategorized: false)
            .map { CategoryPickOption($0) } + [CategoryPickOption(id: nil, key: "∅", name: "No category", selected: editor.categoryId == nil)]
        return QsSheetContent(title: "Choose category", onClose: { pickingCategory = false }) {
            PickerList(options: options) { o in
                change { $0.categoryId = o.id }
                pickingCategory = false
            }
        }
    }

    private var form: some View {
        QsSheetContent(title: editor.ruleId == nil ? "New rule" : "Edit rule", onClose: { model?.dismiss() }) {
            VStack(alignment: .leading, spacing: QsSpacing.l) {
                Text("When").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 6) {
                    FieldLabel(text: "Field")
                    ChipFlow(spacing: QsSpacing.s) {
                        ForEach(RuleField.allCases, id: \.self) { f in
                            QsFilterChip(text: f.label, selected: editor.field == f) { change { $0.field = f } }
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 6) {
                    FieldLabel(text: "Condition")
                    ChipFlow(spacing: QsSpacing.s) {
                        ForEach(editor.field.operators(), id: \.self) { op in
                            QsFilterChip(text: op.label, selected: editor.op == op) { change { $0.op = op } }
                        }
                    }
                }
                if editor.field == .account {
                    VStack(alignment: .leading, spacing: 6) {
                        FieldLabel(text: "Account")
                        PickerList(options: state.accounts.map { PickOption<String>(id: $0.id, key: $0.id, name: $0.displayName, selected: $0.id == editor.value) }) { o in
                            change { $0.value = o.id }
                        }
                        if let err = editor.valueError { FieldError(text: err) }
                    }
                } else {
                    QsTextField(
                        label: "Value",
                        text: Binding(get: { editor.value }, set: { v in change { $0.value = v } }),
                        placeholder: editor.field == .amount ? "0.00" : "e.g. Costco",
                        error: editor.valueError,
                        keyboard: editor.field == .amount ? .decimalPad : .default,
                        autocapitalization: .never, autocorrect: false,
                        onSubmit: { if editor.canSave { model?.save() } },
                        prefix: editor.field == .amount ? "$" : nil
                    )
                    .focused($valueFocused)
                }
                QsDivider()
                Text("Then").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 6) {
                    FieldLabel(text: "Categorize as")
                    QsListCard {
                        NavigationRow(title: state.categories.first { $0.id == editor.categoryId }?.name ?? "No category") { pickingCategory = true }
                            .accessibilityLabel("Categorize as, \(state.categories.first { $0.id == editor.categoryId }?.name ?? "No category")")
                    }
                }
                VStack(alignment: .leading, spacing: 6) {
                    FieldLabel(text: "Add labels")
                    ChipFlow(spacing: QsSpacing.s) {
                        ForEach(state.labels, id: \.id) { l in
                            QsToggleChip(text: l.name, checked: editor.labelIds.contains(l.id)) { on in
                                change { $0.labelIds = on ? $0.labelIds + [l.id] : $0.labelIds.filter { $0 != l.id } }
                            }
                        }
                    }
                    if let err = editor.thenError { FieldError(text: err) }
                }
                QsDivider()
                QsCard {
                    Toggle(isOn: Binding(get: { editor.enabled }, set: { v in change { $0.enabled = v } })) {
                        Text("Rule is on").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    }
                    .tint(QsColors.accent)
                    .frame(minHeight: QsSpacing.touchTarget)
                    .padding(.vertical, QsSpacing.xs)
                    QsDivider()
                    Toggle(isOn: Binding(get: { editor.applyToPast }, set: { v in change { $0.applyToPast = v } })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Apply to past transactions").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                            Text("Also re-file matching transactions you already have.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        }
                    }
                    .tint(QsColors.accent)
                    .frame(minHeight: QsSpacing.touchTarget)
                    .padding(.vertical, QsSpacing.xs)
                }
            }
        } footer: {
            VStack(spacing: QsSpacing.xs) {
                QsPrimaryButton(text: "Save rule", loading: editor.saving, loadingText: "Saving…") { model?.save() }
                if editor.ruleId != nil {
                    QsTextButton(text: "Delete rule", icon: .trash, muted: true) { model?.requestDelete() }
                }
            }
        }
    }
}
