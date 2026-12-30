import SwiftUI
@preconcurrency import Shared

/// What selecting's sheet can ask for.
struct BulkSheetActions {
    var apply: (BulkChange) -> Void = { _ in }
    var open: (BulkSheet) -> Void = { _ in }
    var close: () -> Void = {}
    var editNewCategory: (NewCategoryForm) -> Void = { _ in }
    var saveNewCategory: () -> Void = {}
    var editNewLabel: (String) -> Void = { _ in }
    var saveNewLabel: () -> Void = {}

    @MainActor init(_ m: TransactionsModel) {
        apply = {
            UISelectionFeedbackGenerator().selectionChanged()
            m.applyBulk($0)
        }
        open = m.openBulkSheet
        close = m.closeBulkSheet
        editNewCategory = m.editNewCategory
        saveNewCategory = m.saveNewCategory
        editNewLabel = m.editNewLabel
        saveNewLabel = m.saveNewLabel
    }

    init() {}
}

/// Selecting's one sheet (its content swaps, no sheet over a sheet). A tap on a category or label applies it to every ticked
/// row at once.
struct BulkSheetContent: View {
    let state: BulkSheetState
    var actions = BulkSheetActions()

    var body: some View {
        switch state.sheet {
        case .category:
            QsSheetContent(title: BulkDisplay.shared.SET_CATEGORY, subtitle: state.view.categorySubtitle, onClose: actions.close) {
                PickerList(options: state.categories, onPick: { o in
                    if let id = o.id { actions.apply(BulkChangeSetCategory(categoryId: id)) }
                }) {
                    NavigationRow(title: "New category", icon: .plus, showChevron: false, accent: true) { actions.open(.newCategory()) }
                }
            }
        case .labels: labels
        case .newCategory(let form):
            NewCategorySheet(
                form: Binding(get: { form }, set: { actions.editNewCategory($0) }), presented: false,
                onUseExisting: { actions.apply(BulkChangeSetCategory(categoryId: $0)) },
                onSave: actions.saveNewCategory, onClose: actions.close
            )
        case .newLabel(let text, let saving):
            NewLabelSheet(
                text: Binding(get: { text }, set: { actions.editNewLabel($0) }), saving: saving, savingText: "Creating…", presented: false,
                onSave: actions.saveNewLabel, onClose: actions.close
            )
        }
    }

    /// Labels to add, then the ones the ticked rows carry, to remove. One label can be in both, so each row says which it is.
    private var labels: some View {
        QsSheetContent(title: BulkDisplay.shared.LABELS, subtitle: state.view.labelsSubtitle, onClose: actions.close) {
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                SectionHeader(text: BulkDisplay.shared.ADD_LABEL)
                QsListCard {
                    ForEach(state.view.addLabels, id: \.id) { l in
                        NavigationRow(title: l.name, icon: .tag, showChevron: false, accessibilityLabel: BulkDisplay.shared.addLabelSpoken(labelName: l.name)) {
                            actions.apply(BulkChangeAddLabel(labelId: l.id))
                        }
                        QsDivider()
                    }
                    NavigationRow(title: "New label", icon: .plus, showChevron: false, accent: true) { actions.open(.newLabel()) }
                }
                let remove = state.view.removeLabels
                if !remove.isEmpty {
                    SectionHeader(text: BulkDisplay.shared.REMOVE_LABEL).padding(.top, QsSpacing.s)
                    QsListCard {
                        ForEach(Array(remove.enumerated()), id: \.element.id) { i, l in
                            NavigationRow(title: l.name, icon: .close, showChevron: false, accessibilityLabel: BulkDisplay.shared.removeLabelSpoken(labelName: l.name)) {
                                actions.apply(BulkChangeRemoveLabel(labelId: l.id))
                            }
                            if i < remove.count - 1 { QsDivider() }
                        }
                    }
                }
            }
        }
    }
}
