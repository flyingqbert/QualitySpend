import SwiftUI

/// The card: surface fill, 1pt hairline border, 12pt radius, 16pt padding (Android `QsCard`).
/// `dashed` draws a muted dashed border (placeholders such as "Link a bank").
struct QsCard<Content: View>: View {
    var padding: EdgeInsets = EdgeInsets(top: QsSpacing.l, leading: QsSpacing.l, bottom: QsSpacing.l, trailing: QsSpacing.l)
    var dashed = false
    var background: Color = QsColors.surface
    var spacing: CGFloat = 0
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: spacing) { content }
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(background, in: RoundedRectangle(cornerRadius: QsRadius.card))
            .overlay {
                RoundedRectangle(cornerRadius: QsRadius.card)
                    .strokeBorder(dashed ? QsColors.muted : QsColors.hairline, style: StrokeStyle(lineWidth: 1, dash: dashed ? [4, 4] : []))
            }
    }
}

/// A list inside one card: no padding, rows separated by `QsDivider`s.
struct QsListCard<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        QsCard(padding: EdgeInsets()) { content }
    }
}

/// 1pt hairline divider.
struct QsDivider: View {
    var inset: CGFloat = 0

    var body: some View {
        Rectangle().fill(QsColors.hairline).frame(height: QsSpacing.hairline).padding(.leading, inset)
    }
}

/// A square tile with centered content (icon tiles, the logo). Ground fill and hairline border by default.
struct IconTile<Content: View>: View {
    var size: CGFloat = 40
    var circle = false
    var background: Color = QsColors.ground
    var border: Color? = QsColors.hairline
    @ViewBuilder let content: Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: circle ? size / 2 : QsRadius.control)
        content
            .frame(width: size, height: size)
            .background(background, in: shape)
            .overlay {
                if let border { shape.strokeBorder(border, lineWidth: 1) }
            }
    }
}

/// The app mark: ink tile with the pie glyph (same as Android and web).
struct LogoTile: View {
    var size: CGFloat = 56

    var body: some View {
        IconTile(size: size, background: QsColors.inverse, border: nil) {
            QsIconView(.budgets, size: size * 30 / 56).foregroundStyle(QsColors.onInverse)
        }
        .clipShape(RoundedRectangle(cornerRadius: QsRadius.card))
    }
}

/// The page background, edge to edge.
extension View {
    func qsScreenBackground() -> some View {
        background(QsColors.ground.ignoresSafeArea())
    }
}
