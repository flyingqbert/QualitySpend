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
    /// At large text the actions get a row of their own under the title, as Android's bar always does. The title then stays
    /// on one line, and the bar as tall as it is, whether `titleAction` is there or not.
    var stacksActions = false
    /// A text button that ends a mode ("Cancel" while selecting), always beside the title.
    var titleAction: (label: String, action: () -> Void)? = nil
    /// VoiceOver can be moved to the title: `qsTopBarTitleFocus` in this binding.
    var focus: AccessibilityFocusState<String?>.Binding? = nil
    @ViewBuilder var actions: Actions
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if stacksActions && typeSize.isLargeFontScale {
            VStack(alignment: .leading, spacing: 0) {
                bar(stacked: true)
                actions
            }
        } else {
            bar(stacked: false)
        }
    }

    private func bar(stacked: Bool) -> some View {
        HStack(alignment: .center, spacing: QsSpacing.xs) {
            if let onBack {
                QsIconButton(icon: backIcon, accessibilityLabel: backLabel, action: onBack).foregroundStyle(QsColors.ink)
                    .padding(.leading, -QsSpacing.m)
            }
            Text(title).qsStyle(onBack == nil ? QsType.screenTitle : QsType.monthTitle).foregroundStyle(QsColors.ink)
                .lineLimit(stacked ? 1 : nil)
                .minimumScaleFactor(stacked ? 0.5 : 1)
                .accessibilityAddTraits(.isHeader)
                .modifier(FocusTarget(focus: focus, id: qsTopBarTitleFocus))
                .frame(maxWidth: .infinity, alignment: .leading)
            if stacked {
                // As tall as the title at full size and the button, both there or not.
                ZStack {
                    Text(verbatim: "A").qsStyle(onBack == nil ? QsType.screenTitle : QsType.monthTitle)
                    QsTextButton(text: "A") {}
                }
                .fixedSize()
                .frame(width: 0)
                .hidden()
            } else {
                actions
            }
            if let titleAction {
                QsTextButton(text: titleAction.label, action: titleAction.action).fixedSize()
            }
        }
        .padding(.leading, QsSpacing.gutter)
        .padding(.trailing, QsSpacing.xs)
        .frame(minHeight: 56)
    }
}

/// `QsTopBar(focus:)`'s value for the title.
let qsTopBarTitleFocus = "title"

/// `accessibilityFocused` when there's a focus binding.
struct FocusTarget: ViewModifier {
    let focus: AccessibilityFocusState<String?>.Binding?
    let id: String

    func body(content: Content) -> some View {
        if let focus { content.accessibilityFocused(focus, equals: id) } else { content }
    }
}

extension QsTopBar where Actions == EmptyView {
    init(title: String, onBack: (() -> Void)? = nil, backLabel: String = "Back") {
        self.init(title: title, onBack: onBack, backLabel: backLabel) { EmptyView() }
    }
}
