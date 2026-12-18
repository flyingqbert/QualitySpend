import SwiftUI
@preconcurrency import Shared

struct RetirementActions {
    var retry: () -> Void = {}
    var addPerson: () -> Void = {}
    var dragBefore: (Int32) -> Void = { _ in }
    var dragAfter: (Int32) -> Void = { _ in }
    var releaseReturns: () -> Void = {}
    var resetReturns: () -> Void = {}
    var toggleReturns: () -> Void = {}
    var toggleTable: () -> Void = {}
    var openTax: () -> Void = {}
    var openBalance: (String) -> Void = { _ in }
    var openSettings: (String) -> Void = { _ in }
    var togglePeek: (any RetirementPeek) -> Void = { _ in }

    init() {}

    @MainActor init(_ m: RetirementModel, addPerson: @escaping () -> Void) {
        self.addPerson = addPerson
        retry = m.retry
        dragBefore = { m.dragReturn(before: $0) }
        dragAfter = { m.dragReturn(after: $0) }
        releaseReturns = m.releaseReturns
        resetReturns = m.resetReturns
        toggleReturns = m.toggleReturns
        toggleTable = m.toggleTable
        openTax = m.openTax
        openBalance = { m.openBalance($0) }
        openSettings = m.openSettings
        togglePeek = m.togglePeek
    }
}

/// A group's Eye, when Hide balances is on.
struct AmountsEye<Value>: View {
    let group: Masked<Value>
    let action: () -> Void

    var body: some View {
        if group.peekable { PeekButton(hidden: group.hidden, label: group.hidden ? "Show amounts" : "Hide amounts", action: action) }
    }
}

/// Readout (scrub to read a year) + Eye, one band per person, its key and "Table".
struct RetirementChartCard: View {
    let group: Masked<RetirementChartState>
    let showTable: Bool
    let actions: RetirementActions
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var scheme
    @State private var scrub: Int?

    var body: some View {
        let chart = group.value
        let large = typeSize.isAccessibilitySize
        // The Eye trails the readout line; the top padding shrinks so the card grows less than the 48pt.
        QsCard(padding: EdgeInsets(top: group.peekable ? 0 : QsSpacing.m, leading: QsSpacing.m, bottom: QsSpacing.xs, trailing: QsSpacing.m)) {
            HStack(spacing: 0) {
                Text(scrubbed(chart.scrubReadouts) ?? chart.readout).qsStyle(QsType.caption).monospacedDigit().foregroundStyle(QsColors.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.bottom, group.peekable ? 0 : QsSpacing.xs)
                    .accessibilityLabel(scrubbed(chart.scrubSpoken) ?? chart.readoutSpoken)
                AmountsEye(group: group) { actions.togglePeek(RetirementPeekChart.shared) }.padding(.trailing, -QsSpacing.s)
            }
            BalanceAreaChart(
                x: chart.x,
                series: zip(chart.tops, chart.slots).map { tops, slot in
                    BalanceSeries(tops: tops, line: QsColors.person(slot), fill: QsColors.person(slot).opacity(scheme == .dark ? 0.38 : 0.22))
                },
                yMax: chart.yMax, yTicks: chart.yTicks, xTicks: chart.xTicks, xTicksLarge: chart.xTicksLarge,
                description: chart.description, scrub: scrub,
                markers: chart.markers.map { BalanceMarker(x: $0.x, value: $0.value, color: QsColors.person($0.slot), filled: !$0.stop) },
                yLabelChars: group.peekable ? 4 : nil, onScrub: { scrub = $0 }
            )
            if large {
                keys(chart).padding(.top, QsSpacing.s)
                tableButton.padding(.leading, -QsSpacing.m)
            } else {
                HStack(spacing: 0) {
                    keys(chart).padding(.vertical, QsSpacing.s)
                    tableButton.padding(.trailing, -QsSpacing.s)
                }
            }
            if showTable { RetirementChartTable(table: chart.table).padding(.bottom, QsSpacing.s) }
        }
        // Another plan has other years: an old index would read the wrong one.
        .onChange(of: chart.x) { scrub = nil }
    }

    private func scrubbed(_ readouts: [String]) -> String? { scrub.flatMap { readouts.indices.contains($0) ? readouts[$0] : nil } }

    private func keys(_ chart: RetirementChartState) -> some View {
        ChipFlow(spacing: QsSpacing.m) {
            ForEach(Array(chart.names.enumerated()), id: \.offset) { i, name in
                HStack(spacing: 6) {
                    PersonSwatch(slot: chart.slots[i])
                    Text(name).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .accessibilityElement(children: .combine)
            }
            ChartKeyItem(label: "Stops", filled: false)
            ChartKeyItem(label: "Draws", filled: true)
        }
    }

    private var tableButton: some View {
        QsTextButton(text: showTable ? "Hide table" : "Table", accessibilityLabel: showTable ? "Hide table" : "Show as table", action: actions.toggleTable)
            .fixedSize()
    }
}

/// "At withdrawals, Sep 2039   $2,387,672": the amount drops under the label when both don't fit.
struct AtRow: View {
    let label: String
    var detail: String? = nil
    let amount: String
    let spoken: String

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: QsSpacing.s) {
                // One line each here, so a long label moves the amount down instead of wrapping beside it.
                labels.lineLimit(1).fixedSize()
                Spacer(minLength: 0)
                MoneyText(text: amount, style: QsType.amountLarge)
            }
            VStack(alignment: .leading, spacing: 2) {
                labels
                MoneyText(text: amount, style: QsType.amountLarge)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
    }

