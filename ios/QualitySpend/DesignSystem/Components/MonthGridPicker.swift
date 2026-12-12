import SwiftUI
@preconcurrency import Shared

/// Pick a month (Android `MonthGridPicker`): a year stepper over a 4 × 3 grid. Tapping a month picks it (no Done button).
/// Months outside `rangeStart...rangeEnd` are dimmed and can't be tapped. The selected month: accent-soft fill, accent
/// border, a check and bold text.
struct MonthGridPicker: View {
    let selected: Kotlinx_datetimeYearMonth?
    let rangeStart: Kotlinx_datetimeYearMonth
    let rangeEnd: Kotlinx_datetimeYearMonth
    /// A suggestion, not a choice (the 529 example's draw start): an accent outline, read as `hintLabel`.
    let hint: Kotlinx_datetimeYearMonth?
    let hintLabel: String
    let onPick: (Kotlinx_datetimeYearMonth) -> Void
    @State private var year: Int32

    init(
        selected: Kotlinx_datetimeYearMonth?, initialYear: Int32, rangeStart: Kotlinx_datetimeYearMonth, rangeEnd: Kotlinx_datetimeYearMonth,
        hint: Kotlinx_datetimeYearMonth? = nil, hintLabel: String = "Suggested", onPick: @escaping (Kotlinx_datetimeYearMonth) -> Void
    ) {
        self.selected = selected
        self.rangeStart = rangeStart
        self.rangeEnd = rangeEnd
        self.hint = hint
        self.hintLabel = hintLabel
        self.onPick = onPick
        _year = State(initialValue: initialYear)
    }

    var body: some View {
        VStack(spacing: QsSpacing.s) {
            HStack(spacing: 0) {
                arrow(.chevronLeft, "Previous year", to: year - 1)
                Text(verbatim: "\(year)").qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).frame(minWidth: 72)
                    .accessibilityAddTraits(.updatesFrequently)
                arrow(.chevronRight, "Next year", to: year + 1)
            }
            .frame(maxWidth: .infinity)
            Grid(horizontalSpacing: QsSpacing.s, verticalSpacing: QsSpacing.s) {
                ForEach(0..<3, id: \.self) { row in
                    GridRow {
                        ForEach(1..<5, id: \.self) { col in cell(Kotlinx_datetimeYearMonth(year: year, month: Int32(row * 4 + col))) }
                    }
                }
            }
        }
    }

    private func arrow(_ icon: QsIcon, _ label: String, to next: Int32) -> some View {
        let enabled = (rangeStart.year...rangeEnd.year).contains(next)
        return QsIconButton(icon: icon, accessibilityLabel: label) { year = next }.disabled(!enabled).opacity(enabled ? 1 : 0.38)
    }

    private func cell(_ month: Kotlinx_datetimeYearMonth) -> some View {
        let enabled = month.compareTo(other: rangeStart) >= 0 && month.compareTo(other: rangeEnd) <= 0
        let on = month.isEqual(selected)
        let hinted = !on && month.isEqual(hint)
        return Button { onPick(month) } label: {
            HStack(spacing: QsSpacing.xs) {
                if on { QsIconView(.check, size: 16).foregroundStyle(QsColors.accent) }
                Text(Formatters.shared.monthAbbr(m: month.month)).qsStyle(on ? QsType.labelStrong : QsType.label).foregroundStyle(QsColors.ink).lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .padding(.horizontal, QsSpacing.xs)
            .frame(maxWidth: .infinity, minHeight: QsSpacing.touchTarget)
            .background { Capsule(style: .circular).fill(on ? QsColors.accentSoft : QsColors.surface) }
            .overlay { Capsule(style: .circular).strokeBorder(on || hinted ? QsColors.accent : QsColors.hairline, lineWidth: hinted ? 2 : 1) }
            .contentShape(Capsule())
        }
        .buttonStyle(QsPressStyle())
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .accessibilityLabel(Formatters.shared.monthTitle(ym: month))
        .accessibilityValue(hinted ? hintLabel : "")
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
