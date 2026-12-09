import SwiftUI
@preconcurrency import Shared

/// What the 529 Projection section can do; each change saves on its own (no Save, no Done).
struct Plan529Actions {
    var toggleTable: () -> Void = {}
    var openDrawStart: () -> Void = {}
    var stepYears: (Int) -> Void = { _ in }
    var dragGrowth: (Int) -> Void = { _ in }
    var releaseGrowth: () -> Void = {}
    var editContribution: (String) -> Void = { _ in }
    var commitContribution: () -> Void = {}

    init() {}

    @MainActor init(_ m: AccountsModel) {
        toggleTable = m.togglePlanTable
        openDrawStart = m.openDrawStart
        stepYears = m.stepDrawYears
        dragGrowth = m.dragGrowth
        releaseGrowth = m.releaseGrowth
        editContribution = m.editContribution
        commitContribution = { m.commitContribution() }
    }
}

/// The 529 "Projection" section (Android `ProjectionSection`): the chart card and the yearly draw first, the owner's
/// controls under them, or a member's read-only values. One Hide balances Eye for the whole section.
struct ProjectionSection: View {
    let model: Plan529SectionModel
    var actions = Plan529Actions()
    var onTogglePeek: () -> Void = {}

    private let words = Plan529Display.shared

    var body: some View {
        let section = model.section
        VStack(alignment: .leading, spacing: QsSpacing.m) {
            Text(words.SECTION).qsStyle(QsType.label).foregroundStyle(QsColors.muted).accessibilityAddTraits(.isHeader)
            if let shown = model.shown, let value = shown.value {
                let view = value.view
                if let view { result(view, section, shown) }
                if section.showSetupButton {
                    QsPrimaryButton(text: words.SETUP_BUTTON, size: .medium, action: actions.openDrawStart)
                }
                if section.editable, let inputs = section.inputs { Plan529InputsCard(section: section, inputs: inputs, actions: actions) }
                // No chart to carry the Eye (no balance yet, or ended): the monthly amount's row carries it.
                if let values = value.values { memberValues(values, eye: view?.kind != .projection && shown.peekable, hidden: shown.hidden) }
                if let note = section.memberNote { HelperText(text: note) }
            } else {
                // A member before setup.
                QsCard { Text(section.notSavedText ?? "").qsStyle(QsType.body).foregroundStyle(QsColors.muted) }
            }
        }
    }

    @ViewBuilder
    private func result(_ view: Plan529View, _ section: Plan529Section, _ shown: Hideable<Plan529Shown>) -> some View {
        if view.kind == .projection, let chart = view.chart {
            Plan529ChartCard(
                view: view, chart: chart, hidden: shown.hidden, peekable: shown.peekable, showTable: model.showTable,
                onToggleTable: actions.toggleTable, onTogglePeek: onTogglePeek
            )
            if let summary = view.summary { Plan529SummaryCard(summary: summary) }
        } else if view.kind == .ended {
            QsCard(spacing: QsSpacing.xs) {
                Text(view.message ?? "").qsStyle(QsType.body).foregroundStyle(QsColors.ink)
                if section.editable { QsTextButton(text: words.ENDED_ACTION, action: actions.openDrawStart).padding(.leading, -QsSpacing.m) }
            }
        } else {
            QsCard { Text(view.message ?? "").qsStyle(QsType.body).foregroundStyle(QsColors.muted) }
        }
    }

    private func memberValues(_ rows: [Plan529ValueRow], eye: Bool, hidden: Bool) -> some View {
        QsListCard {
            ForEach(Array(rows.enumerated()), id: \.offset) { i, row in
                let eyeHere = eye && i == rows.count - 1
                if i > 0 { QsDivider() }
                HStack(spacing: QsSpacing.m) {
                    HStack(alignment: .firstTextBaseline, spacing: QsSpacing.m) {
                        Text(row.label).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                        Text(row.value).qsStyle(QsType.body).monospacedDigit().foregroundStyle(QsColors.muted).multilineTextAlignment(.trailing)
                    }
                    .padding(.vertical, QsSpacing.m)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(row.spoken)
                    if eyeHere { PeekButton(hidden: hidden, label: hidden ? "Show amounts" : "Hide amounts", action: onTogglePeek) }
                }
                .padding(.leading, QsSpacing.l).padding(.trailing, eyeHere ? QsSpacing.xs : QsSpacing.l)
                .frame(minHeight: QsSpacing.touchTarget)
            }
        }
    }
}

/// Readout (scrub to read a month) + Eye, the accent chart, its key and "Table".
private struct Plan529ChartCard: View {
    let view: Plan529View
    let chart: Plan529Chart
    let hidden: Bool
    let peekable: Bool
    let showTable: Bool
    let onToggleTable: () -> Void
    let onTogglePeek: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var scrub: Int?

