import SwiftUI

/// A month of spending, one slot per day across `days` (Android `SpendingChart`): a running total (`values` as an accent
/// line over accent-soft, stopping at the last one, with `compareTo` as a dashed muted line), or with `bars` an amount
/// per day (one accent bar each, below the baseline when negative). Same height either way. Dragging sideways or holding
/// reports the day under the finger, 1-based (nil on release), never past the last day with something to read. No value
/// axis: the caller's headline reads the `scrub`bed day. VoiceOver reads `description`.
struct SpendingChart: View {
    let values: [Double]
    let days: Int
    let dayTicks: [Int]
    let description: String
    var bars = false
    var compareTo: [Double] = []
    var scrub: Int?
    var onScrub: (Int?) -> Void = { _ in }

    @Environment(\.dynamicTypeSize) private var typeSize

    fileprivate static let dash: [CGFloat] = [4, 3]

    private var lastDay: Int { max(values.count, bars ? 0 : compareTo.count) }

    var body: some View {
        Canvas { ctx, size in draw(&ctx, size) }
            .frame(maxWidth: .infinity)
            .frame(height: typeSize.isLargeFontScale ? 140 : 120)
            .overlay {
                ScrubSurface { px, width in onScrub(px.map { day(at: $0, width: width) }) }.accessibilityHidden(true)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(description)
            .accessibilityAddTraits(.isImage)
    }

    private func day(at px: CGFloat, width: CGFloat) -> Int {
        min(max(Int((px / max(width, 1) * CGFloat(days)).rounded(.down)) + 1, 1), lastDay)
    }

    private func draw(_ ctx: inout GraphicsContext, _ size: CGSize) {
        guard !values.isEmpty, days > 0 else { return }
        let labels = dayTicks.map { d in
            let text = ctx.resolve(Text(verbatim: "\(d)").font(QsType.axis.font.monospacedDigit()).foregroundStyle(QsColors.muted))
            return (day: d, text: text, size: text.measure(in: size))
        }
        let shown = bars ? values : values + compareTo
        let hi = max(shown.max() ?? 0, 0)
        let lo = min(shown.min() ?? 0, 0)
        let range = max(hi - lo, 1)
        // Room over the plot for the scrubbed bar's dot.
        let top: CGFloat = 10
        let bottom = size.height - (labels.first?.size.height ?? 0) - 6
        let slot = size.width / CGFloat(days)
        func x(_ day: Int) -> CGFloat { (CGFloat(day) - 0.5) * slot }
        func y(_ v: Double) -> CGFloat { top + CGFloat((hi - v) / range) * (bottom - top) }
        func circle(_ c: CGPoint, _ r: CGFloat) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)) }
        let zero = y(0)

        ctx.fill(Path(CGRect(x: 0, y: zero - 0.5, width: size.width, height: 1)), with: .color(QsColors.hairline))
        for l in labels {
            let left = min(max(x(l.day) - l.size.width / 2, 0), size.width - l.size.width)
            ctx.draw(l.text, at: CGPoint(x: left, y: size.height - l.size.height), anchor: .topLeading)
        }

        if bars {
            let w = slot * 0.7
            for (i, v) in values.enumerated() where v != 0 {
                let edge = y(v)
                let bar = CGRect(x: x(i + 1) - w / 2, y: min(edge, zero), width: w, height: max(abs(edge - zero), 1))
                ctx.fill(Path(roundedRect: bar, cornerRadius: 1.5), with: .color(QsColors.accent))
            }
            if let scrub, values.indices.contains(scrub - 1) {
                ctx.fill(circle(CGPoint(x: x(scrub), y: min(y(values[scrub - 1]), zero) - 6), 3), with: .color(QsColors.ink))
            }
            return
        }

        func points(_ v: [Double]) -> [CGPoint] { v.enumerated().map { CGPoint(x: x($0.offset + 1), y: y($0.element)) } }
        func line(_ v: [Double]) -> Path { Path { $0.addLines(points(v)) } }
        let area = Path { p in
            p.addLines(points(values) + [CGPoint(x: x(values.count), y: zero), CGPoint(x: x(1), y: zero)])
            p.closeSubpath()
        }
        ctx.fill(area, with: .color(QsColors.accentSoft))
        if !compareTo.isEmpty {
            ctx.stroke(line(compareTo), with: .color(QsColors.muted), style: StrokeStyle(lineWidth: 1.5, lineJoin: .round, dash: Self.dash))
        }
        ctx.stroke(line(values), with: .color(QsColors.accent), style: StrokeStyle(lineWidth: 2, lineJoin: .round))
        if let scrub {
            ctx.fill(Path(CGRect(x: x(scrub) - 0.5, y: top - 4, width: 1, height: bottom - top + 4)), with: .color(QsColors.ink))
        }
        let dot = scrub ?? values.count
        if values.indices.contains(dot - 1) {
            let at = CGPoint(x: x(dot), y: y(values[dot - 1]))
            ctx.fill(circle(at, 6), with: .color(QsColors.surface))
            ctx.fill(circle(at, 4), with: .color(QsColors.accent))
        }
    }
}

/// One entry of the running total's key: solid accent, or dashed muted for the month compared with, and its caption.
struct LineKeyItem: View {
    let label: String
    var dashed = false

    var body: some View {
        HStack(spacing: 6) {
            Path { p in
                p.move(to: CGPoint(x: 0, y: 2))
                p.addLine(to: CGPoint(x: 14, y: 2))
            }
            .stroke(dashed ? QsColors.muted : QsColors.accent, style: StrokeStyle(lineWidth: dashed ? 1.5 : 2, dash: dashed ? SpendingChart.dash : []))
            .frame(width: 14, height: 4)
            Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
    }
}
