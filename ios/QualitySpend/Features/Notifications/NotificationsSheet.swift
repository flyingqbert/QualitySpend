import SwiftUI
@preconcurrency import Shared

/// What the sheet's views can do (the model, or no-ops in snapshots).
struct NotificationsActions {
    var close: () -> Void = {}
    var retry: () -> Void = {}
    var setEnabled: (NotificationSwitch, Bool) -> Void = { _, _ in }
    var openTime: (QuietEdge) -> Void = { _ in }
    var back: () -> Void = {}
    var pickTime: (String) -> Void = { _ in }
    var banner: (PermissionBannerAction) -> Void = { _ in }
    /// A row whose event is off in the phone's settings (Android channels; iOS has none, so this opens the app's page).
    var openSettings: () -> Void = {}
}

extension NotificationsActions {
    @MainActor init(_ m: NotificationsModel, openSettings: @escaping () -> Void) {
        self.init(
            close: m.close, retry: m.retry, setEnabled: m.setEnabled, openTime: m.openTime, back: m.backToMain,
            pickTime: m.pickTime, banner: m.bannerAction, openSettings: openSettings
        )
    }
}

/// Presents the notifications sheet over a screen (Accounts): one sheet whose content swaps to the time list and back,
/// sized to its content, opened at the selected time. Reads the permission again whenever the app comes back.
struct NotificationsSheetHost: ViewModifier {
    let model: NotificationsModel
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: Binding(get: { model.state.open }, set: { if !$0 { model.close() } })) {
                let list = model.state.timeList
                SizedSheet(scrollTarget: list.map { NotificationsSheet.rowId(list: $0, index: Int($0.selectedIndex)) }) {
                    NotificationsSheet(state: model.state, actions: NotificationsActions(model, openSettings: SystemNotificationDevice().openSettings))
                }
            }
            .onChange(of: scenePhase) { _, phase in if phase == .active { model.resumed() } }
    }
}

extension View {
    func notificationsSheet(_ model: NotificationsModel) -> some View { modifier(NotificationsSheetHost(model: model)) }
}

/// Accounts › Notifications (design/push-notifications/settings-sheet.md): a switch per event and quiet hours; with quiet
/// hours on, Starts / Ends swap the content to the time list (back returns). Stateless: snapshots render it directly.
struct NotificationsSheet: View {
    let state: NotificationsUiState
    var actions = NotificationsActions()

    static func rowId(list: QuietTimeList, index: Int) -> String {
        let options = list.options
        return "time-\(options.indices.contains(index) ? String(describing: options[index].id) : "")"
    }

    var body: some View {
        let display = NotificationSettingsDisplay.shared
        if let list = state.timeList {
            QsSheetContent(title: list.title, onBack: actions.back, backLabel: list.backLabel, onClose: actions.close) {
                TimeListView(list: list, onPick: actions.pickTime)
            }
        } else {
            QsSheetContent(title: display.SHEET_TITLE, onClose: actions.close) {
                MainContent(view: state.view, actions: actions)
            }
        }
    }
}

private struct MainContent: View {
    let view: NotificationsSheetView
    let actions: NotificationsActions

    var body: some View {
        if view.loading {
            SkeletonList(rows: 4)
            SkeletonList(rows: 3)
        } else if let error = view.error {
            ErrorState(message: error, title: NotificationSettingsDisplay.shared.LOAD_ERROR_TITLE, onRetry: actions.retry)
        } else if let content = view.content {
            if let stale = view.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if let banner = content.banner { PermissionBannerCard(banner: banner) { actions.banner(banner.action) } }
            QsListCard {
                ForEach(Array(content.events.enumerated()), id: \.element.`switch`) { i, row in
                    if i > 0 { QsDivider() }
                    EventRow(row: row, actions: actions)
                }
            }
            QuietHoursCardView(card: content.quietHours, actions: actions)
        }
    }
}

private struct EventRow: View {
    let row: NotificationEventRow
    let actions: NotificationsActions

    var body: some View {
        switch onEnum(of: row) {
        case .toggle(let t):
            SwitchRow(title: t.title, description: t.description_, checked: t.checked, spokenName: t.accessibilityLabel) {
                actions.setEnabled(t.`switch`, $0)
            }
        case .channelOff(let c):
            NavigationRow(title: c.title, subtitle: c.subtitle, trailing: c.trailing, action: actions.openSettings)
                .accessibilityLabel(c.accessibilityLabel)
                .accessibilityHint(c.actionLabel)
        }
    }
}

/// One stop for VoiceOver: "Over budget alerts. When a category goes over its budget this month.", then the state.
private struct SwitchRow: View {
    let title: String
    let description: String
    let checked: Bool
    let spokenName: String
    let onChange: (Bool) -> Void

    var body: some View {
        QsLabeledSwitch(
            label: title, isOn: Binding(get: { checked }, set: onChange), description: description,
            accessibilityLabel: "\(spokenName). \(description)"
        )
        .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.s)
    }
}

private struct QuietHoursCardView: View {
    let card: QuietHoursCard
    let actions: NotificationsActions
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let large = typeSize.isLargeFontScale
        QsListCard {
            SwitchRow(title: card.title, description: card.description_, checked: card.checked, spokenName: card.accessibilityLabel) {
                actions.setEnabled(.quietHours, $0)
            }
            ForEach(card.times, id: \.edge) { t in
                QsDivider()
                // At large text the value moves under the title, so the title keeps the width.
                NavigationRow(title: t.title, subtitle: large ? t.value : nil, trailing: large ? nil : t.value) { actions.openTime(t.edge) }
                    .accessibilityLabel(t.accessibilityLabel)
                    .accessibilityHint(t.actionLabel)
            }
        }
    }
}

/// Neutral (surface, muted BellOff, ink text): an off permission isn't a warning state.
private struct PermissionBannerCard: View {
    let banner: PermissionBanner
    let onTap: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let large = typeSize.isLargeFontScale
        QsCard(spacing: QsSpacing.m) {
            HStack(alignment: .top, spacing: QsSpacing.m) {
                QsIconView(.bellOff, size: 20).foregroundStyle(QsColors.muted).padding(.top, 2)
                VStack(alignment: .leading, spacing: 2) {
                    Text(banner.title).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                    Text(banner.body).qsStyle(QsType.caption).foregroundStyle(QsColors.ink).fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if !large { QsSecondaryButton(text: banner.actionLabel, size: .small, action: onTap).fixedSize() }
            }
            if large { QsSecondaryButton(text: banner.actionLabel, action: onTap) }
        }
    }
}

/// settings.md §2.5: 48 half-hour times, the current one checked (the host scrolls to it); a tap saves and goes back.
/// The other edge's time can't be picked, and says why.
private struct TimeListView: View {
    let list: QuietTimeList
    let onPick: (String) -> Void

    var body: some View {
        QsListCard {
            ForEach(Array(list.options.enumerated()), id: \.offset) { i, o in
                let id = String(describing: o.id)
                if i > 0 { QsDivider() }
                OptionRow(title: o.name, selected: o.selected, subtitle: o.subtitle, enabled: o.enabled) { onPick(id) }
                    .id(NotificationsSheet.rowId(list: list, index: i))
            }
        }
    }
}
