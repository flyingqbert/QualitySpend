import SwiftUI
@preconcurrency import Shared

/// A person's small square, tying their name to their band, timeline and parts (decorative: the name says it).
struct PersonSwatch: View {
    let slot: Int
    var body: some View {
        RoundedRectangle(cornerRadius: 3).fill(QsColors.person(slot)).frame(width: 10, height: 10).accessibilityHidden(true)
    }
}

/// Working (solid bar), waiting (dashed) and drawing (a tapering wedge), as shares of the longest person's span so both
/// lanes line up; "Now", the withdrawal month (when it fits) and the end month under it. The card's caption names the
/// phases in words, so shape never carries meaning alone.
struct RetirementTimeline: View {
    let lane: RetirementLane
    let slot: Int
    let withdrawalLabel: String
    let endLabel: String
    let description: String
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        // Sized by a label, so the text under the lane never clips at large type.
        Text("Now").qsStyle(QsType.caption).hidden()
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 24)
            .overlay { Canvas { ctx, size in draw(&ctx, size) } }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(description)
            .accessibilityAddTraits(.isImage)
    }

    private func draw(_ ctx: inout GraphicsContext, _ size: CGSize) {
        let color = QsColors.person(slot)
        let pad: CGFloat = 8, y: CGFloat = 12
        let span = size.width - 2 * pad
        func at(_ share: Double) -> CGFloat { pad + CGFloat(min(max(share, 0), 1)) * span }
        let x0 = pad, xs = at(lane.working), xw = at(lane.working + lane.waiting), xe = at(lane.working + lane.waiting + lane.drawing)
        func line(_ a: CGPoint, _ b: CGPoint) -> Path { Path { $0.move(to: a); $0.addLine(to: b) } }
        func dot(_ x: CGFloat, _ r: CGFloat) -> Path { Path(ellipseIn: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r)) }

        ctx.stroke(line(CGPoint(x: pad, y: y), CGPoint(x: size.width - pad, y: y)), with: .color(QsColors.hairline), style: StrokeStyle(lineWidth: 2, lineCap: .round, dash: [0.5, 5]))
        if xs - x0 > 1 { ctx.fill(Path(roundedRect: CGRect(x: x0, y: y - 6, width: xs - x0, height: 12), cornerRadius: 6), with: .color(color)) }
        if xw - xs > 1 { ctx.stroke(line(CGPoint(x: xs, y: y), CGPoint(x: xw, y: y)), with: .color(color), style: StrokeStyle(lineWidth: 3, dash: [4, 3])) }
        var wedge = Path()
        wedge.addLines([CGPoint(x: xw, y: y - 6), CGPoint(x: xe, y: y - 1), CGPoint(x: xe, y: y + 1), CGPoint(x: xw, y: y + 6)])
        wedge.closeSubpath()
        ctx.fill(wedge, with: .color(color.opacity(scheme == .dark ? 0.7 : 0.45)))
        ctx.stroke(line(CGPoint(x: xw, y: y - 10), CGPoint(x: xw, y: y + 10)), with: .color(color), style: StrokeStyle(lineWidth: 2, lineCap: .round))
        ctx.stroke(line(CGPoint(x: xe, y: y - 7), CGPoint(x: xe, y: y + 7)), with: .color(QsColors.muted), style: StrokeStyle(lineWidth: 1.5, lineCap: .round))
        if xs > x0 + 1 {
            ctx.fill(dot(xs, 5), with: .color(QsColors.surface))
            ctx.stroke(dot(xs, 5), with: .color(color), lineWidth: 2.5)
        }
        ctx.fill(dot(x0, 3.5), with: .color(QsColors.ink))

        func label(_ text: String, strong: Bool = false) -> (GraphicsContext.ResolvedText, CGSize) {
            let t = ctx.resolve(Text(text).font((strong ? QsType.captionStrong : QsType.caption).font).foregroundStyle(strong ? QsColors.ink : QsColors.muted))
            return (t, t.measure(in: size))
        }
        let (now, nowSize) = label("Now"), (end, endSize) = label(endLabel), (draws, drawsSize) = label(withdrawalLabel, strong: true)
        ctx.draw(now, at: CGPoint(x: x0 - 2, y: 24), anchor: .topLeading)
        ctx.draw(end, at: CGPoint(x: max(xe + 2 - endSize.width, 0), y: 24), anchor: .topLeading)
        let half = drawsSize.width / 2
        if xw - half > x0 + nowSize.width + 10, xw + half < xe - endSize.width - 10 {
            ctx.draw(draws, at: CGPoint(x: xw - half, y: 24), anchor: .topLeading)
        }
    }
}

