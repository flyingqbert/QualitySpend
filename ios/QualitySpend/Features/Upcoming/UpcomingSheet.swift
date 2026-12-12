import SwiftUI
@preconcurrency import Shared

/// The series sheet (plan §3.3), from a card or screen row: when it's next, the usual amount, how often, the notes that
/// apply, its newest charges (a tap opens the purchase and closes the sheet) and "Not recurring" (an ink row: it can be
/// undone from the toast, so it isn't destructive). Stateless; snapshots render this.
struct UpcomingSeriesSheet: View {
    let state: UpcomingSheetView
    var onClose: () -> Void = {}
    var onOpenCharge: (String) -> Void = { _ in }
    var onRetryCharges: () -> Void = {}
    var onNotRecurring: (String) -> Void = { _ in }
    @State private var ticks = 0

    var body: some View {
        QsSheetContent(title: state.summary.title, onClose: onClose) {
            UpcomingSeriesSummary(summary: state.summary)
            SectionHeader(text: UpcomingDisplay.shared.RECENT_CHARGES).padding(.top, QsSpacing.s)
            if state.chargesLoading {
                UpcomingChargesSkeleton()
            } else if let error = state.chargesError {
                QsCard(padding: EdgeInsets(top: QsSpacing.l, leading: QsSpacing.l, bottom: QsSpacing.xs, trailing: QsSpacing.l)) {
                    Text(error).qsStyle(QsType.small).foregroundStyle(QsColors.muted).fixedSize(horizontal: false, vertical: true)
                    QsTextButton(
                        text: UpcomingDisplay.shared.TRY_AGAIN,
                        accessibilityLabel: String(localized: "upcoming_charges_retry_a11y", defaultValue: "Try loading recent charges again"),
                        action: onRetryCharges
                    )
                    .fixedSize().padding(.leading, -QsSpacing.m)
                }
            } else {
                QsListCard {
                    ForEach(Array(state.charges.enumerated()), id: \.element.id) { i, row in
                        if i > 0 { QsDivider() }
                        TransactionRow(model: row, onTap: { onOpenCharge(row.id) })
                    }
                }
            }
            QsListCard {
                NavigationRow(
                    title: UpcomingDisplay.shared.NOT_RECURRING, subtitle: UpcomingDisplay.shared.NOT_RECURRING_SUBTITLE,
                    icon: .close, showChevron: false
                ) {
                    ticks += 1
                    onNotRecurring(state.id)
                }
                .accessibilityHint(UpcomingDisplay.shared.NOT_RECURRING_LABEL)
            }
            .padding(.top, QsSpacing.s)
        }
        .sensoryFeedback(.impact(weight: .light), trigger: ticks)
    }
}

/// Next charge, Usually, How often and the notes: one VoiceOver element (the shared spoken summary).
private struct UpcomingSeriesSummary: View {
    let summary: UpcomingDisplay.SheetModel

    var body: some View {
        QsCard(spacing: QsSpacing.s) {
            SummaryLine(label: UpcomingDisplay.shared.NEXT_CHARGE, value: summary.nextCharge)
            SummaryLine(label: UpcomingDisplay.shared.USUALLY, value: summary.usually, money: true)
            if let howOften = summary.howOften { SummaryLine(label: UpcomingDisplay.shared.HOW_OFTEN, value: howOften) }
            if let range = summary.rangeNote { HelperText(text: range).padding(.horizontal, -QsSpacing.xs) }
            if let late = summary.lateNote { InfoNote(text: late, icon: .clock) }
            if let unknown = summary.unknownNote { InfoNote(text: unknown, icon: .calendar) }
            if let pending = summary.pendingNote { HelperText(text: pending).padding(.horizontal, -QsSpacing.xs) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(summary.accessibilityText)
    }
}

/// "Next charge   Dec 3–6": label muted, value ink; at large text the label stacks over its value.
private struct SummaryLine: View {
    let label: String
    let value: String
    var money = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isLargeFontScale {
            VStack(alignment: .leading, spacing: 0) {
                Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                valueText
            }
        } else {
            HStack {
                Text(label).qsStyle(QsType.body).foregroundStyle(QsColors.muted).frame(maxWidth: .infinity, alignment: .leading)
                valueText
            }
        }
    }

    @ViewBuilder private var valueText: some View {
        if money {
            MoneyText(text: value, style: QsType.bodyStrong)
        } else {
            Text(value).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
        }
    }
}

/// Three placeholder charge rows while the charges load (one VoiceOver element).
private struct UpcomingChargesSkeleton: View {
    var body: some View {
        QsListCard {
            ForEach(0..<3, id: \.self) { i in
                if i > 0 { QsDivider() }
                HStack {
                    Capsule().fill(QsColors.hairline).frame(width: i % 2 == 0 ? 140 : 110, height: 12)
                    Spacer()
                    Capsule().fill(QsColors.hairline).frame(width: 56, height: 12)
                }
                .padding(.horizontal, QsSpacing.l)
                .padding(.vertical, 22)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "upcoming_charges_loading", defaultValue: "Loading recent charges"))
    }
}

extension View {
    /// The series sheet over a host screen: medium and large detents (plan §8 iOS). A tapped charge closes the sheet
    /// and calls `onOpenCharge`.
    func upcomingSeriesSheet(_ series: UpcomingSeriesController, toasts: ToastCenter, onOpenCharge: @escaping (String) -> Void) -> some View {
        sheet(isPresented: Binding(get: { series.sheet != nil }, set: { if !$0 { series.close() } })) {
            if let s = series.sheet {
                ScrollView {
                    UpcomingSeriesSheet(
                        state: s, onClose: series.close,
                        onOpenCharge: { id in
                            series.close()
                            onOpenCharge(id)
                        },
                        onRetryCharges: series.retryCharges, onNotRecurring: series.notRecurring
                    )
                }
                .background(QsColors.ground)
                .qsSheetChrome()
                // The app's message host is under the sheet: a failed charges load or write shows here too.
                .qsToasts(toasts)
            }
        }
    }
}