    private var labels: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).qsStyle(QsType.small).foregroundStyle(QsColors.ink)
            if let detail { Text(detail).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
        }
    }
}

/// Read-only household totals (two people); its Eye trails the title.
struct RetirementTogetherCard: View {
    let group: Masked<RetirementTogether>
    let onPeek: () -> Void

    var body: some View {
        let t = group.value
        QsCard(padding: EdgeInsets(top: group.peekable ? QsSpacing.xs : QsSpacing.l, leading: QsSpacing.l, bottom: QsSpacing.l, trailing: QsSpacing.l), spacing: QsSpacing.s) {
            HStack(spacing: 0) {
                Text("Together").qsStyle(QsType.groupTitle).foregroundStyle(QsColors.muted).accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity, alignment: .leading)
                AmountsEye(group: group, action: onPeek).padding(.trailing, -QsSpacing.m)
            }
            AtRow(label: "Balance today", amount: t.balanceToday, spoken: t.balanceTodaySpoken)
            AtRow(label: "Sum at each start", detail: t.starts, amount: t.sumAtStarts, spoken: t.sumAtStartsSpoken)
            RetirementPartsBar(parts: t.parts, color: QsColors.muted)
            RetirementPartsLegend(parts: t.parts, color: QsColors.muted, description: "Where it comes from, together")
        }
    }
}

/// One person: header (name, age, Eye, Settings), Balance today (opens its editor), timeline, at withdrawals and where it
/// comes from.
struct RetirementPersonCardView: View {
    let group: Masked<RetirementPersonState>
    let actions: RetirementActions
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let p = group.value
        let card = p.card
        let color = QsColors.person(p.slot)
        QsCard(padding: EdgeInsets(top: QsSpacing.s, leading: QsSpacing.l, bottom: QsSpacing.l, trailing: QsSpacing.l)) {
            HStack(spacing: 0) {
                HStack(spacing: QsSpacing.s) {
                    PersonSwatch(slot: p.slot)
                    Text(card.name).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink)
                    Text(card.age).qsStyle(QsType.body).foregroundStyle(QsColors.muted)
                }
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
                AmountsEye(group: group) { actions.togglePeek(RetirementPeekPerson(personId: p.id)) }
                QsIconButton(icon: .settings, accessibilityLabel: "\(card.name)'s settings") { actions.openSettings(p.id) }.foregroundStyle(QsColors.ink)
            }
            .padding(.trailing, -QsSpacing.m)
            balance(p)
            RetirementTimeline(lane: p.lane, slot: p.slot, withdrawalLabel: card.withdrawalLabel, endLabel: card.endLabel, description: card.timelineDescription)
                .padding(.top, QsSpacing.xs)
            Text(card.phaseCaption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).padding(.top, 2)
            AtRow(label: card.atWithdrawalLabel, amount: card.atWithdrawal, spoken: card.atWithdrawalSpoken).padding(.top, QsSpacing.s)
            RetirementPartsBar(parts: card.parts, color: color).padding(.top, QsSpacing.s)
            RetirementPartsLegend(parts: card.parts, color: color, description: "Where it comes from").padding(.top, QsSpacing.s)
        }
    }

    /// Only the balance is editable from the card: its row opens the balance sheet in one tap. When it syncs, a caption
    /// ("Synced 3 hours ago · 2 accounts" / "Vanguard needs re-auth") sits under it, inside the row's one stop.
    private func balance(_ p: RetirementPersonState) -> some View {
        Button { actions.openBalance(p.id) } label: {
            Group {
                if typeSize.isLargeFontScale {
                    VStack(alignment: .leading, spacing: 0) {
                        balanceLabel
                        HStack(spacing: QsSpacing.s) { balanceAmount(p); chevron }
                        if let caption = p.caption { RetirementBalanceCaptionView(caption: caption).padding(.top, 2) }
                    }
                    .padding(.vertical, QsSpacing.xs)
                    .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: QsSpacing.s) {
                            balanceLabel.frame(maxWidth: .infinity, alignment: .leading)
                            balanceAmount(p)
                            chevron
                        }
                        if let caption = p.caption { RetirementBalanceCaptionView(caption: caption).padding(.top, 2) }
                    }
                    .padding(.vertical, p.caption != nil ? QsSpacing.xs : 0)
                }
            }
            .frame(minHeight: QsSpacing.touchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityLabel(p.balanceDescription)
    }

    private var balanceLabel: some View { Text("Balance today").qsStyle(QsType.small).foregroundStyle(QsColors.muted) }
    private func balanceAmount(_ p: RetirementPersonState) -> some View { MoneyText(text: p.card.balance, style: QsType.amountLarge) }
    private var chevron: some View { QsIconView(.chevronRight, size: 18).foregroundStyle(QsColors.muted) }
}

