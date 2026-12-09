import SwiftUI
@preconcurrency import Shared

/// Owns the detail model for as long as the screen is pushed; pops when the review queue runs out.
struct TransactionDetailRoute: View {
    let id: String
    var fromReview = false
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: TransactionDetailModel?

    var body: some View {
        Group {
            if let model {
                TransactionDetailScreen(model: model, onBack: { dismiss() })
                    .task { await model.run() }
                    .onChange(of: model.finished) { if model.finished { dismiss() } }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = TransactionDetailModel(app: app, id: id) } }
        .toolbar(.hidden, for: .navigationBar)
    }
}

/// m-txn-detail.
struct TransactionDetailScreen: View {
    @Bindable var model: TransactionDetailModel
    let onBack: () -> Void

    var body: some View {
        TransactionDetailContent(state: model.state, actions: .init(model), onBack: onBack)
            .sheet(isPresented: $model.categoryPickerOpen) {
                AllCategoriesSheet(options: model.state.allCategoryOptions, onPick: { model.pickCategory($0) },
                                   onNewCategory: model.openNewCategory, onClose: { model.categoryPickerOpen = false })
            }
            .sheet(isPresented: Binding(get: { model.newCategory != nil }, set: { if !$0 { model.newCategory = nil } })) {
                NewCategorySheet(form: Binding(get: { model.newCategory ?? NewCategoryForm() }, set: { model.newCategory = $0 }),
                                 onSave: model.saveNewCategory, onClose: { model.newCategory = nil })
            }
            .sheet(isPresented: Binding(get: { model.newLabel != nil }, set: { if !$0 { model.newLabel = nil } })) {
                NewLabelSheet(text: Binding(get: { model.newLabel ?? "" }, set: { model.newLabel = $0 }),
                              onSave: model.saveNewLabel, onClose: { model.newLabel = nil })
            }
    }
}

struct DetailActions {
    var pickCategory: (String?) -> Void = { _ in }
    var markReviewed: () -> Void = {}
    var setAlwaysRule: (Bool) -> Void = { _ in }
    var openCategoryPicker: () -> Void = {}
    var openNewCategory: () -> Void = {}
    var toggleLabel: (String) -> Void = { _ in }
    var openNewLabel: () -> Void = {}
    var noteChanged: (String) -> Void = { _ in }
    var saveNote: () -> Void = {}
    var retry: () -> Void = {}

    init() {}

    @MainActor init(_ m: TransactionDetailModel) {
        pickCategory = m.pickCategory
        markReviewed = m.markReviewed
        setAlwaysRule = m.setAlwaysRule
        openCategoryPicker = { m.categoryPickerOpen = true }
        openNewCategory = m.openNewCategory
        toggleLabel = m.toggleLabel
        openNewLabel = { m.newLabel = "" }
        noteChanged = m.noteChanged
        saveNote = m.saveNote
        retry = m.retry
    }
}

/// Stateless content (snapshots draw this from fake data).
struct TransactionDetailContent: View {
    let state: TransactionDetailUiState
    var actions = DetailActions()
    var onBack: () -> Void = {}

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Transaction", onBack: onBack, backLabel: "Back to transactions") {
                if state.needsReview { NeedsReviewChip(large: true).padding(.trailing, QsSpacing.m) }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    if state.loading {
                        SkeletonList(rows: 4)
                    } else if let error = state.error {
                        ErrorState(message: error, onRetry: actions.retry)
                    } else {
                        DetailBody(state: state, actions: actions)
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.xl)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .qsScreenBackground()
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if state.needsReview && !state.loading {
                VStack(spacing: 6) {
                    QsPrimaryButton(text: "Mark reviewed", icon: .check) {
                        UINotificationFeedbackGenerator().notificationOccurred(.success)
                        actions.markReviewed()
                    }
                    Text(state.nextLine).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        .multilineTextAlignment(.center).frame(maxWidth: .infinity)
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.vertical, QsSpacing.m)
                .background(QsColors.surface)
                .overlay(alignment: .top) { QsDivider() }
            }
        }
    }
}

private struct DetailBody: View {
    let state: TransactionDetailUiState
    let actions: DetailActions
    @State private var note = ""

