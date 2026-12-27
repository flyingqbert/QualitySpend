import SwiftUI
@preconcurrency import Shared

/// The account settings sheet's balance alert (design/balance-alerts/custom-amounts.md §3): the Near-limit / Low balance
/// switch (one VoiceOver stop; on saves the pre-fill, and its description carries Paused), and while it's on the amount
/// field (saves on the keyboard toolbar's Done, blur and the sheet closing; no Save button), the viewer's off-for-you
/// note and the help lines; or a card's no-limit helper line.
struct BalanceAlertItemView: View {
    let item: BalanceAlertSheetItem
    let onSet: (Bool) -> Void
    var onEditAmount: (String) -> Void = { _ in }
    var onSaveAmount: () -> Void = {}
    let onTurnOn: (NotificationSwitch) -> Void

    var body: some View {
        switch onEnum(of: item) {
        case .control(let c):
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                QsListCard {
                    QsLabeledSwitch(label: c.title, isOn: Binding(get: { c.on }, set: onSet), description: c.description_)
                        .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                }
                if c.on { amountField(c) }
                if let note = c.offNote { OffForYouNote(note: note) { onTurnOn(note.`switch`) } }
                if !c.help.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(c.help, id: \.self) { HelperText(text: $0) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            // The switch just turned on (not: the sheet opened with it on): the new field is announced, politely; focus
            // stays on the switch (§7).
            .onChange(of: c.on) { _, on in
                guard on else { return }
                var spoken = AttributedString("\(c.fieldLabel), $\(c.fieldText)")
                spoken.accessibilitySpeechAnnouncementPriority = .low
                AccessibilityNotification.Announcement(spoken).post()
            }
        case .helper(let helper):
            HelperText(text: helper.text).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// "Credit left at or below [$ 500]" / "Balance below [$ 500]". Never auto-focused (the default is usually right); a
    /// Paused amount keeps a plain border (the switch says why). Errors are shared words in ink with the glyph.
    private func amountField(_ c: BalanceAlertSheetItemControl) -> some View {
        QsTextField(
            label: c.fieldLabel, text: Binding(get: { c.fieldText }, set: onEditAmount), placeholder: c.placeholder,
            error: c.fieldError, keyboard: .decimalPad, onSubmit: onSaveAmount, prefix: "$",
            onFocusChange: { on in if !on { onSaveAmount() } }
        )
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
