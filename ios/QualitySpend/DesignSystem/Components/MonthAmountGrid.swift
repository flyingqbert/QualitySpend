import SwiftUI
@preconcurrency import Shared

private let cardPadding = EdgeInsets(top: QsSpacing.m, leading: QsSpacing.m, bottom: QsSpacing.m, trailing: QsSpacing.m)

/// A year as neutral month cards (Android `MonthAmountGrid`): the month's name, its amount in whole dollars and a note
/// ("so far"). Three columns, or as many as fit "September" at the person's text size, so nothing clips. Tapping a card
/// opens that month; one that hasn't started (`canOpen` false) is muted on the ground color, has no amount and can't be
/// tapped. Each card is one VoiceOver stop that reads the exact amount.
struct MonthAmountGrid: View {
    let months: [YearMonthCard]
    let onOpen: (Kotlinx_datetimeYearMonth) -> Void

    var body: some View {
        MonthCardGrid { ForEach(months, id: \.name) { card($0) } }
    }

    @ViewBuilder private func card(_ m: YearMonthCard) -> some View {
        if m.canOpen {
            Button { onOpen(m.month) } label: { face(m) }
                .buttonStyle(QsPressStyle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(m.accessibilityText)
                .accessibilityHint(hint(m))
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { onOpen(m.month) }
        } else {
            face(m)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(m.accessibilityText)
        }
    }

    private func face(_ m: YearMonthCard) -> some View {
        QsCard(padding: cardPadding, background: m.canOpen ? QsColors.surface : QsColors.ground) {
            VStack(alignment: .leading, spacing: 2) {
                Text(m.name).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted).lineLimit(1)
                // Seven figures shrink a little before they'd clip.
                if let amount = m.amount { Text(amount).qsStyle(QsType.amount).foregroundStyle(QsColors.ink).lineLimit(1).minimumScaleFactor(0.7) }
                if let note = m.note { Text(note).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
            }
            // Cards in a row share a height: "so far" makes the current month's a line taller.
            .frame(minHeight: 40, maxHeight: .infinity, alignment: .topLeading)
        }
        .contentShape(Rectangle())
    }

    /// Shared words it as what a double tap does ("show November 2026 on Overview"); a VoiceOver hint is a sentence.
    private func hint(_ m: YearMonthCard) -> String { m.openLabel.map { $0.prefix(1).uppercased() + $0.dropFirst() } ?? "" }
}

/// `MonthAmountGrid` while it loads; the caller gives the whole skeleton its one spoken label.
struct MonthAmountGridSkeleton: View {
    var body: some View {
        MonthCardGrid {
            ForEach(0..<12, id: \.self) { i in
                QsCard(padding: cardPadding) {
                    VStack(alignment: .leading, spacing: QsSpacing.m) {
                        Capsule().fill(QsColors.ground).frame(width: i % 2 == 0 ? 56 : 44, height: 10)
                        Capsule().fill(QsColors.hairline).frame(width: 64, height: 12)
                    }
                    .frame(minHeight: 42)
                }
            }
        }
    }
}

private struct MonthCardGrid<Cards: View>: View {
    @ViewBuilder let cards: Cards
    /// The month name's size (`captionMedium`) at the person's text size.
    @ScaledMetric(relativeTo: .footnote) private var nameSize: CGFloat = 13

    var body: some View {
        // "September" is under 6 ems.
        EqualRowGrid(minWidth: nameSize * 6 + cardPadding.leading + cardPadding.trailing, maxColumns: 3, gap: QsSpacing.s) { cards }
    }
}

/// Equal columns, as many as fit `minWidth` up to `maxColumns`; every view in a row gets the tallest one's height.
private struct EqualRowGrid: Layout {
    let minWidth: CGFloat
    let maxColumns: Int
    let gap: CGFloat

    private func measure(_ width: CGFloat, _ subviews: Subviews) -> (columns: Int, cell: CGFloat, heights: [CGFloat]) {
        let columns = min(max(Int((width + gap) / (minWidth + gap)), 1), maxColumns)
        let cell = max((width - gap * CGFloat(columns - 1)) / CGFloat(columns), 0)
        let heights = stride(from: 0, to: subviews.count, by: columns).map { start in
            subviews[start..<min(start + columns, subviews.count)].map { $0.sizeThatFits(ProposedViewSize(width: cell, height: nil)).height }.max() ?? 0
        }
        return (columns, cell, heights)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.replacingUnspecifiedDimensions(by: CGSize(width: 320, height: 0)).width
        let heights = measure(width, subviews).heights
        return CGSize(width: width, height: heights.reduce(0, +) + gap * CGFloat(max(heights.count - 1, 0)))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let m = measure(bounds.width, subviews)
        var y = bounds.minY
        for (row, height) in m.heights.enumerated() {
            for col in 0..<m.columns where row * m.columns + col < subviews.count {
                subviews[row * m.columns + col].place(
                    at: CGPoint(x: bounds.minX + CGFloat(col) * (m.cell + gap), y: y),
                    proposal: ProposedViewSize(width: m.cell, height: height)
                )
            }
            y += height + gap
        }
    }
}