    var body: some View {
        // Summary
        QsCard {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline, spacing: QsSpacing.m) {
                    Text(state.merchant).qsStyle(QsType.detailTitle).foregroundStyle(QsColors.ink)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    MoneyText(text: state.amount, style: QsType.detailTitle, muted: state.pending)
                }
                HStack(spacing: QsSpacing.s) {
                    Text(state.meta + " · " + (state.pending ? "Pending" : "Posted")).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    if state.pending { PendingChip() }
                }
            }
            .accessibilityElement(children: .combine)
        }
        // QsCategory: a tap files it; Mark reviewed then confirms and moves on.
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            HStack {
                FieldLabel(text: "Category").accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, alignment: .leading)
                if let source = state.categorySource { Text(source).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
            }
            if state.isSplit {
                QsListCard {
                    ForEach(Array(state.splitLines.enumerated()), id: \.offset) { _, line in
                        HStack {
                            Text(line.name).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                            MoneyText(text: line.amount)
                        }
                        .padding(.horizontal, QsSpacing.l)
                        .frame(minHeight: QsSpacing.touchTarget)
                        .accessibilityElement(children: .combine)
                        QsDivider()
                    }
                    NavigationLink(value: SplitRoute(id: state.id)) { navRow(title: "Edit split", icon: .split) }.buttonStyle(QsPressStyle())
                }
            } else {
                if state.needsReview {
                    Text("Tap a category to file it, then Mark reviewed.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                // Above the list: it rides along with the next pick.
                if let rule = state.ruleText {
                    QsCheckboxRow(text: rule, checked: state.alwaysRule, description: "Creates a rule for future purchases. Manage it in Rules.", onChange: actions.setAlwaysRule)
                }
                PickerList(options: state.categoryOptions, onPick: { o in
                    UISelectionFeedbackGenerator().selectionChanged()
                    actions.pickCategory(o.id)
                }) {
                    if state.hasMoreCategories {
                        NavigationRow(title: "More categories…", action: actions.openCategoryPicker)
                        QsDivider()
                    }
                    NavigationRow(title: "New category", icon: .plus, showChevron: false, accent: true, action: actions.openNewCategory)
                }
            }
            if let over = state.overBudgetNote { OverByText(text: over, style: QsType.caption) }
        }
        // Labels
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            FieldLabel(text: "Labels").accessibilityAddTraits(.isHeader)
            ChipFlow(spacing: QsSpacing.s) {
                ForEach(state.labels, id: \.id) { l in
                    QsToggleChip(text: l.name, checked: l.checked) { _ in actions.toggleLabel(l.id) }
                }
                QsAddChip(text: "Add label", action: actions.openNewLabel)
            }
        }
        // Split entry; "Paid from savings" shows here (changing it arrives with Goals).
        if !state.isSplit || state.paidFrom != nil {
            QsListCard {
                if !state.isSplit {
                    NavigationLink(value: SplitRoute(id: state.id)) {
                        navRow(title: "Split transaction", subtitle: "Divide \(state.amount) across categories", icon: .split)
                    }
                    .buttonStyle(QsPressStyle())
                    if state.paidFrom != nil { QsDivider() }
                }
                if let paid = state.paidFrom {
                    HStack(spacing: QsSpacing.m) {
                        QsIconView(.savings).foregroundStyle(QsColors.ink)
                        VStack(alignment: .leading, spacing: 0) {
                            Text(paid.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                            Text("\(paid.amount) · Left out of budgets").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, QsSpacing.l)
                    .frame(minHeight: 56)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(paid.accessibility)
                }
            }
        }
        // Note
        QsTextField(label: "Note", text: Binding(get: { state.note }, set: { actions.noteChanged($0) }), placeholder: "Add a note (optional)", onSubmit: actions.saveNote)
    }

    private func navRow(title: String, subtitle: String? = nil, icon: QsIcon) -> some View {
        HStack(spacing: QsSpacing.m) {
            QsIconView(icon).foregroundStyle(QsColors.muted)
            VStack(alignment: .leading, spacing: 0) {
                Text(title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            QsIconView(.chevronRight, size: 18).foregroundStyle(QsColors.muted)
        }
        .padding(.horizontal, QsSpacing.l)
        .padding(.vertical, QsSpacing.s)
        .frame(minHeight: QsSpacing.touchTarget)
        .contentShape(Rectangle())
    }
}

// MARK: Sheets

/// "More categories…": every category; a tap files it, like the inline list.
struct AllCategoriesSheet: View {
    let options: [CategoryPickOption]
    let onPick: (String?) -> Void
    let onNewCategory: () -> Void
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: "All categories", onClose: onClose) {
                PickerList(options: options, onPick: { onPick($0.id) }) {
                    NavigationRow(title: "New category", icon: .plus, showChevron: false, accent: true, action: onNewCategory)
                }
            }
        }
        .qsSheetChrome()
    }
}

/// New category while categorizing: name, then track only (default) or a monthly budget. Saving files the transaction.
struct NewCategorySheet: View {
    @Binding var form: NewCategoryForm
    let onSave: () -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: "New category", onClose: onClose) {
            QsTextField(label: "Name", text: Binding(get: { form.name }, set: { form.name = $0; form.nameError = nil }),
                        placeholder: "e.g. Pets", error: form.nameError, autocapitalization: .words, onSubmit: onSave)
            VStack(alignment: .leading, spacing: 0) {
                FieldLabel(text: "Monthly budget")
                QsListCard {
                    OptionRow(title: "No budget (track only)", selected: form.noBudget) { form.noBudget = true; form.budgetError = nil }
                    QsDivider()
                    OptionRow(title: "Set a monthly budget", selected: !form.noBudget) { form.noBudget = false }
                }
                .padding(.top, QsSpacing.s)
            }
            if !form.noBudget {
                QsTextField(label: "Amount per month", text: Binding(get: { form.budgetText }, set: { form.budgetText = $0; form.budgetError = nil }),
                            placeholder: "$0", error: form.budgetError, keyboard: .decimalPad)
            }
        } footer: {
            QsPrimaryButton(text: "Create and file", loading: form.saving, loadingText: "Creating…", action: onSave)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(QsColors.ground)
    }
}

/// New label: a name, then "Add label" (it's added to this transaction too).
struct NewLabelSheet: View {
    @Binding var text: String
    let onSave: () -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: "New label", onClose: onClose) {
            QsTextField(label: "Label name", text: $text, placeholder: "e.g. Reimbursable", autocapitalization: .words) {
                if !text.trimmingCharacters(in: .whitespaces).isEmpty { onSave() }
            }
        } footer: {
            QsPrimaryButton(text: "Add label", action: onSave)
                .disabled(text.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        .presentationDetents([.height(260)])
        .presentationDragIndicator(.visible)
        .presentationBackground(QsColors.ground)
    }
}