    /// Value labels reserve room for "$000K", so masking them (Hide balances) never moves the plot.
    private static let yLabelChars = 5
    private let words = Plan529Display.shared

    var body: some View {
        let large = typeSize.isAccessibilitySize
        // The Eye trails the readout line; the top padding shrinks so the card grows less than the 48pt.
        QsCard(padding: EdgeInsets(top: peekable ? 0 : QsSpacing.m, leading: QsSpacing.m, bottom: QsSpacing.xs, trailing: QsSpacing.m)) {
            HStack(alignment: large ? .top : .center, spacing: 0) {
                Text(text(chart.scrubReadouts) ?? view.readout ?? "").qsStyle(QsType.caption).monospacedDigit().foregroundStyle(QsColors.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, large && peekable ? QsSpacing.m : 0)
                    .padding(.bottom, peekable ? 0 : QsSpacing.xs)
                    .accessibilityLabel(text(chart.scrubSpoken) ?? view.readoutSpoken ?? "")
                if peekable {
                    PeekButton(hidden: hidden, label: hidden ? "Show amounts" : "Hide amounts", action: onTogglePeek).padding(.trailing, -QsSpacing.s)
                }
            }
            BalanceAreaChart(
                x: chart.x.map(\.doubleValue),
                series: [BalanceSeries(tops: chart.valueCents.map { $0.doubleValue / 100 }, line: QsColors.accent, fill: QsColors.accentSoft)],
                yMax: Double(chart.axis.max) / 100,
                yTicks: chart.axis.ticks.map { ChartTick(value: Double($0.value) / 100, label: $0.label) },
                xTicks: chart.xTicks.map { ChartTick(value: Double($0.x), label: $0.label) },
                xTicksLarge: chart.xTicksLarge.map { ChartTick(value: Double($0.x), label: $0.label) },
                description: chart.description_, scrub: scrub,
                markers: chart.markers.map { BalanceMarker(x: Double($0.x), value: Double($0.value) / 100, color: QsColors.accent, filled: $0.filled) },
                yLabelChars: Self.yLabelChars, onScrub: { scrub = $0 }
            )
            if large {
                // At large text the key wraps and Table drops under it.
                keys.padding(.top, QsSpacing.s)
                tableButton.padding(.leading, -QsSpacing.m)
            } else {
                HStack(spacing: 0) {
                    keys.padding(.vertical, QsSpacing.s)
                    tableButton.padding(.trailing, -QsSpacing.s)
                }
            }
            if showTable, let table = view.table { Plan529TableView(table: table).padding(.bottom, QsSpacing.s) }
        }
        // A changed plan has other points: an old index would read the wrong month.
        .onChange(of: chart.x.count) { scrub = nil }
    }

    private func text(_ readouts: [String]) -> String? { scrub.flatMap { readouts.indices.contains($0) ? readouts[$0] : nil } }

    private var keys: some View {
        ChipFlow(spacing: QsSpacing.m) {
            ForEach(chart.keys, id: \.self) { ChartKeyItem(label: $0, filled: $0 == words.KEY_DRAWS_START) }
        }
    }

    private var tableButton: some View {
        QsTextButton(
            text: showTable ? words.TABLE_HIDE : words.TABLE_SHOW,
            accessibilityLabel: showTable ? words.TABLE_HIDE_SPOKEN : words.TABLE_SHOW_SPOKEN, action: onToggleTable
        )
        .fixedSize()
    }
}

/// "$21,880 a year" / "for 4 years, Aug 2031 – Jul 2035" / "Based on today's balance of $32,410": one VoiceOver stop.
private struct Plan529SummaryCard: View {
    let summary: Plan529Summary

