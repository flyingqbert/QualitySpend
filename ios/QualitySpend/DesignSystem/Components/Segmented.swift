import SwiftUI

/// A pill switch between 2–3 sides of a screen (Android `QsSegmentedControl`): surface with a hairline, the selected
/// side on accent-soft in accent and semibold (never color alone), each cell a 48pt target.
struct QsSegmentedControl: View {
    let options: [String]
    let selected: Int
    let onSelect: (Int) -> Void
    @Namespace private var highlight

    var body: some View {
        HStack(spacing: 0) {
            ForEach(options.indices, id: \.self) { i in
                let on = i == selected
                Button { onSelect(i) } label: {
                    Text(options[i])
                        .qsStyle(on ? QsType.labelStrong : QsType.label)
                        .foregroundStyle(on ? QsColors.accent : QsColors.muted)
                        .lineLimit(1)
                        .padding(.horizontal, QsSpacing.s)
                        .frame(maxWidth: .infinity, minHeight: QsSpacing.touchTarget)
                        .background {
                            if on {
                                Capsule().fill(QsColors.accentSoft).padding(4).matchedGeometryEffect(id: "pill", in: highlight)
                            }
                        }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? [.isSelected, .isButton] : .isButton)
                .accessibilityHint("Tab \(i + 1) of \(options.count)")
            }
        }
        .animation(.spring(duration: 0.3), value: selected)
        .background { Capsule(style: .circular).fill(QsColors.surface) }
        .overlay { Capsule(style: .circular).strokeBorder(QsColors.hairline) }
    }
}