/// Under Balance today when it syncs (plan §3.1): muted words, or the re-auth status line (warning icon + words). No
/// amounts, so Hide balances never masks it.
struct RetirementBalanceCaptionView: View {
    let caption: RetirementBalanceCaption

    var body: some View {
        if caption.isReauth {
            ConnectionStatusText(state: .needsReauth, compact: true, label: caption.text)
        } else {
            Text(caption.text).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Both income views from when everyone draws, the "28% tax" link and the two return sliders, pinned at the bottom. At
/// large text it collapses: two after-tax rows, the tax line, and "Returns 7% · 5%" that opens the sliders.
struct RetirementDock: View {
    let group: Masked<RetirementDockState>
    let expanded: Bool
    let actions: RetirementActions
    @Environment(\.dynamicTypeSize) private var typeSize

    private static let spendDown = "Spend it down"
    private static let keep = "Keep the principal"

    var body: some View {
        let d = group.value
        let income = d.income
        VStack(spacing: 0) {
            QsDivider()
            VStack(alignment: .leading, spacing: 0) {
                if typeSize.isLargeFontScale {
                    spokenAmounts(VStack(spacing: 0) {
                        compact(Self.spendDown, income.spendDownAfterTax)
                        compact(Self.keep, income.keepPrincipalAfterTax)
                    })
                    .padding(.top, QsSpacing.xs)
                    taxLine(income.compactFromPrefix)
                } else {
                    taxLine(income.fromPrefix)
                    spokenAmounts(QsWeightedRow(weights: [1, 1]) {
                        column(Self.spendDown, income.spendDownAfterTax, income.spendDownBeforeTax)
                        column(Self.keep, income.keepPrincipalAfterTax, income.keepPrincipalBeforeTax)
                    })
                    .padding(.bottom, QsSpacing.s)
                }
            }
            .padding(.horizontal, QsSpacing.l)
            .padding(.top, QsSpacing.xs)
            QsDivider()
            if typeSize.isLargeFontScale {
                ExpandableRow(title: "Returns", trailing: d.returnsSummary, expanded: expanded, onToggle: actions.toggleReturns) { sliders(d) }
            } else {
                sliders(d).padding(.top, 6)
            }
        }
        .background(QsColors.surface)
    }

    /// One stop: the sentence (with "hidden" for each amount while masked), re-read while a slider moves it.
    private func spokenAmounts(_ content: some View) -> some View {
        content
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(group.hidden ? group.value.income.amountsDescription : group.value.income.liveDescription)
            .accessibilityAddTraits(.updatesFrequently)
    }

    /// "Per month from Jul 2041, after [28% tax]", then the Eye.
    private func taxLine(_ prefix: String) -> some View {
        HStack(spacing: 0) {
            Text(prefix).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            QsTextButton(text: group.value.income.taxLink, accessibilityLabel: group.value.income.taxLinkDescription, action: actions.openTax)
                .fixedSize().padding(.leading, -QsSpacing.s)
            Spacer(minLength: 0)
            AmountsEye(group: group) { actions.togglePeek(RetirementPeekDock.shared) }.padding(.trailing, -QsSpacing.m)
        }
    }

    private func column(_ label: String, _ after: String, _ before: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.ink)
            MoneyText(text: after, style: QsType.detailTitle)
            Text(before).qsStyle(QsType.caption).monospacedDigit().foregroundStyle(QsColors.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func compact(_ label: String, _ after: String) -> some View {
        HStack(spacing: QsSpacing.s) {
            Text(label).qsStyle(QsType.body).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
            MoneyText(text: after, style: QsType.monthTitle)
        }
    }

    private func sliders(_ d: RetirementDockState) -> some View {
        VStack(spacing: 0) {
            slider("Before retirement", d.roiBeforeBp, max: RetirementMath.shared.ROI_BEFORE_MAX_BP, actions.dragBefore)
            slider("After retirement", d.roiAfterBp, max: RetirementMath.shared.ROI_AFTER_MAX_BP, actions.dragAfter)
        }
        .padding(.horizontal, QsSpacing.l)
        .padding(.bottom, QsSpacing.xs)
    }

    /// Drags recompute on device; the value saves on release.
    private func slider(_ label: String, _ bp: Int32, max: Int32, _ onDrag: @escaping (Int32) -> Void) -> some View {
        let text = RetirementDisplay.shared.percent(bp: bp)
        return QsSlider(
            label: label, value: Double(bp), valueText: text, range: 0...Double(max), step: Double(RetirementMath.shared.ROI_STEP_BP),
            accessibilityValue: "\(text) a year", sideLabelWidth: 118, valueNote: "of \(RetirementDisplay.shared.percent(bp: max))",
            onChange: { onDrag(Int32($0.rounded())) }, onRelease: actions.releaseReturns
        )
    }
}
