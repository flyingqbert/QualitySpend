import SwiftUI

/// An axis tick: where it sits (same units as the chart's x or y values) and what it says.
struct ChartTick: Equatable {
    let value: Double
    let label: String
}

/// One band of a `BalanceAreaChart`: its top edge at each x (stacked, so everything below it is included). It fills down
/// to the band before it (the first one to 0) in `fill`, with a 2pt `line` on top.
struct BalanceSeries {
    let tops: [Double]
    let line: Color
    let fill: Color
}

/// A dot on the chart: `filled` = solid in `color`; else hollow (surface inside, `color` ring).
struct BalanceMarker {
    let x: Double
    let value: Double
    let color: Color
    let filled: Bool
}

/// A 120pt (140pt at large text) balance-over-time area chart (Android `BalanceAreaChart`): hairline gridlines at
/// `yTicks`, x labels at `xTicks` (`xTicksLarge` at large text, fewer so they don't collide), stacked bands bottom first,
/// then markers. Dragging sideways or holding reports the index under the finger (`onScrub`; nil on release); vertical
/// drags still scroll the page. VoiceOver reads `description`; the caller offers the full answer elsewhere (a table).
struct BalanceAreaChart: View {
    let x: [Double]
    let series: [BalanceSeries]
    let yMax: Double
    let yTicks: [ChartTick]
    let xTicks: [ChartTick]
    let xTicksLarge: [ChartTick]
    let description: String
    var scrub: Int?
    var markers: [BalanceMarker] = []
    /// Room for the value labels, in digits, kept even when they're blank (Hide balances masks them to ""), so masking or
    /// peeking never moves the plot. Nil: as wide as the labels shown.
    var yLabelChars: Int?
    var onScrub: (Int?) -> Void = { _ in }

    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var plot = Plot()

    /// The plot's side insets, as last drawn (the scrub needs them to find its point).
    private final class Plot {
        var left: CGFloat = 0
    }

    private static let right: CGFloat = 6

