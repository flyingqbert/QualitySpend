import SwiftUI
@preconcurrency import Shared

/// New / Edit goal: name, goal amount, account, amount + when, an automatic increase. One Save.
struct GoalEditorSheet: View {
    let editor: GoalEditorState
    var model: GoalsModel? = nil
    var linkPreparing = false
    @FocusState private var nameFocused: Bool

    private var form: GoalForm { editor.form }
    private var isNew: Bool { editor.goalId == nil }

    private func change(_ field: GoalFormField? = nil, _ f: (inout GoalForm) -> Void) {
        var next = form
        f(&next)
        if let field { next.errors[field] = nil }
        model?.setForm(next)
    }

    private func text(_ path: WritableKeyPath<GoalForm, String>, clears field: GoalFormField) -> Binding<String> {
        Binding(get: { form[keyPath: path] }, set: { value in
            change(field) { $0[keyPath: path] = value }
        })
    }

    var body: some View {
        if isNew && editor.accounts.isEmpty {
            // Nowhere to put the money yet: no form that can't be saved, just the way forward.
            QsSheetContent(title: "New goal", onClose: { model?.closeSheet() }) {
                EmptyState(
                    title: "No account to save in", message: "Link a checking or savings account to save toward a goal.", icon: .bank,
                    actionLabel: linkPreparing ? "Opening Plaid…" : "Link an account", onAction: { if !linkPreparing { model?.linkAccount() } }
                )
            }
        } else {
            QsSheetContent(title: isNew ? "New goal" : "Edit goal", subtitle: editor.originalName, onClose: { model?.closeSheet() }) {
                VStack(alignment: .leading, spacing: QsSpacing.l) { fields }
            } footer: {
                QsPrimaryButton(text: isNew ? "Create goal" : "Save changes", loading: form.saving, loadingText: "Saving…") { model?.saveGoal() }
            }
            .onAppear { if isNew, model != nil, form.name.isEmpty { nameFocused = true } }
        }
    }

    @ViewBuilder private var fields: some View {
        QsTextField(
            label: "Name", text: text(\.name, clears: .name), placeholder: "e.g. Couch", error: form.errors[.name], autocapitalization: .words
        )
        .focused($nameFocused)
        QsTextField(label: "Goal amount", text: text(\.goalText, clears: .goal), error: form.errors[.goal], keyboard: .decimalPad, prefix: "$")
        account
        QsLabeledSwitch(
            label: "Auto save",
            isOn: Binding(get: { form.autoSave }, set: { on in
                change { f in
                    f.autoSave = on
                    for e in [GoalFormField.amount, .paycheck, .every] { f.errors[e] = nil }
                }
            }),
            description: form.autoSave ? "Sets money aside on a schedule" : "Off: add money yourself, like a bonus"
        )
        if form.autoSave {
            QsTextField(
                label: form.schedule == .paycheck ? "Set aside each time" : "Set aside each month", text: text(\.amountText, clears: .amount),
                error: form.errors[.amount], keyboard: .decimalPad, prefix: "$"
            )
            schedule
            increase
            if let p = editor.preview, p.nextText != nil || p.increaseText != nil || p.projectionText != nil {
                VStack(alignment: .leading, spacing: QsSpacing.s) {
                    if let t = p.nextText { InfoNote(text: t, icon: .calendar) }
                    if let t = p.increaseText { InfoNote(text: t, icon: .sync) }
                    if let t = p.projectionText { InfoNote(text: t, icon: .checkCircle) }
                }
            }
        }
        if !isNew {
            QsDivider()
            QsTextButton(text: "Delete goal", icon: .trash, muted: true) { model?.askDelete() }.fixedSize().padding(.leading, -QsSpacing.m)
        }
    }

    // MARK: From account

