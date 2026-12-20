import SwiftUI

// Status chips (Android `Chips.kt`, R1-DECISIONS §1). Read-only, at least 24pt tall, not touch targets: the row they
// sit in is. Every chip carries words, never color alone.

private enum ChipBorder { case solid, dashed, none }

private struct StaticChip: View {
    let text: String
    let background: Color
    let content: Color
    let borderColor: Color
    let border: ChipBorder
    var icon: QsIcon? = nil
    var leadingDot = false
    var minHeight: CGFloat = 24
    var horizontalPadding: CGFloat = 8
    var style: QsTextStyle = QsType.captionMedium

    var body: some View {
        HStack(spacing: leadingDot ? 6 : 4) {
            if leadingDot { Circle().fill(content).frame(width: 7, height: 7) }
            if let icon { QsIconView(icon, size: 14).foregroundStyle(content) }
            Text(text).qsStyle(style).foregroundStyle(content).lineLimit(1)
        }
        .padding(.horizontal, horizontalPadding)
        .padding(.vertical, 2)
        // Min height (not fixed) so the label never clips at large text sizes.
        .frame(minHeight: minHeight)
        // Fill and border are the same circular capsule. `.background(_, in: Capsule())` draws a flatter pill than the
        // stroked one on iOS 27, which left thin slivers past the border at both ends.
        .background { Capsule(style: .circular).fill(background) }
        .overlay {
            switch border {
            case .solid: Capsule(style: .circular).strokeBorder(borderColor, lineWidth: 1)
            case .dashed: Capsule(style: .circular).strokeBorder(borderColor, style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
            case .none: EmptyView()
            }
        }
    }
}

/// Category on a transaction row: ground fill + hairline. Uncategorized: dashed muted border, muted text.
struct CategoryChip: View {
    let name: String
    var uncategorized = false

    var body: some View {
        if uncategorized {
            StaticChip(text: name, background: QsColors.surface, content: QsColors.muted, borderColor: QsColors.muted, border: .dashed, horizontalPadding: 10)
        } else {
            StaticChip(text: name, background: QsColors.ground, content: QsColors.ink, borderColor: QsColors.hairline, border: .solid, horizontalPadding: 10)
        }
    }
}

/// "Needs review": accent-soft fill, accent text, filled dot. Not orange.
struct NeedsReviewChip: View {
    var large = false

    var body: some View {
        StaticChip(text: "Needs review", background: QsColors.accentSoft, content: QsColors.accent, borderColor: .clear, border: .none,
                   leadingDot: true, minHeight: large ? 28 : 24, style: QsType.captionStrong)
    }
}

/// "Pending": dashed muted border, clock icon, muted text. Pair with a muted amount.
struct PendingChip: View {
    var body: some View {
        StaticChip(text: "Pending", background: QsColors.surface, content: QsColors.muted, borderColor: QsColors.muted, border: .dashed, icon: .clock)
    }
}

/// "Split · 2", a label ("Kids") or "Paid from Couch": neutral chips with an icon.
struct NeutralChip: View {
    let text: String
    var icon: QsIcon? = nil

    var body: some View {
        StaticChip(text: text, background: QsColors.surface, content: QsColors.ink, borderColor: QsColors.hairline, border: .solid, icon: icon)
    }

    static func split(_ parts: Int) -> NeutralChip { NeutralChip(text: "Split · \(parts)", icon: .split) }
    static func label(_ name: String) -> NeutralChip { NeutralChip(text: name, icon: .tag) }
    static func paidFrom(_ text: String) -> NeutralChip { NeutralChip(text: text, icon: .savings) }
}

/// "Rolls over" next to a budget row's name: quiet, 22pt.
struct RollsOverChip: View {
    var body: some View {
        StaticChip(text: "Rolls over", background: QsColors.ground, content: QsColors.muted, borderColor: QsColors.hairline, border: .solid, icon: .sync, minHeight: 22, horizontalPadding: 6)
    }
}

/// "Example" on a picture made of the app's own components (the Bills walkthrough), so it isn't taken for real data.
struct ExampleChip: View {
    let text: String

