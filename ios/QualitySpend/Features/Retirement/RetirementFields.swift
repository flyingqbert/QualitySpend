import SwiftUI
@preconcurrency import Shared

// One control per answer about a person, shared by person settings' editors and the Add person wizard's steps. Copy rule:
// the person's name appears only in the sheet or step title, never in these.

struct RetirementNameField: View {
    let text: String
    let error: String?
    let onChange: (String) -> Void
    var onDone: () -> Void = {}

    var body: some View {
        QsTextField(
            label: "Name", text: Binding(get: { text }, set: onChange), error: error, autocapitalization: .words, autocorrect: false, onSubmit: onDone
        )
    }
}

/// The balance today: "$" + amount (cents allowed). The keypad is up as soon as it opens (fewest taps).
struct RetirementBalanceField: View {
    let text: String
    let error: String?
    /// Off in snapshots.
    let autoFocus: Bool
    let onChange: (String) -> Void
    @FocusState private var focused: Bool

    var body: some View {
        QsTextField(label: "Balance in dollars", text: Binding(get: { text }, set: onChange), error: error, keyboard: .decimalPad, showLabel: false, prefix: "$")
            .focused($focused)
            .selectsTextOnFirstFocus()
            .onAppear { if autoFocus { focused = true } }
    }
}

/// Withdrawals would start before the stop month: the reason and the one-tap "Start at 62".
struct RetirementFixView: View {
    let fix: RetirementWithdrawalFix
    let onFix: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            FieldError(text: fix.text)
            QsSecondaryButton(text: fix.button, emphasis: true, size: .small, action: onFix).fixedSize()
        }
    }
}

/// Salary, what the person puts in, the employer match (and its cap) and a pension, with the live yearly sum.
struct RetirementPayFields: View {
    let form: RetirementPayForm
    let summary: String?
    let onChange: (RetirementPayForm) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.m) {
            QsTextField(
                label: "Salary, per year", text: Binding(get: { form.salaryText }, set: { onChange(form.withSalary(text: $0)) }),
                error: form.salaryError, keyboard: .decimalPad, prefix: "$"
            )
            VStack(alignment: .leading, spacing: 0) {
                kindRow(
                    "Puts in", percentOf: "of pay", chip: "% of pay", kind: form.contributionKind, error: form.contributionError,
                    text: form.contributionKind == .amount ? form.contributionAmountText : form.contributionText,
                    onKind: { onChange(form.withContributionKind(kind: $0)) }, onText: { onChange(form.withContribution(text: $0)) }
                )
                QsDivider()
                kindRow(
                    "Employer adds", percentOf: "of the contribution", chip: "% of contribution", kind: form.matchKind, error: form.matchError,
                    text: form.matchKind == .amount ? form.matchAmountText : form.matchText,
                    onKind: { onChange(form.withMatchKind(kind: $0)) }, onText: { onChange(form.withMatch(text: $0)) }
                )
                // A monthly amount from the employer has no cap.
                if form.showsMatchCap {
                    QsDivider()
                    inputRow("Match stops at", "of pay", form.matchUpToText, form.matchUpToError) { onChange(form.withMatchUpTo(text: $0)) }
                }
                QsDivider()
                inputRow("Pension", "of pay, optional", form.pensionText, form.pensionError) { onChange(form.withPension(text: $0)) }
            }
            if let summary { InfoNote(text: summary, icon: .calendar) }
        }
    }

    /// A percent or a fixed amount each month, picked with two chips (the other value stays typed).
    private func kindRow(
        _ title: String, percentOf: String, chip: String, kind: ContributionKind, error: String?, text: String,
        onKind: @escaping (ContributionKind) -> Void, onText: @escaping (String) -> Void
    ) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            inputRow(title, kind == .amount ? "a month" : percentOf, text, error, dollars: kind == .amount, onText)
            ChipFlow(spacing: QsSpacing.s) {
                QsFilterChip(text: chip, selected: kind == .percent) { if kind != .percent { onKind(.percent) } }
                    .accessibilityLabel("\(title): \(chip)")
                QsFilterChip(text: "$ a month", selected: kind == .amount) { if kind != .amount { onKind(.amount) } }
                    .accessibilityLabel("\(title): $ a month")
            }
        }
        .padding(.bottom, QsSpacing.s)
    }

    /// A titled row with a narrow number field: "%" after it, or "$" inside it.
    private func inputRow(_ title: String, _ subtitle: String, _ text: String, _ error: String?, dollars: Bool = false, _ onText: @escaping (String) -> Void) -> some View {
        let large = typeSize.isLargeFontScale
        return VStack(alignment: .leading, spacing: QsSpacing.xs) {
            HStack(spacing: QsSpacing.s) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .accessibilityHidden(true)
                .frame(maxWidth: .infinity, alignment: .leading)
                QsTextField(
                    label: dollars ? "\(title), dollars \(subtitle)" : "\(title), \(subtitle), percent", text: Binding(get: { text }, set: onText),
                    error: error, showErrorText: false, keyboard: .decimalPad, showLabel: false, prefix: dollars ? "$" : nil
                )
                .frame(width: dollars ? (large ? 152 : 120) : (large ? 112 : 88))
                if !dollars { Text("%").qsStyle(QsType.body).foregroundStyle(QsColors.muted).accessibilityHidden(true) }
            }
            if let error { FieldError(text: error) }
        }
        .padding(.vertical, QsSpacing.s)
    }
}

/// "Age [−] 60 [+]" with when withdrawals start under it. Each tap saves.
struct RetirementAgeField: View {
    let age: Int32
    let startText: String
    let canDecrease: Bool
    let canIncrease: Bool
    let onStep: (Int32) -> Void

    var body: some View {
        StepperRow(title: "Age", subtitle: startText, value: "\(age)", spoken: "\(age) years old", canDecrease: canDecrease, canIncrease: canIncrease, onStep: onStep)
    }
}

/// How long the money lasts: 25 / 30 / 35 / 40 years in a tap, and a stepper for any number.
struct RetirementYearsField: View {
    let years: Int32
    let presets: [KotlinInt]
    let untilText: String
    let canDecrease: Bool
    let canIncrease: Bool
    let onSet: (Int32) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            ChipFlow(spacing: QsSpacing.s) {
                ForEach(presets, id: \.self) { n in
                    QsFilterChip(text: RetirementDisplay.shared.yearsShort(n: n.int32Value), selected: n.int32Value == years) { onSet(n.int32Value) }
                }
            }
            StepperRow(
                title: "Or any number", subtitle: untilText, value: RetirementDisplay.shared.yearsShort(n: years),
                spoken: years == 1 ? "1 year" : "\(years) years", canDecrease: canDecrease, canIncrease: canIncrease, onStep: { onSet(years + $0) }
            )
        }
    }
}

private struct StepperRow: View {
    let title: String
    let subtitle: String
    let value: String
    let spoken: String
    let canDecrease: Bool
    let canIncrease: Bool
    let onStep: (Int32) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isLargeFontScale ? AnyLayout(VStackLayout(alignment: .leading, spacing: QsSpacing.s)) : AnyLayout(HStackLayout(spacing: QsSpacing.s))
        layout {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
            .accessibilityElement(children: .combine)
            .frame(maxWidth: .infinity, alignment: .leading)
            QsStepper(
                value: value, label: title, valueDescription: spoken, canDecrement: canDecrease, canIncrement: canIncrease,
                onDecrement: { onStep(-1) }, onIncrement: { onStep(1) }
            )
        }
        .frame(minHeight: 64)
    }
}
