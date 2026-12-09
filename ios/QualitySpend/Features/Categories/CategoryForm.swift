import SwiftUI
@preconcurrency import Shared

/// The New / Edit category form (Android `CategoryForm`): name, a monthly budget or "No budget (track only)", rollover.
struct CategoryFormState: Equatable {
    var name = ""
    var budgetText = ""
    var noBudget = false
    var rollover = false
    var nameError: String?
    var budgetError: String?
    var saving = false
    /// The active category the name duplicates: offered as "Use Groceries" under the name error.
    var existingId: String?
    var existingName: String?

    /// A blank amount means track only.
    var trackOnly: Bool { noBudget || budgetText.trimmingCharacters(in: .whitespaces).isEmpty }

    static func from(_ c: QsCategory) -> CategoryFormState {
        CategoryFormState(name: c.name, budgetText: c.budgetInputText, noBudget: c.budgetInputText.isEmpty, rollover: c.rollover)
    }

    /// What a valid form saves: the trimmed name, the budget (nil = track only, `Money` as `Any`), rollover.
    struct Input {
        let name: String
        let budget: Any?
        let rollover: Bool
    }

    /// Sets the field errors; returns the input when the form is valid.
    mutating func validate() -> Input? {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        nameError = trimmed.isEmpty ? "Give the category a name." : nil
        let parsed: BudgetInput = noBudget ? BudgetInputNoBudget.shared : BudgetInputCompanion.shared.parse(text: budgetText)
        budgetError = parsed is BudgetInputInvalid ? "Enter an amount like 250 or 49.99." : nil
        guard nameError == nil, budgetError == nil else { return nil }
        let budget = parsed.moneyOrNull
        return Input(name: trimmed, budget: budget, rollover: rollover && budget != nil)
    }

    /// After a failed save: name errors go under Name (a duplicate also points at the category it matches).
    /// Returns the message for a toast when the error isn't about the name.
    mutating func failed(_ error: AppError, all: [QsCategory], exceptId: String? = nil) -> String? {
        saving = false
        guard error is AppErrorDuplicateName || error is AppErrorValidation else { return error.writeMessage }
        nameError = error.writeMessage
        if error is AppErrorDuplicateName, let c = CategoriesRowsKt.activeNameClash(all, name: name, exceptId: exceptId) {
            existingId = c.id
            existingName = c.name
        }
        return nil
    }
}

/// The form's fields. The budget choice is a radio group (amount vs track only); rollover only shows with a budget.
struct CategoryFormFields: View {
    @Binding var form: CategoryFormState
    let onSubmit: () -> Void
    var onUseExisting: ((String) -> Void)? = nil
    var autoFocusName = false
    @FocusState private var nameFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.l) {
            VStack(alignment: .leading, spacing: 0) {
                QsTextField(
                    label: "Name",
                    text: Binding(get: { form.name }, set: { form.name = $0; form.nameError = nil; form.existingId = nil; form.existingName = nil }),
                    placeholder: "e.g. Pets", error: form.nameError, autocapitalization: .words,
                    submitLabel: form.noBudget ? .done : .next,
                    onSubmit: { if form.noBudget { onSubmit() } }
                )
                .focused($nameFocused)
                if let id = form.existingId, let name = form.existingName, form.nameError != nil, let onUseExisting {
                    QsTextButton(text: "Use \(name)") { onUseExisting(id) }
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                FieldLabel(text: "Monthly budget")
                QsListCard {
                    BudgetChoice(title: "Monthly budget", hint: "Counts toward your monthly total", selected: !form.trackOnly) { form.noBudget = false }
                    QsTextField(
                        label: "Monthly budget",
                        text: Binding(get: { form.budgetText }, set: { form.budgetText = $0; form.noBudget = false; form.budgetError = nil }),
                        placeholder: "No budget", error: form.budgetError, keyboard: .decimalPad,
                        onSubmit: onSubmit, showLabel: false, prefix: "$"
                    )
                    .padding(.leading, 56)
                    .padding(.trailing, QsSpacing.l)
                    .padding(.bottom, QsSpacing.m)
                    QsDivider()
                    BudgetChoice(title: "No budget (track only)", hint: "Spending shows up, but not in your total", selected: form.trackOnly) {
                        form.noBudget = true
                        form.budgetText = ""
                        form.budgetError = nil
                    }
                }
            }
            if !form.trackOnly {
                QsCard {
                    Toggle(isOn: $form.rollover) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Roll over").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                            Text("Unused budget carries forward; overspend reduces next month.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        }
                    }
                    .tint(QsColors.accent)
                }
            }
        }
        .onAppear { if autoFocusName { nameFocused = true } }
    }
}

private struct BudgetChoice: View {
    let title: String
    let hint: String
    let selected: Bool
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 0) {
                ZStack {
                    Circle().strokeBorder(selected ? QsColors.accent : QsColors.muted, lineWidth: 2).frame(width: 20, height: 20)
                    if selected { Circle().fill(QsColors.accent).frame(width: 10, height: 10) }
                }
                .frame(width: 52)
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    Text(hint).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6)
            .padding(.trailing, QsSpacing.l)
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}
