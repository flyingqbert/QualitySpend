import SwiftUI

/// A tab's top bar (Android `QsTopBar`): the screen title in Space Grotesk 26 on the ground, with optional trailing
/// actions. Root screens hide the system navigation bar and use this instead, so both apps look the same.
struct QsTopBar<Actions: View>: View {
    let title: String
    @ViewBuilder var actions: Actions

    var body: some View {
        HStack(alignment: .center, spacing: QsSpacing.xs) {
            Text(title).qsStyle(QsType.screenTitle).foregroundStyle(QsColors.ink)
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
    init(title: String) {
        self.init(title: title) { EmptyView() }
    }
}
