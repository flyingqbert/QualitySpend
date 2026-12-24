import SwiftUI
@preconcurrency import Shared

/// One showing of Getting started: the pages it opened with (a role change while it's open doesn't move them), and
/// whether it's a replay (Accounts, Developer options), which never counts as seen.
struct WelcomeShowing: Identifiable {
    let id = UUID()
    let pages: [WelcomePage]
    let replay: Bool
}

/// Getting started, hosted once by the shell (design/onboarding/plan.md §1): opens by itself when shared `welcomeDue`
/// says so (after `me` loads, nothing above it in `ShellSheetOrder` open or waiting, not on a run a notification tap or
/// Fix connection started), and on demand as a replay. Seen (`SessionRepository.markGuideSeen`, pending on disk before
/// the `PUT`) is written the first time the alerts page opens or the person moves to leave, whichever comes first.
@MainActor @Observable
final class WelcomeModel {
    private(set) var showing: WelcomeShowing?
    private(set) var permission: PermissionStatus?

    @ObservationIgnored private let session: SessionRepository
    @ObservationIgnored private let device: NotificationDevice
    @ObservationIgnored private let prefs: AppPreferences
    @ObservationIgnored private let toasts: ToastCenter
    @ObservationIgnored private let pendingSeen: (String) -> Set<String>
    /// What's above Getting started right now, and what this run went through (`ShellSheetOrder.blocks`).
    @ObservationIgnored private var busy: Set<ShellSheet> = []
    @ObservationIgnored private var thisRun: Set<ShellSheet> = []
    /// This showing has written seen.
    @ObservationIgnored private var written = false
    /// People it opened by itself for on this run: it doesn't open twice while their seen is still on its way to `me`.
    @ObservationIgnored private var openedFor: Set<String> = []
    /// Turn on notifications is waiting on the system prompt (a second tap does nothing).
    @ObservationIgnored private var asking = false

    init(app: AppContainer, device: NotificationDevice = SystemNotificationDevice(), pendingSeen: ((String) -> Set<String>)? = nil) {
        session = app.repos.session
        prefs = app.prefs
        toasts = app.toasts
        self.device = device
        self.pendingSeen = pendingSeen ?? { IosGuides().pendingNow(personId: $0) }
    }

    /// Run from the shell's `.task`: reads the permission, then follows `me`.
    func run() async {
        await readPermission()
        await session.me.observe { [weak self] _ in self?.evaluate() }
    }

    /// The shell's state changed: `busy` is what's open or waiting above Getting started; `notificationRoute` and
    /// `fixing` latch for the rest of the run.
    func shellChanged(joinFamily: Bool, plaidBusy: Bool, notificationRoute: Bool, fixing: Bool) {
        var b: Set<ShellSheet> = []
        if joinFamily { b.insert(.joinFamily) }
        if plaidBusy || fixing { b.insert(.reauth) }
        busy = b
        if notificationRoute { thisRun.insert(.notificationRoute) }
        if fixing { thisRun.insert(.reauth) }
        // A tap on a notification while it's open by itself: the person came to act. It opens again on the next start
        // unless it was already seen.
        if notificationRoute, let s = showing, !s.replay {
            showing = nil
        }
        evaluate()
    }

    private func evaluate() {
        guard showing == nil, let me = session.me.value.value, !openedFor.contains(me.userId) else { return }
        let blocked = ShellSheetOrder.shared.blocks(sheet: .welcome, busy: busy, thisRun: thisRun)
        guard WelcomeGuideKt.welcomeDue(me: me, platform: .phone, pendingSeen: pendingSeen(me.userId), shellBusy: blocked) else { return }
        openedFor.insert(me.userId)
        open(me, replay: false)
    }

    /// Accounts › Getting started and Developer options: at page 1, as this person and this phone are now. Never seen.
    func replay() {
        guard showing == nil else { return }
        open(session.me.value.value, replay: true)
    }

    private func open(_ me: Me?, replay: Bool) {
        let caps = FamilyCapabilities.companion.of(me: me)
        // Before `me` loads (a replay only): an owner's pages.
        let manages = me == nil || caps.canManageBanks
        let pages = WelcomeGuideKt.welcomePages(
            canManageBanks: manages, canJoinFamily: caps.canJoinFamily, ownerName: me?.familyOwnerName, platform: .phone
        )
        written = false
        asking = false
        showing = WelcomeShowing(pages: pages, replay: replay)
        Task { await readPermission() }
    }

    // MARK: While it's open

    /// A page opened: the alerts page writes seen.
    func pageOpened(_ page: Int) {
        guard let s = showing else { return }
        if WelcomeSeen.shared.writesOnPage(page: Int32(page), platform: .phone, alreadyWritten: written, replay: s.replay) { writeSeen() }
    }

    /// ×, Not now, plain Skip, Done; and (from the sheet) a swipe down.
    func close() {
        guard let s = showing else { return }
        if WelcomeSeen.shared.writesOnLeave(alreadyWritten: written, replay: s.replay) { writeSeen() }
        showing = nil
    }

    /// The last page's primary button.
    func finish(_ action: WelcomeFinishAction) {
        switch action {
        case .requestPermission:
            guard !asking else { return }
            asking = true
            if let s = showing, WelcomeSeen.shared.writesOnLeave(alreadyWritten: written, replay: s.replay) { writeSeen() }
            // On disk before the prompt shows (§1.3 rule 3).
            prefs.notificationPermissionRequested = true
            Task {
                await device.requestAuthorization()
                await readPermission()
                asking = false
                showing = nil
                let allowed = permission == .granted || permission == .quiet
                toasts.show(WelcomeText.shared.permissionResult(allowed: allowed))
            }
        case .openSettings:
            close()
            device.openSettings()
        case .close:
            close()
        }
    }

    /// Back in the app (the phone's settings may have changed).
    func resumed() { Task { await readPermission() } }

    private func readPermission() async {
        permission = NotificationPermission.companion.from(inputs: await device.read()).status
    }

    private func writeSeen() {
        written = true
        Task { [session] in _ = try? await session.markGuideSeen(guide: Me.companion.GUIDE_WELCOME) }
    }
}