    var body: some View {
        Canvas { ctx, size in draw(&ctx, size) }
            .frame(maxWidth: .infinity)
            .frame(height: typeSize.isAccessibilitySize ? 140 : 120)
            .overlay {
                ScrubSurface { px, width in onScrub(px.map { index(at: $0, width: width) }) }.accessibilityHidden(true)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(description)
            .accessibilityAddTraits(.isImage)
    }

    private var x0: Double { x.first ?? 0 }
    private var span: Double { max((x.last ?? 0) - x0, 1) }

    /// The nearest point; a tie goes to the later one.
    private func index(at px: CGFloat, width: CGFloat) -> Int {
        let at = x0 + Double((px - plot.left) / max(width - plot.left - Self.right, 1)) * span
        return x.indices.reversed().min { abs(x[$0] - at) < abs(x[$1] - at) } ?? 0
    }

    private func draw(_ ctx: inout GraphicsContext, _ size: CGSize) {
        guard !x.isEmpty else { return }
        func label(_ text: String) -> GraphicsContext.ResolvedText {
            ctx.resolve(Text(text).font(QsType.axis.font.monospacedDigit()).foregroundStyle(QsColors.muted))
        }
        let yLabels = yTicks.map { t in (t, label(t.label), label(t.label).measure(in: size)) }
        let shownX = typeSize.isAccessibilitySize ? xTicksLarge : xTicks
        let xLabels = shownX.map { t in (t, label(t.label), label(t.label).measure(in: size)) }
        let reserved = yLabelChars.map { label(String(repeating: "0", count: $0)).measure(in: size).width } ?? 0
        let left = max(yLabels.map(\.2.width).max() ?? 0, reserved) + 6
        plot.left = left
        // Half the top value label sits above the plot, so large text never reaches the line over the chart.
        let top = max(8, (yLabels.first?.2.height ?? 0) / 2)
        let bottom = (xLabels.first?.2.height ?? 0) + 6
        func xAt(_ v: Double) -> CGFloat { left + CGFloat((v - x0) / span) * (size.width - left - Self.right) }
        func yAt(_ v: Double) -> CGFloat { top + CGFloat(1 - v / yMax) * (size.height - top - bottom) }
        func circle(_ c: CGPoint, _ r: CGFloat) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)) }

        for (t, text, m) in yLabels {
            let y = yAt(t.value)
            ctx.fill(Path(CGRect(x: left, y: y - 0.5, width: size.width - Self.right - left, height: 1)), with: .color(QsColors.hairline))
            if !t.label.isEmpty { ctx.draw(text, at: CGPoint(x: left - 6 - m.width, y: y - m.height / 2), anchor: .topLeading) }
        }
        for (i, (t, text, m)) in xLabels.enumerated() {
            let cx = xAt(t.value)
            let lx = i == 0 ? cx : min(cx - m.width / 2, size.width - m.width)
            ctx.draw(text, at: CGPoint(x: lx, y: size.height - m.height), anchor: .topLeading)
        }
        var below = [Double](repeating: 0, count: x.count)
        for s in series {
            let tops = x.indices.map { CGPoint(x: xAt(x[$0]), y: yAt(s.tops[$0])) }
            var area = Path()
            area.addLines(tops + x.indices.reversed().map { CGPoint(x: xAt(x[$0]), y: yAt(below[$0])) })
            area.closeSubpath()
            ctx.fill(area, with: .color(s.fill))
            var line = Path()
            line.addLines(tops)
            ctx.stroke(line, with: .color(s.line), style: StrokeStyle(lineWidth: 2, lineJoin: .round))
            below = s.tops
        }
        for m in markers {
            let at = CGPoint(x: xAt(m.x), y: yAt(m.value))
            ctx.fill(circle(at, 4), with: .color(m.filled ? m.color : QsColors.surface))
            ctx.stroke(circle(at, 4), with: .color(m.filled ? QsColors.surface : m.color), lineWidth: m.filled ? 1.5 : 2)
        }
        if let scrub, x.indices.contains(scrub), let band = series.last {
            let sx = xAt(x[scrub])
            ctx.fill(Path(CGRect(x: sx - 0.5, y: top, width: 1, height: size.height - bottom - top)), with: .color(QsColors.ink))
            ctx.fill(circle(CGPoint(x: sx, y: yAt(band.tops[scrub])), 3.5), with: .color(QsColors.ink))
        }
    }
}

/// Reports a sideways drag or a hold as (x, width), then nil on release. UIKit recognizers, because a SwiftUI drag
/// inside a ScrollView takes vertical scrolls too.
private struct ScrubSurface: UIViewRepresentable {
    let onScrub: (CGFloat?, CGFloat) -> Void

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.moved))
        pan.delegate = context.coordinator
        let hold = UILongPressGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.moved))
        hold.minimumPressDuration = 0.15
        [pan, hold].forEach(view.addGestureRecognizer)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) { context.coordinator.onScrub = onScrub }

    func makeCoordinator() -> Coordinator { Coordinator(onScrub: onScrub) }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onScrub: (CGFloat?, CGFloat) -> Void

        init(onScrub: @escaping (CGFloat?, CGFloat) -> Void) { self.onScrub = onScrub }

        @objc func moved(_ g: UIGestureRecognizer) {
            guard let view = g.view else { return }
            switch g.state {
            case .began, .changed: onScrub(g.location(in: view).x, view.bounds.width)
            case .ended, .cancelled, .failed: onScrub(nil, view.bounds.width)
            default: break
            }
        }

        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard let pan = g as? UIPanGestureRecognizer else { return true }
            let v = pan.velocity(in: pan.view)
            return abs(v.x) > abs(v.y)
        }
    }
}

/// One entry of a chart's key: a marker dot matching `BalanceMarker` (in ink) and a muted caption.
struct ChartKeyItem: View {
    let label: String
    let filled: Bool

    var body: some View {
        HStack(spacing: 6) {
            Group {
                if filled { Circle().fill(QsColors.ink).frame(width: 8, height: 8) } else { Circle().strokeBorder(QsColors.ink, lineWidth: 1.5).frame(width: 8.5, height: 8.5) }
            }
            .frame(width: 10, height: 10)
            Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
        .accessibilityElement(children: .combine)
    }
}
