import SwiftUI

/// A tab's top bar (Android `QsTopBar`): the screen title in Space Grotesk 26 on the ground, with optional trailing
/// actions. Root screens hide the system navigation bar and use this instead, so both apps look the same.
struct QsTopBar<Actions: View>: View {
    let title: String
    /// Pushed screens: a back chevron before the title (VoiceOver: `backLabel`).
    var onBack: (() -> Void)? = nil
    var backLabel = "Back"
    /// `.close` when it leaves instead of going back (a wizard's first step).
    var backIcon: QsIcon = .chevronLeft
    @ViewBuilder var actions: Actions

    var body: some View {
        HStack(alignment: .center, spacing: QsSpacing.xs) {
            if let onBack {
                QsIconButton(icon: backIcon, accessibilityLabel: backLabel, action: onBack).foregroundStyle(QsColors.ink)
                    .padding(.leading, -QsSpacing.m)
            }
            Text(title).qsStyle(onBack == nil ? QsType.screenTitle : QsType.monthTitle).foregroundStyle(QsColors.ink)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
            actions
        }
        .padding(.leading, QsSpacing.gutter)
        .padding(.trailing, QsSpacing.xs)
        .frame(minHeight: 56)
    }
}

extension QsTopBar where Actions == EmptyView {
    init(title: String, onBack: (() -> Void)? = nil, backLabel: String = "Back") {
        self.init(title: title, onBack: onBack, backLabel: backLabel) { EmptyView() }
    }
}
