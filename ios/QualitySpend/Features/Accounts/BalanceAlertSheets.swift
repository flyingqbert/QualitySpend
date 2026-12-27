import SwiftUI
@preconcurrency import Shared

/// A balance alert's level list as the views use it (design/balance-alerts/plan.md §3.2): shared `BalanceAlertList`
/// (`<KotlinInt>` for Near-limit, `<KotlinLong>` for Low balance) with the level as one Swift type (nil = Off).
struct AlertLevelList {
    let kind: BalanceAlertKind
    let title: String
    let subtitle: String
    let backLabel: String
    let offNote: BalanceAlertOffNote?
    let options: [PickOption<Int64?>]
    let selectedIndex: Int
    let help: [String]

    init(_ l: BalanceAlertList<KotlinInt>) {
        self.init(l, options: l.options.map { o in
            let v = o.id.map { Int64($0.int32Value) }
            return PickOption(id: v, key: v.map(String.init) ?? "off", name: o.name, selected: o.selected)
        })
    }

    init(_ l: BalanceAlertList<KotlinLong>) {
        self.init(l, options: l.options.map { o in
            let v = o.id?.int64Value
            return PickOption(id: v, key: v.map(String.init) ?? "off", name: o.name, selected: o.selected)
        })
    }

    private init<T>(_ l: BalanceAlertList<T>, options: [PickOption<Int64?>]) {
        kind = l.kind
        title = l.title
        subtitle = l.subtitle
        backLabel = l.backLabel
        offNote = l.offNote
        self.options = options
        selectedIndex = Int(l.selectedIndex)
        help = l.help
    }

    static func rowId(_ key: String) -> String { "alert-level-\(key)" }

    /// The row the sheet scrolls to when the list opens.
    var selectedRowId: String? { options.indices.contains(selectedIndex) ? Self.rowId(options[selectedIndex].key) : nil }
}

/// The account settings sheet's balance alert (§3.1): the Near-limit / Low balance row (one VoiceOver stop, "Change";
/// at large text its value goes under the subtitle), or a card's no-limit helper line.
struct BalanceAlertItemView: View {
    let item: BalanceAlertSheetItem
    let onOpen: () -> Void

    var body: some View {
        switch onEnum(of: item) {
        case .row(let row):
            QsListCard {
                NavigationRow(title: row.title, subtitle: row.subtitle, trailing: row.trailing, stackTrailing: true, action: onOpen)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(row.accessibilityLabel)
                    .accessibilityHint(row.actionLabel)
                    .accessibilityAddTraits(.isButton)
            }
        case .helper(let helper):
            HelperText(text: helper.text).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// A balance alert's level list, swapped in for the account sheet's content (§3.2; no second sheet): back returns to
/// the sheet, a tap saves and goes back (no Done). The "off for you" note sits above the options and scrolls with them;
/// the sheet scrolls the selected level into view when the list opens (`AlertLevelList.selectedRowId`).
struct BalanceAlertListSheet: View {
    let list: AlertLevelList
    let onPick: (Int64?) -> Void
    let onTurnOn: (NotificationSwitch) -> Void
    let onBack: () -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: list.title, subtitle: list.subtitle, onBack: onBack, backLabel: list.backLabel, onClose: onClose) {
            if let note = list.offNote { OffForYouNote(note: note) { onTurnOn(note.`switch`) } }
            QsListCard {
                ForEach(Array(list.options.enumerated()), id: \.element.key) { i, o in
                    if i > 0 { QsDivider() }
                    OptionRow(title: o.name, selected: o.selected) { onPick(o.id) }
                        .id(AlertLevelList.rowId(o.key))
                }
            }
            VStack(alignment: .leading, spacing: 4) {
                ForEach(list.help, id: \.self) { HelperText(text: $0) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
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
