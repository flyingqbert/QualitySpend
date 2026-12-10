import SwiftUI
@preconcurrency import Shared

/// Budgets › Saving: one progress row per active / reached goal, "Completed goals  N", then "+ New goal".
struct SavingSection: View {
    let state: GoalsUiState
    var model: GoalsModel? = nil

    var body: some View {
        if let error = state.error {
            InlineErrorBanner(message: error, onRetry: { model?.retry() })
        } else if !state.loaded {
            SkeletonList(rows: 2)
        } else {
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                QsListCard {
                    ForEach(state.rows, id: \.id) { row in
                        GoalProgressRow(row: row, onOpen: { model?.open($0) })
                        QsDivider()
                    }
                    if !state.completed.isEmpty {
                        NavigationRow(title: "Completed goals", icon: .checkCircle, trailing: "\(state.completed.count)") { model?.openCompleted() }
                        QsDivider()
                    }
                    NavigationRow(title: "New goal", icon: .plus, showChevron: false, accent: true) { model?.newGoal() }
                }
                .accessibilityElement(children: .contain)
                .accessibilityLabel("Savings goals")
                if state.rows.isEmpty { HelperText(text: "Save toward something bigger. \(GoalForm.onPaper)") }
            }
        }
    }
}

struct GoalProgressRow: View {
    let row: GoalRow
    let onOpen: (String) -> Void

    var body: some View {
        BudgetProgressRow(model: row.model, onTap: { onOpen(row.id) }, tapHint: "Open \(row.model.categoryName)")
    }
}

extension View {
    /// Every goal sheet, its delete confirm and the "goal reached" haptic (Budgets › Saving and Overview).
    func goalSheets(_ model: GoalsModel) -> some View {
        qsSheet(isPresented: Binding(get: { model.state.sheet != nil }, set: { if !$0 { model.dismissAll() } })) {
            GoalSheetHost(model: model)
        }
        .sensoryFeedback(.success, trigger: model.state.reachedCount)
    }
}

/// The sheet's content follows the model: one sheet, so opening Edit from a goal swaps what's inside.
private struct GoalSheetHost: View {
    let model: GoalsModel
    @Environment(AppContainer.self) private var app

    var body: some View {
        Group {
            switch model.state.sheet {
            case .detail(let d): GoalDetailSheet(detail: d, model: model)
            case .editor(let e): GoalEditorSheet(editor: e, model: model, linkPreparing: app.plaid.preparing != nil)
            case .paycheck(let p): PaycheckPickerSheet(picker: p, model: model).interactiveDismissDisabled()
            case .money(let m): GoalMoneySheet(money: m, model: model)
            case .entry(let row, let name): GoalEntrySheet(row: row, goalName: name, model: model)
            case .completed(let rows): CompletedGoalsSheet(rows: rows, model: model)
            case nil: Color.clear.frame(height: 1)
            }
        }
        .alert(
            model.state.confirmDelete.map { "Delete \($0.name)?" } ?? "",
            isPresented: Binding(get: { model.state.confirmDelete != nil }, set: { if !$0 { model.dismissDelete() } }),
            presenting: model.state.confirmDelete
        ) { _ in
            Button("Cancel", role: .cancel) { model.dismissDelete() }
            Button("Delete", role: .destructive) { model.confirmDeletion() }
        } message: { Text($0.message) }
    }
}

/// Completed goals: tap one for its sheet (and Reopen).
struct CompletedGoalsSheet: View {
    let rows: [GoalRow]
    var model: GoalsModel? = nil

    var body: some View {
        QsSheetContent(title: "Completed goals", onClose: { model?.closeSheet() }) {
            QsListCard {
                ForEach(Array(rows.enumerated()), id: \.element.id) { i, row in
                    GoalProgressRow(row: row, onOpen: { model?.open($0) })
                    if i < rows.count - 1 { QsDivider() }
                }
            }
        }
    }
}

/// One history line: what it was, and "Remove this entry" (undoable from the message).
struct GoalEntrySheet: View {
    let row: HistoryRow
    let goalName: String
    var model: GoalsModel? = nil

    var body: some View {
        QsSheetContent(title: "\(row.title) \(row.amount)", subtitle: row.caption, onClose: { model?.closeSheet() }) {
            QsListCard {
                NavigationRow(
                    title: "Remove this entry", subtitle: "Takes it out of what's saved for \(goalName). You can undo this.",
                    icon: .trash, showChevron: false
                ) { model?.removeEntry() }
            }
        }
    }
}

/// Add money / Take money out: amount + optional note.
struct GoalMoneySheet: View {
    let money: GoalMoneyState
    var model: GoalsModel? = nil
    @FocusState private var amountFocused: Bool

    var body: some View {
        QsSheetContent(
            title: money.takeOut ? "Take money out of \(money.goalName)" : "Add money to \(money.goalName)",
            onClose: { model?.closeSheet() }
        ) {
            VStack(alignment: .leading, spacing: 6) {
                QsTextField(
                    label: "Amount", text: Binding(get: { money.amountText }, set: { model?.editMoney(amount: $0) }),
                    error: money.error, keyboard: .decimalPad, prefix: "$"
                )
                .focused($amountFocused)
                if money.error == nil { HelperText(text: money.takeOut ? "You have \(money.savedText) set aside." : GoalForm.onPaper) }
                if money.takeOut {
                    QsTextButton(text: "Take out all \(money.savedText)") { model?.takeOutAll() }.fixedSize().padding(.leading, -QsSpacing.m)
                }
            }
            QsTextField(
                label: "Note (optional)", text: Binding(get: { money.note }, set: { model?.editMoney(note: $0) }),
                placeholder: "e.g. Work bonus",
                // Done saves like the button once the amount is good; otherwise it only hides the keyboard.
                onSubmit: { if money.amountLabel != nil { model?.saveMoney() } }
            )
        } footer: {
            QsPrimaryButton(text: buttonText, loading: money.saving, loadingText: "Saving…") { model?.saveMoney() }
        }
        .selectsTextOnFirstFocus()
        .onAppear { if model != nil { amountFocused = true } }
    }

    private var buttonText: String {
        switch (money.takeOut, money.amountLabel) {
        case (true, let a?): "Take out \(a)"
        case (false, let a?): "Add \(a)"
        case (true, nil): "Take money out"
        case (false, nil): "Add money"
        }
    }
}
