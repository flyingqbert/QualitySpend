import SwiftUI
import UserNotifications
@preconcurrency import Shared

/// The Accounts › Notifications sheet and the Accounts row's trailing (Android `NotificationsUiState`).
/// `timeList` non-nil: the sheet's content is swapped to that time list (never a second sheet).
struct NotificationsUiState {
    var open = false
    var view = NotificationsSheetView(loading: true, error: nil, staleError: nil, content: nil)
    var timeList: QuietTimeList?
    var entryTrailing: String?

    /// Pure mapper (Android `notificationsUiState`): snapshots build the exact state from it. `timeEdge`: the time list showing.
    static func map(
        settings: Loadable<NotificationSettingsDto>, permission: NotificationPermission?, is24Hour: Bool,
        open: Bool = true, timeEdge: QuietEdge? = nil
    ) -> NotificationsUiState {
        // Before the first read (a moment at most) the sheet shows no banner rather than a wrong one.
        let shown = permission ?? NotificationPermission.companion.Granted
        let display = NotificationSettingsDisplay.shared
        var s = NotificationsUiState()
        s.open = open
        s.view = display.sheet(settings: settings, permission: shown, is24Hour: is24Hour)
        if let timeEdge, let value = settings.value { s.timeList = display.timeList(settings: value, edge: timeEdge, is24Hour: is24Hour) }
        s.entryTrailing = display.entryTrailing(settings: settings.value, permission: permission)
        return s
    }
}

/// What this phone says about notifications (settings.md §3.2): `UNUserNotificationCenter` in the app, a fake in tests.
@MainActor
protocol NotificationDevice {
    func read() async -> PermissionInputsIos
    /// The system prompt (`requestAuthorization`); shows only while `.notDetermined` or `.provisional`.
    func requestAuthorization() async
    /// The app's notification settings page.
    func openSettings()
}

struct SystemNotificationDevice: NotificationDevice {
    func read() async -> PermissionInputsIos {
        let s = await UNUserNotificationCenter.current().notificationSettings()
        let status: IosAuthorization = switch s.authorizationStatus {
        case .denied: .denied
        case .authorized: .authorized
        case .provisional: .provisional
        case .ephemeral: .ephemeral
        default: .notDetermined
        }
        return PermissionInputsIos(status: status, alertsEnabled: s.alertSetting == .enabled)
    }

    func requestAuthorization() async {
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
    }

    func openSettings() {
        if let url = URL(string: UIApplication.openNotificationSettingsURLString) { UIApplication.shared.open(url) }
    }
}

/// The notifications sheet (Android `NotificationsViewModel`), hosted by Accounts (its row's trailing `Off` reads the
/// same state). Settings come from the shared `NotificationSettingsRepository` (optimistic, rolled back on failure);
/// the permission from what the phone says, read on open, on return to the app and after the system prompt.
@MainActor @Observable
final class NotificationsModel {
    private(set) var state = NotificationsUiState()
    private let repo: NotificationSettingsRepository
    private let device: NotificationDevice
    private let toasts: ToastCenter
    private let prefs: AppPreferences
    private var settings: Loadable<NotificationSettingsDto>
    private var permission: NotificationPermission?
    private var open = false
    private var timeEdge: QuietEdge?

    init(app: AppContainer, device: NotificationDevice = SystemNotificationDevice()) {
        repo = app.repos.notificationSettings
        toasts = app.toasts
        prefs = app.prefs
        self.device = device
        settings = app.repos.notificationSettings.settings.value
        remap()
    }

    func run() async {
        await readDevice()
        await repo.settings.observe { [weak self] in
            self?.settings = $0
            self?.remap()
        }
    }

    /// Whether this phone uses 24-hour time ("22:00" rather than "10:00 PM").
    static var is24Hour: Bool {
        !(DateFormatter.dateFormat(fromTemplate: "j", options: 0, locale: .current) ?? "").contains("a")
    }

    private func remap() {
        state = .map(settings: settings, permission: permission, is24Hour: Self.is24Hour, open: open, timeEdge: timeEdge)
    }

    func readDevice() async {
        permission = NotificationPermission.companion.from(inputs: await device.read())
        remap()
    }

    // MARK: Actions

    func show() {
        open = true
        timeEdge = nil
        remap()
        Task { [repo] in _ = try? await repo.refreshIfStale() }
        Task { await readDevice() }
    }

    func close() {
        open = false
        timeEdge = nil
        remap()
    }

    func retry() { Task { [repo] in _ = try? await repo.refresh() } }

    /// Back in the app (the phone's settings may have changed): read the permission again, refetch if stale.
    func resumed() {
        Task { await readDevice() }
        Task { [repo] in _ = try? await repo.refreshIfStale() }
    }

    func setEnabled(_ sw: NotificationSwitch, _ on: Bool) {
        // Turning one on before the OS was ever asked: the switch saves, then the system prompt shows (settings.md §3.2).
        if on && permission?.shouldAskOnSwitchOn == true { requestPermission() }
        Task { [repo] in report(try? await repo.setEnabled(switch: sw, on: on)) }
    }

    func openTime(_ edge: QuietEdge) {
        timeEdge = edge
        remap()
    }

    func backToMain() {
        timeEdge = nil
        remap()
    }

    func pickTime(_ time: String) {
        guard let edge = timeEdge else { return }
        timeEdge = nil
        remap()
        Task { [repo] in report(try? await repo.setQuietTime(edge: edge, time: time)) }
    }

    func bannerAction(_ action: PermissionBannerAction) {
        switch action {
        case .request: requestPermission()
        case .openSettings: device.openSettings()
        }
    }

    /// A switch turned on somewhere else (a balance alert list's Turn on, which saves through the same repository): ask
    /// for the OS permission if it was never asked, as a switch turned on here does.
    func switchTurnedOnElsewhere() {
        if permission?.shouldAskOnSwitchOn == true { requestPermission() }
    }

    /// Asked only from this sheet (settings.md §2.7) or a balance alert list's Turn on, always on a tap, never at launch.
    func requestPermission() {
        prefs.notificationPermissionRequested = true
        Task {
            await device.requestAuthorization()
            await readDevice()
        }
    }

    /// Saves say `AppError.message` (the repository already rolled back).
    private func report(_ r: ApiResult?) {
        if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.message) } else if r == nil { toasts.show(AppErrorOffline.shared.message) }
    }
}