    var body: some View {
        QsCard(spacing: 2) {
            Text(summary.headline).qsStyle(summary.detail != nil ? QsType.bodyStrong : QsType.body).monospacedDigit().foregroundStyle(QsColors.ink)
            if let detail = summary.detail { Text(detail).qsStyle(QsType.body).foregroundStyle(QsColors.muted) }
            Text(summary.basis).qsStyle(QsType.caption).monospacedDigit().foregroundStyle(QsColors.muted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(summary.spoken)
    }
}

/// Year · Added · Drawn · End balance; each row reads as one line. At large text the year goes on its own line over
/// compact amounts ("$16.1K"), so the three amount columns get the whole width.
private struct Plan529TableView: View {
    let table: Plan529Table
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let compact = typeSize.isAccessibilitySize
        VStack(alignment: .leading, spacing: 0) {
            line(compact ? Array(table.header.dropFirst()) : table.header, header: true, year: !compact).accessibilityAddTraits(.isHeader)
            ForEach(Array(table.rows.enumerated()), id: \.offset) { _, row in
                QsDivider()
                VStack(alignment: .leading, spacing: 0) {
                    if compact {
                        Text(row.year).qsStyle(QsType.captionStrong).monospacedDigit().foregroundStyle(QsColors.ink).padding(.top, 6)
                        line([row.addedCompact, row.drawnCompact, row.endBalanceCompact], header: false, year: false)
                    } else {
                        line([row.year, row.added, row.drawn, row.endBalance], header: false, year: true)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(row.spoken)
            }
        }
        .padding(.top, QsSpacing.xs)
    }

    /// With `year` the first cell is the year (as wide as "0000", leading), the rest share the width, trailing.
    private func line(_ cells: [String], header: Bool, year: Bool) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: QsSpacing.s) {
            ForEach(Array(cells.enumerated()), id: \.offset) { i, cell in
                let text = Text(cell).qsStyle(header ? QsType.captionStrong : QsType.caption).monospacedDigit()
                    .foregroundStyle(header ? QsColors.muted : QsColors.ink)
                if year && i == 0 {
                    Text("0000").qsStyle(QsType.captionStrong).monospacedDigit().hidden().overlay(alignment: .leading) { text.fixedSize() }
                } else {
                    text.multilineTextAlignment(.trailing).frame(maxWidth: .infinity, alignment: .trailing)
                }
            }
        }
        .padding(.vertical, 6)
    }
}

/// Draws start, Years of draws, Growth, Added each month.
private struct Plan529InputsCard: View {
    let section: Plan529Section
    let inputs: Plan529Inputs
    let actions: Plan529Actions

    @Environment(\.dynamicTypeSize) private var typeSize
    private let words = Plan529Display.shared

    var body: some View {
        let large = typeSize.isAccessibilitySize
        QsListCard {
            // At large text the month goes under the label.
            NavigationRow(
                title: words.DRAW_START_LABEL, subtitle: large ? inputs.drawStart : nil, trailing: large ? nil : inputs.drawStart,
                action: actions.openDrawStart
            )
            .accessibilityLabel(inputs.drawStartSpoken)
            QsDivider()
            Group {
                if large {
                    VStack(alignment: .leading, spacing: QsSpacing.xs) {
                        yearsLabel
                        stepper
                    }
                    .padding(.top, QsSpacing.s).padding(.bottom, QsSpacing.xs)
                } else {
                    HStack(spacing: 0) {
                        yearsLabel
                        stepper
                    }
                }
            }
            .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.m).padding(.vertical, QsSpacing.xs)
            QsDivider()
            QsSlider(
                label: words.GROWTH_LABEL, value: Double(section.growthBp), valueText: inputs.growth,
                range: 0...Double(Plan529Math.shared.GROWTH_MAX_BP), step: Double(Plan529Math.shared.GROWTH_STEP_BP),
                // At large text the value text says it.
                startLabel: large ? nil : inputs.growthMin, endLabel: large ? nil : inputs.growthMax, accessibilityValue: inputs.growthSpoken,
                onChange: { actions.dragGrowth(Int($0)) }, onRelease: actions.releaseGrowth
            )
            .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.s)
            QsDivider()
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                QsTextField(
                    label: words.CONTRIBUTION_LABEL, text: Binding(get: { section.contributionText }, set: actions.editContribution),
                    placeholder: words.CONTRIBUTION_PLACEHOLDER, error: section.contributionError, keyboard: .decimalPad,
                    onSubmit: actions.commitContribution, prefix: "$",
                    // Blur saves (the decimal pad has no Done key): a tap elsewhere or scrolling ends it.
                    onFocusChange: { on in if !on { actions.commitContribution() } }
                )
                HelperText(text: words.CONTRIBUTION_HELPER)
            }
            .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
        }
    }

    private var yearsLabel: some View {
        Text(words.YEARS_LABEL).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
    }

    private var stepper: some View {
        QsStepper(
            value: inputs.years, label: words.YEARS_LABEL, valueDescription: inputs.yearsSpoken, canDecrement: section.canFewerYears,
            canIncrement: section.canMoreYears, onDecrement: { actions.stepYears(-1) }, onIncrement: { actions.stepYears(1) }
        )
    }
}

/// The draw start month grid. Tapping a month saves and goes back; before setup the example month is outlined as a hint.
struct DrawStartSheet: View {
    let accountTitle: String
    let editor: Plan529Editor
    let onPick: (Kotlinx_datetimeYearMonth) -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: Plan529Display.shared.EDITOR_TITLE, subtitle: accountTitle, onClose: onClose) {
            MonthGridPicker(
                selected: editor.selected, initialYear: editor.initialYear, rangeStart: editor.rangeStart, rangeEnd: editor.rangeEnd,
                hint: editor.hint, hintLabel: "Example", onPick: onPick
            )
        }
    }
}
