import SwiftUI
@preconcurrency import Shared

/// The QsCategory, Account and Date filter sheets. A tap applies and closes (no Done button).
struct FilterSheetContent: View {
    let sheet: FilterSheet
    let state: TransactionsUiState
    let model: TransactionsModel

    var body: some View {
        switch sheet {
        case .category:
            PickerSheet(title: "Filter by category", options: state.categoryOptions, onClose: model.closeSheet) { model.pickCategory($0.id) }
        case .account:
            PickerSheet(title: "Filter by account", options: state.accountOptions, onClose: model.closeSheet) { model.pickAccount($0.id) }
        case .date:
            DateFilterSheet(state: state, onClose: model.closeSheet, onPick: model.pickDates)
        }
    }
}

/// A titled sheet holding one pick-one list; tall lists scroll.
struct PickerSheet: View {
    let title: String
    let options: [CategoryPickOption]
    let onClose: () -> Void
    let onPick: (CategoryPickOption) -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: title, onClose: onClose) {
                PickerList(options: options, onPick: onPick)
            }
        }
        .qsSheetChrome()
    }
}

/// Any time, a custom range, a year, or a month.
struct DateFilterSheet: View {
    let state: TransactionsUiState
    let onClose: () -> Void
    let onPick: (DateFilter?) -> Void
    @State private var rangeOpen = false

    var body: some View {
        let dates = state.filters.dates
        ScrollView {
            QsSheetContent(title: "Filter by date", onClose: onClose) {
                VStack(alignment: .leading, spacing: QsSpacing.s) {
                    QsListCard {
                        OptionRow(title: "Any time", selected: dates == nil) { onPick(nil) }
                        QsDivider()
                        OptionRow(title: "Custom range", selected: dates is DateFilterRange,
                                  subtitle: (dates as? DateFilterRange)?.label ?? "Pick a start and end date", icon: .calendar) { rangeOpen = true }
                    }
                    SectionHeader(text: "Year").padding(.top, QsSpacing.s)
                    ChipFlow(spacing: QsSpacing.s) {
                        ForEach(state.yearOptions, id: \.self) { y in
                            QsFilterChip(text: String(y), selected: (dates as? DateFilterInYear)?.year == Int32(y)) {
                                onPick(DateFilterInYear(year: Int32(y)))
                            }
                        }
                    }
                    SectionHeader(text: "Month").padding(.top, QsSpacing.s)
                    QsListCard {
                        ForEach(Array(state.monthOptions.enumerated()), id: \.offset) { i, m in
                            OptionRow(title: Formatters.shared.monthTitle(ym: m), selected: (dates as? DateFilterInMonth)?.month.isEqual(m) == true) {
                                onPick(DateFilterInMonth(month: m))
                            }
                            if i < state.monthOptions.count - 1 { QsDivider() }
                        }
                    }
                }
            }
        }
        .qsSheetChrome()
        .sheet(isPresented: $rangeOpen) {
            DateRangeSheet(initial: dates as? DateFilterRange, today: state.today) { range in
                rangeOpen = false
                onPick(range)
            } onClose: { rangeOpen = false }
        }
    }
}

/// From and To dates, then "Show transactions". One day = the same date twice.
private struct DateRangeSheet: View {
    let initial: DateFilterRange?
    let today: Kotlinx_datetimeLocalDate?
    let onPick: (DateFilter) -> Void
    let onClose: () -> Void
    @State private var from: Date
    @State private var to: Date

    init(initial: DateFilterRange?, today: Kotlinx_datetimeLocalDate?, onPick: @escaping (DateFilter) -> Void, onClose: @escaping () -> Void) {
        self.initial = initial
        self.today = today
        self.onPick = onPick
        self.onClose = onClose
        let start = initial.map { Self.date($0.from) } ?? today.map(Self.date) ?? .now
        _from = State(initialValue: start)
        _to = State(initialValue: initial.map { Self.date($0.to) } ?? start)
    }

    var body: some View {
        QsSheetContent(title: "Custom range", onClose: onClose) {
            VStack(spacing: QsSpacing.m) {
                QsCard(padding: EdgeInsets(top: QsSpacing.s, leading: QsSpacing.l, bottom: QsSpacing.s, trailing: QsSpacing.l)) {
                    DatePicker("From", selection: $from, displayedComponents: .date)
                    QsDivider()
                    DatePicker("To", selection: $to, in: from..., displayedComponents: .date)
                }
                .qsStyle(QsType.bodyMedium)
                .tint(QsColors.accent)
                QsPrimaryButton(text: "Show transactions", size: .large) {
                    onPick(DateFilterCompanion.shared.range(a: Self.local(from), b: Self.local(max(from, to))))
                }
            }
        }
        .presentationDetents([.medium])
        .presentationBackground(QsColors.ground)
        .onChange(of: from) { if to < from { to = from } }
    }

    private static var calendar: Calendar { Calendar(identifier: .gregorian) }

    static func date(_ d: Kotlinx_datetimeLocalDate) -> Date {
        calendar.date(from: DateComponents(year: Int(d.year), month: Int(d.month.ordinal) + 1, day: Int(d.day))) ?? .now
    }

    static func local(_ d: Date) -> Kotlinx_datetimeLocalDate {
        let c = calendar.dateComponents([.year, .month, .day], from: d)
        return Kotlinx_datetimeLocalDate(year: Int32(c.year ?? 2026), month: Int32(c.month ?? 1), day: Int32(c.day ?? 1))
    }
}

extension View {
    /// Sheet chrome for scrolling sheets: ground background, sheet radius, a medium/large detent and a grabber.
    func qsSheetChrome() -> some View {
        presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationCornerRadius(QsRadius.sheet)
            .presentationBackground(QsColors.ground)
    }
}