    /// Plain text when there's one choice, a pick-one list otherwise.
    private var account: some View {
        VStack(alignment: .leading, spacing: 6) {
            FieldLabel(text: "From account")
            if editor.accounts.isEmpty {
                // Editing a goal whose bank was removed, with nothing else to pick: it can still be renamed.
                InfoNote(text: "Link a checking or savings account to save toward a goal.", icon: .bank)
                QsTextButton(text: "Link an account", icon: .plus) { model?.linkAccount() }.fixedSize().padding(.leading, -QsSpacing.m)
            } else if editor.accounts.count == 1, let only = editor.accounts.first, only.id == form.accountId, !only.unavailable {
                VStack(alignment: .leading, spacing: 0) {
                    Text(only.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    if let s = only.subtitle { Text(s).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                }
                .accessibilityElement(children: .combine)
            } else {
                QsListCard {
                    ForEach(Array(editor.accounts.enumerated()), id: \.element.id) { i, a in
                        OptionRow(
                            title: a.title, selected: a.id == form.accountId,
                            subtitle: a.unavailable ? "Not shown in QualitySpend · saving paused. Pick another account." : a.subtitle
                        ) { change { $0.setAccount(a.id) } }
                        if i < editor.accounts.count - 1 { QsDivider() }
                    }
                }
            }
            if let error = form.errors[.account] {
                FieldError(text: error)
            } else if !editor.accounts.isEmpty {
                Text(GoalForm.onPaper).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
        }
    }

    // MARK: When

    private var schedule: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            FieldLabel(text: "When")
            ChipFlow(spacing: QsSpacing.s) {
                QsFilterChip(text: "Day of the month", selected: form.schedule == .dayOfMonth) { model?.setSchedule(.dayOfMonth) }
                QsFilterChip(text: "Paycheck", selected: form.schedule == .paycheck) { model?.setSchedule(.paycheck) }
            }
            if form.schedule == .dayOfMonth {
                if !form.lastDay {
                    ChipFlow(spacing: QsSpacing.s) {
                        word("On day")
                        small("Day of the month", \.dayText, .day, digits: 2)
                        word("of the month")
                    }
                    if let e = form.errors[.day] { FieldError(text: e) }
                }
                QsCheckboxRow(text: "Last day of the month", checked: form.lastDay) { on in change { $0.setLastDay(on) } }
            } else {
                QsSelectField(
                    label: "Paycheck", value: form.paycheck?.payerName ?? "Pick a paycheck", placeholder: form.paycheck == nil,
                    error: form.errors[.paycheck]
                ) { model?.openPaycheckPicker() }
                ChipFlow(spacing: QsSpacing.s) {
                    word("Every")
                    small("Every how many paychecks", \.everyText, .every, digits: 2)
                    word(form.everyText.trimmingCharacters(in: .whitespaces) == "1" || form.everyText.isEmpty ? "paycheck" : "paychecks")
                }
                if let e = form.errors[.every] { FieldError(text: e) }
            }
        }
    }

    // MARK: Increase automatically

    private var increase: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            QsLabeledSwitch(
                label: "Increase automatically",
                isOn: Binding(get: { form.increaseOn }, set: { on in
                    change { f in
                        f.increaseOn = on
                        for e in [GoalFormField.increase, .increaseMonths] { f.errors[e] = nil }
                    }
                }),
                description: "Save more as your pay goes up"
            )
            if form.increaseOn {
                let percent = form.increaseKind == .percent
                ChipFlow(spacing: QsSpacing.s) {
                    QsFilterChip(text: "Percent", selected: percent) { change(.increase) { $0.increaseKind = .percent } }
                    QsFilterChip(text: "Dollar amount", selected: !percent) { change(.increase) { $0.increaseKind = .amount } }
                }
                // Two groups that wrap as units ("By [5] %" / "every [12] months"), so a unit never leaves its field.
                ChipFlow(spacing: QsSpacing.s) {
                    HStack(spacing: QsSpacing.s) {
                        word("By")
                        QsTextField(
                            label: percent ? "Increase by, percent" : "Increase by, dollars", text: text(\.increaseText, clears: .increase),
                            error: form.errors[.increase], showErrorText: false, keyboard: .decimalPad, showLabel: false, prefix: percent ? nil : "$"
                        )
                        .frame(width: percent ? 76 : 112)
                        if percent { word("%") }
                    }
                    HStack(spacing: QsSpacing.s) {
                        word("every")
                        small("Every how many months", \.increaseMonthsText, .increaseMonths, digits: 3)
                        word(form.increaseMonthsText == "1" || form.increaseMonthsText.isEmpty ? "month" : "months")
                    }
                }
                if let e = form.errors[.increase] { FieldError(text: e) }
                if let e = form.errors[.increaseMonths] { FieldError(text: e) }
            }
        }
    }

    private func word(_ s: String) -> some View { Text(s).qsStyle(QsType.body).foregroundStyle(QsColors.ink).fixedSize() }

    private func small(_ label: String, _ path: WritableKeyPath<GoalForm, String>, _ field: GoalFormField, digits: Int) -> some View {
        QsTextField(
            label: label, text: text(path, clears: field), error: form.errors[field], showErrorText: false, keyboard: .numberPad, showLabel: false,
            format: { String($0.filter(\.isNumber).prefix(digits)) }, formatsCode: false
        )
            .frame(width: 76)
    }
}

/// "Pick a paycheck": the account's repeating deposits. A tap picks it and goes back to the editor.
struct PaycheckPickerSheet: View {
    let picker: PaycheckPickerState
    var model: GoalsModel? = nil

    var body: some View {
        QsSheetContent(title: "Pick a paycheck", onClose: { model?.closeSheet() }) {
            if picker.loading {
                SkeletonList(rows: 3)
            } else if let error = picker.error {
                InlineErrorBanner(message: error, onRetry: { model?.openPaycheckPicker() })
            } else if picker.candidates.isEmpty {
                EmptyState(
                    title: "No paychecks yet",
                    message: "Paychecks show up here once the same payer has deposited into this account at least twice.", icon: .bank,
                    // Closing without a payer goes back to a day of the month.
                    actionLabel: "Save on a day of the month", onAction: { model?.closeSheet() }
                )
            } else {
                Text("Deposits that repeat in this account. Saving starts with the next one.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                PickerList(options: picker.options) { model?.pickPaycheck($0.id) }
            }
        }
    }
}
