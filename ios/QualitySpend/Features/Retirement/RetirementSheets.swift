import SwiftUI
@preconcurrency import Shared

extension View {
    /// Retirement's one sheet (its content follows the model) and the Delete confirm.
    func retirementSheets(_ model: RetirementModel) -> some View {
        qsSheet(isPresented: Binding(get: { model.state.sheet != nil }, set: { if !$0, model.state.sheet != nil { model.dismissAll() } })) {
            Group {
                if let sheet = model.state.sheet {
                    RetirementSheetView(sheet: sheet, balance: model.state.balance, fixPreparing: model.fixPreparing, model: model)
                } else { Color.clear.frame(height: 1) }
            }
            .alert(
                model.state.confirmDelete?.title ?? "",
                isPresented: Binding(get: { model.state.confirmDelete != nil }, set: { if !$0 { model.dismissDelete() } }),
                presenting: model.state.confirmDelete
            ) { _ in
                Button("Cancel", role: .cancel) { model.dismissDelete() }
                Button("Delete", role: .destructive) { model.confirmDeletion() }
            } message: { Text($0.body) }
        }
    }
}

/// Whichever Retirement sheet is open. Tap-save editors (birth, stop month, withdrawal age, years) save on each tap; typed
/// ones (balance, name, pay, a typed tax rate) have Save. `model` is nil in snapshots.
struct RetirementSheetView: View {
    let sheet: any RetirementSheetUi
    /// The Balance sheet's linked-accounts model (`RetirementUiState.balance`).
    var balance: RetirementBalanceSheet? = nil
    /// The Balance sheet's Fix is creating a link token.
    var fixPreparing = false
    var model: RetirementModel? = nil
    @FocusState private var taxFocused: Bool

    private static let taxTitle = "Tax in retirement"
    private static let taxSubtitle = "One flat rate on withdrawals, for both people"

    var body: some View {
        switch onEnum(of: sheet) {
        case .balance(let s): RetirementBalanceSheetView(sheet: s, balance: balance, fixPreparing: fixPreparing, model: model)
        case .settings(let s): settings(s)
        case .name(let s):
            QsSheetContent(title: "Name", onClose: close) {
                RetirementNameField(text: s.text, error: s.error, onChange: { model?.editName($0) }, onDone: { model?.saveName() })
            } footer: { save { model?.saveName() } }
        case .birth(let s):
            QsSheetContent(title: s.title, subtitle: s.subtitle, onClose: close) {
                MonthGridPicker(selected: s.selected, initialYear: s.selected.year, rangeStart: s.earliest, rangeEnd: s.latest) { model?.pickBirth($0) }
                if let fix = s.fix { RetirementFixView(fix: fix) { model?.fixWithdrawalAge() } }
            }
        case .pay(let s):
            QsSheetContent(title: "Pay and contributions", onClose: close) {
                RetirementPayFields(form: s.form, summary: s.summary) { model?.editPay($0) }
            } footer: { save { model?.savePay() } }
        case .stop(let s):
            QsSheetContent(title: s.title, subtitle: s.subtitle, onClose: close) {
                MonthGridPicker(selected: s.selected, initialYear: s.shownYear, rangeStart: s.earliest, rangeEnd: s.latest) { model?.pickStop($0) }
                    // "Work longer" turns the grid to the new latest year.
                    .id(s.shownYear)
                VStack(alignment: .leading, spacing: 0) {
                    Text(s.latestText).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    if let longer = s.workLongerText { QsTextButton(text: longer) { model?.workLonger() }.padding(.leading, -QsSpacing.m) }
                }
            }
        case .withdrawalAge(let s):
            QsSheetContent(title: "Withdrawals start at", subtitle: "Tapping saves", onClose: close) {
                RetirementAgeField(age: s.age, startText: s.startText, canDecrease: s.canDecrease, canIncrease: s.canIncrease) { model?.stepWithdrawalAge($0) }
                Text(s.footer).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
        case .years(let s):
            QsSheetContent(title: "Money needs to last", subtitle: "Tapping saves", onClose: close) {
                RetirementYearsField(
                    years: s.years, presets: s.presets, untilText: s.untilText, canDecrease: s.canDecrease, canIncrease: s.canIncrease
                ) { model?.setYears($0) }
            }
        case .tax(let s):
            QsSheetContent(title: Self.taxTitle, subtitle: Self.taxSubtitle, onClose: close) {
                ChipFlow(spacing: QsSpacing.s) {
                    ForEach(s.presets, id: \.bp) { o in QsFilterChip(text: o.text, selected: o.selected) { model?.pickTax(o.bp) } }
                    QsFilterChip(text: s.otherSelected ? s.otherText : "Other", selected: s.otherSelected) { model?.typeTax() }
                }
            }
        case .taxOther(let s):
            QsSheetContent(title: Self.taxTitle, subtitle: Self.taxSubtitle, onClose: close) {
                QsTextField(
                    label: "Tax rate in percent", text: Binding(get: { s.text }, set: { model?.editTax($0) }), error: s.error, keyboard: .decimalPad, showLabel: false
                )
                .focused($taxFocused)
                .selectsTextOnFirstFocus()
                .onAppear { if model != nil { taxFocused = true } }
            } footer: { save { model?.saveTax() } }
        }
    }

    private func close() { model?.closeSheet() }
    private func save(_ action: @escaping () -> Void) -> some View { QsPrimaryButton(text: "Save", action: action) }

    private func settings(_ s: RetirementSheetUiSettings) -> some View {
        QsSheetContent(title: s.title, onClose: close) {
            QsListCard {
                ForEach(Array(s.rows.enumerated()), id: \.offset) { i, row in
                    if i > 0 { QsDivider() }
                    // Hide balances: Balance and Pay have a spoken value ("hidden", never the bullets).
                    NavigationRow(title: row.title, subtitle: row.value) { model?.openField(s.personId, row.field) }
                        .accessibilityLabel("\(row.title), \(row.spokenValue ?? row.value)")
                }
            }
            QsListCard {
                NavigationRow(title: "Delete person", showChevron: false, destructive: true) { model?.askDelete() }
            }
        }
    }
}
