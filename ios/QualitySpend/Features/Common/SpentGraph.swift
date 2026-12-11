import SwiftUI
@preconcurrency import Shared

/// Which spending graph this device shows: one saved choice (`AppPreferences.spendingGraph`) for Overview's Spent card
/// and a category's month on Budgets. Observed, so a pick on one shows on the other at once.
@MainActor @Observable
final class SpendingGraphChoice {
    private(set) var graph: SpendingGraph
    @ObservationIgnored private let prefs: AppPreferences

    init(prefs: AppPreferences) {
        self.prefs = prefs
        graph = prefs.spendingGraph
    }

    func pick(_ graph: SpendingGraph) {
        prefs.spendingGraph = graph
        self.graph = graph
    }
}

/// A month's spending graph (Android `SpentGraph`): what it says (the day under the finger while dragging), the chart,
/// and its key. Nothing for "No graph". Give it an `.id` per month and graph, so it never shows another one's scrubbed day.
struct SpentGraph: View {
    let chart: SpendingChartModel
    let graph: SpendingGraph
    @State private var scrub: Int?
    @Environment(\.dynamicTypeSize) private var typeSize

    private var daily: Bool { graph == .daily }

    var body: some View {
        if graph != SpendingGraph.none {
            VStack(alignment: .leading, spacing: QsSpacing.xs) {
                // Large text wraps some of these: always two lines there, so dragging never moves the chart.
                Text(headline.isEmpty ? " " : headline).qsStyle(QsType.small).monospacedDigit().foregroundStyle(QsColors.ink)
                    .lineLimit(typeSize.isLargeFontScale ? 2 : 1, reservesSpace: true)
                    .accessibilityHidden(true)
                SpendingChart(
                    values: (daily ? chart.daily : chart.totals).map(\.doubleValue),
                    days: Int(chart.days),
                    dayTicks: chart.dayTicks.map(\.intValue),
                    description: daily ? chart.dailyDescription : chart.totalDescription,
                    bars: daily,
                    compareTo: daily ? [] : chart.previousTotals.map(\.doubleValue),
                    scrub: scrub,
                    onScrub: { scrub = $0 }
                )
                HStack(spacing: QsSpacing.m) {
                    if daily {
                        Text(SpendingChartDisplay.shared.DAILY_KEY).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    } else {
                        LineKeyItem(label: chart.monthLabel)
                        if let previous = chart.previousLabel { LineKeyItem(label: previous, dashed: true) }
                    }
                }
                .accessibilityHidden(true)
            }
        }
    }

    private var headline: String {
        if let scrub { return daily ? chart.dailyAt(day: Int32(scrub)) : chart.totalAt(day: Int32(scrub)) }
        return (daily ? chart.dailyHeadline : chart.totalHeadline) ?? ""
    }
}

/// The gear at the end of the card's heading line: opens `GraphPickerSheet`.
struct GraphGear: View {
    let action: () -> Void

    var body: some View {
        // A full touch target in a line-high box: it reaches into the card's padding instead of growing the row.
        QsIconButton(icon: .settings, accessibilityLabel: SpendingChartDisplay.shared.SETTINGS_A11Y, action: action)
            .frame(width: 22, height: 20)
    }
}

/// Which graph to show. A tap picks and closes.
struct GraphPickerSheet: View {
    let selected: SpendingGraph
    let onPick: (SpendingGraph) -> Void
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: SpendingChartDisplay.shared.SHEET_TITLE, onClose: onClose) {
                PickerList(
                    options: SpendingGraph.allCases.map { PickOption(id: $0, key: $0.id, name: $0.title, selected: $0 == selected, subtitle: $0.subtitle) },
                    onPick: { onPick($0.id) }
                )
            }
        }
        .background(QsColors.ground)
        .qsSheetChrome()
    }
}
