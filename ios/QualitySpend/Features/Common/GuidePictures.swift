import SwiftUI

// Pieces a walkthrough's pictures share (Bills' "How to use Bills", Getting started).

/// The muted arrow between a picture's before and after: sideways, or down when they stack.
struct GuideArrow: View {
    let down: Bool

    var body: some View {
        QsIconView(.arrowRight, size: 20).foregroundStyle(QsColors.muted).rotationEffect(.degrees(down ? 90 : 0))
    }
}

/// Two things with an arrow from one to the other: side by side, or stacked at large text.
struct BeforeAfter<Before: View, After: View>: View {
    @ViewBuilder let before: Before
    @ViewBuilder let after: After
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isLargeFontScale {
            VStack(spacing: QsSpacing.s) {
                before
                GuideArrow(down: true)
                after
            }
        } else {
            HStack(spacing: QsSpacing.s) {
                before.frame(maxWidth: .infinity)
                GuideArrow(down: false)
                after.frame(maxWidth: .infinity)
            }
        }
    }
}