    var body: some View {
        StaticChip(text: text, background: QsColors.surface, content: QsColors.muted, borderColor: QsColors.hairline, border: .solid, minHeight: 22, horizontalPadding: 10, style: QsType.captionStrong)
    }
}

/// "Suggested" on the bank- or rule-suggested option in a picker: neutral, not a selection.
struct SuggestedChip: View {
    var body: some View {
        StaticChip(text: "Suggested", background: QsColors.ground, content: QsColors.muted, borderColor: QsColors.hairline, border: .solid, minHeight: 22)
    }
}

/// A filter chip (Transactions): a 36pt pill inside a 48pt touch target. Selected = accent-soft fill, accent text and
/// a check, so the state is never color alone. `dropdown` adds a chevron (it opens a sheet).
struct QsFilterChip: View {
    let text: String
    let selected: Bool
    var icon: QsIcon? = nil
    var dropdown = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if selected { QsIconView(.check, size: 16) } else if let icon { QsIconView(icon, size: 16) }
                Text(text).qsStyle(QsType.label).lineLimit(1)
                if dropdown { QsIconView(.chevronDown, size: 16) }
            }
            .foregroundStyle(selected ? QsColors.accent : QsColors.ink)
            .padding(.horizontal, 12)
            .frame(minHeight: 36)
            .background { Capsule(style: .circular).fill(selected ? QsColors.accentSoft : QsColors.surface) }
            .overlay { Capsule(style: .circular).strokeBorder(selected ? QsColors.accentSoft : QsColors.hairline, lineWidth: 1) }
            .frame(minHeight: QsSpacing.touchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// A flow layout for chips: wraps to new lines, `spacing` between items and lines.
struct ChipFlow: Layout {
    var spacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews: subviews)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for i in row.items {
                let size = subviews[i].sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
                subviews[i].place(at: CGPoint(x: x, y: y + (row.height - size.height) / 2), proposal: ProposedViewSize(width: min(size.width, bounds.width), height: size.height))
                x += min(size.width, bounds.width) + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row { var items: [Int] = []; var width: CGFloat = 0; var height: CGFloat = 0 }

    private func arrange(width: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var current = Row()
        for i in subviews.indices {
            let size = subviews[i].sizeThatFits(ProposedViewSize(width: width, height: nil))
            let w = min(size.width, width)
            if !current.items.isEmpty && current.width + spacing + w > width {
                rows.append(current)
                current = Row()
            }
            current.width += (current.items.isEmpty ? 0 : spacing) + w
            current.height = max(current.height, size.height)
            current.items.append(i)
        }
        if !current.items.isEmpty { rows.append(current) }
        return rows
    }
}

/// A toggle chip (a transaction's labels): 48pt pill; checked = accent-soft fill, accent border and a check.
struct QsToggleChip: View {
    let text: String
    let checked: Bool
    var icon: QsIcon = .tag
    let onChange: (Bool) -> Void

    var body: some View {
        Button { onChange(!checked) } label: {
            HStack(spacing: 6) {
                QsIconView(checked ? .check : icon, size: 16)
                Text(text).qsStyle(checked ? QsType.labelStrong : QsType.label)
            }
            .foregroundStyle(checked ? QsColors.accent : QsColors.ink)
            .padding(.horizontal, 12)
            .frame(minHeight: QsSpacing.touchTarget)
            .background { Capsule(style: .circular).fill(checked ? QsColors.accentSoft : QsColors.surface) }
            .overlay { Capsule(style: .circular).strokeBorder(checked ? QsColors.accent : QsColors.hairline, lineWidth: 1) }
            .contentShape(Capsule())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityAddTraits(checked ? [.isButton, .isSelected] : .isButton)
        .accessibilityValue(checked ? "Checked" : "Not checked")
    }
}

/// "+ Add label": dashed muted pill, accent text; 48pt.
struct QsAddChip: View {
    let text: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                QsIconView(.plus, size: 16)
                Text(text).qsStyle(QsType.labelStrong)
            }
            .foregroundStyle(QsColors.accent)
            .padding(.horizontal, 12)
            .frame(minHeight: QsSpacing.touchTarget)
            .overlay { Capsule(style: .circular).strokeBorder(QsColors.muted, style: StrokeStyle(lineWidth: 1, dash: [3, 3])) }
            .contentShape(Capsule())
        }
        .buttonStyle(QsPressStyle())
    }
}

/// "Dining out is over by $39.40 this month": warning icon + warning text. Never color alone.
struct OverByText: View {
    let text: String
    var style: QsTextStyle = QsType.captionStrong

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            QsIconView(.warning, size: 14)
            Text(text).qsStyle(style)
        }
        .foregroundStyle(QsColors.warning)
    }
}
