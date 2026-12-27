import SwiftUI
@preconcurrency import Shared

/// The account settings sheet's balance alert (design/balance-alerts/custom-amounts.md §3): the Near-limit / Low balance
/// switch (one VoiceOver stop; on saves the default amount) and, while it's on, the viewer's off-for-you note and the help
/// lines; or a card's no-limit helper line. The amount field comes in phase C3.
struct BalanceAlertItemView: View {
    let item: BalanceAlertSheetItem
    let onSet: (Bool) -> Void
    let onTurnOn: (NotificationSwitch) -> Void

    var body: some View {
        switch onEnum(of: item) {
        case .control(let c):
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                QsListCard {
                    QsLabeledSwitch(label: c.title, isOn: Binding(get: { c.on }, set: onSet), description: c.description_)
                        .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                }
                if let note = c.offNote { OffForYouNote(note: note) { onTurnOn(note.`switch`) } }
                if !c.help.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(c.help, id: \.self) { HelperText(text: $0) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        case .helper(let helper):
            HelperText(text: helper.text).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// "Low balance alerts are off for you." + Turn on: inline at 1×, Turn on under the text at large sizes.
private struct OffForYouNote: View {
    let note: BalanceAlertOffNote
    let onTurnOn: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let text = Text(note.text).qsStyle(QsType.body).foregroundStyle(QsColors.ink).fixedSize(horizontal: false, vertical: true)
        let button = QsTextButton(text: note.actionLabel, action: onTurnOn)
        QsCard(padding: EdgeInsets(top: QsSpacing.xs, leading: QsSpacing.l, bottom: QsSpacing.xs, trailing: QsSpacing.xs)) {
            if typeSize.isLargeFontScale {
                VStack(alignment: .leading, spacing: 0) {
                    text.padding(.top, QsSpacing.s).padding(.trailing, QsSpacing.m)
                    // The button's own 12pt inset: its label lines up with the note's text.
                    button.padding(.leading, -QsSpacing.m)
                }
            } else {
                HStack(spacing: QsSpacing.s) {
                    text.frame(maxWidth: .infinity, alignment: .leading)
                    button.fixedSize()
                }
            }
        }
    }
}