/// Where the money at withdrawals comes from: Today (solid), Added (half tone), Growth (hatched), with 2pt gaps.
struct RetirementPartsBar: View {
    let parts: [RetirementPartDisplay]
    let color: Color

    var body: some View {
        Canvas { ctx, size in
            let total = Double(max(parts.reduce(0) { $0 + $1.amount }, 1))
            let live = parts.filter { Double($0.amount) / total > 0.002 }
            let free = size.width - 2 * CGFloat(max(live.count - 1, 0))
            ctx.clip(to: Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 4))
            var x: CGFloat = 0
            for p in live {
                let w = max(CGFloat(Double(p.amount) / total) * free, 1)
                fillPart(ctx, p.kind, color, CGRect(x: x, y: 0, width: w, height: size.height))
                x += w + 2
            }
        }
        .frame(height: 14)
        .accessibilityHidden(true)
    }
}

/// Growth is hatched at 45° over a pale fill, so the three parts differ without color.
private func fillPart(_ base: GraphicsContext, _ kind: RetirementPartKind, _ color: Color, _ rect: CGRect) {
    var ctx = base
    switch kind {
    case .today: ctx.fill(Path(rect), with: .color(color))
    case .added: ctx.fill(Path(rect), with: .color(color.opacity(0.5)))
    case .growth:
        ctx.fill(Path(rect), with: .color(color.opacity(0.16)))
        ctx.clip(to: Path(rect))
        var hatch = Path()
        for x in stride(from: rect.minX - rect.height, to: rect.maxX, by: 7) {
            hatch.move(to: CGPoint(x: x, y: rect.maxY))
            hatch.addLine(to: CGPoint(x: x + rect.height, y: rect.minY))
        }
        ctx.stroke(hatch, with: .color(color), lineWidth: 2)
    }
}

/// The legend: label over amount in three columns; one column at large text.
struct RetirementPartsLegend: View {
    let parts: [RetirementPartDisplay]
    let color: Color
    let description: String
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if typeSize.isLargeFontScale {
                VStack(alignment: .leading, spacing: QsSpacing.xs) {
                    ForEach(parts, id: \.label) { p in
                        item(p) { HStack(spacing: 6) { swatch(p); label(p); amount(p) } }
                    }
                }
            } else {
                QsWeightedRow(weights: [1, 1, 1], spacing: QsSpacing.s) {
                    ForEach(parts, id: \.label) { p in
                        item(p) {
                            HStack(alignment: .top, spacing: 6) {
                                swatch(p).padding(.top, 3)
                                VStack(alignment: .leading, spacing: 0) { label(p); amount(p) }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    // Keeps the columns of a person without one of the parts.
                    ForEach(0..<max(3 - parts.count, 0), id: \.self) { _ in Color.clear.frame(height: 1).accessibilityHidden(true) }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(description)
    }

    private func item(_ p: RetirementPartDisplay, @ViewBuilder _ content: () -> some View) -> some View {
        content().accessibilityElement(children: .ignore).accessibilityLabel(p.spoken)
    }

    private func label(_ p: RetirementPartDisplay) -> some View { Text(p.label).qsStyle(QsType.caption).foregroundStyle(QsColors.ink) }
    private func amount(_ p: RetirementPartDisplay) -> some View { Text(p.text).qsStyle(QsType.captionStrong).monospacedDigit().foregroundStyle(QsColors.ink) }

    private func swatch(_ p: RetirementPartDisplay) -> some View {
        Canvas { ctx, size in
            ctx.clip(to: Path(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 3))
            fillPart(ctx, p.kind, color, CGRect(origin: .zero, size: size))
        }
        .frame(width: 12, height: 12)
    }
}

/// "Show as table": Year, each person, Together. Each row reads as one line.
struct RetirementChartTable: View {
    let table: RetirementTable

    var body: some View {
        VStack(spacing: 0) {
            line(table.header, header: true).accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
            ForEach(Array(table.rows.enumerated()), id: \.offset) { i, row in
                QsDivider()
                line(row, header: false).accessibilityElement(children: .ignore).accessibilityLabel(table.spokenRows[i])
            }
        }
        .padding(.top, QsSpacing.xs)
    }

    private func line(_ cells: [String], header: Bool) -> some View {
        HStack(spacing: QsSpacing.s) {
            ForEach(Array(cells.enumerated()), id: \.offset) { i, cell in
                Text(cell).qsStyle(header ? QsType.captionStrong : QsType.caption).monospacedDigit()
                    .foregroundStyle(header ? QsColors.muted : QsColors.ink)
                    .multilineTextAlignment(i == 0 ? .leading : .trailing)
                    .frame(maxWidth: .infinity, alignment: i == 0 ? .leading : .trailing)
            }
        }
        .padding(.vertical, 6)
    }
}
