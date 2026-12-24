import Foundation
@preconcurrency import Shared

/// Whether Accounts shows Developer options on this device (design/onboarding/plan.md §9, shared `DevOptionsUnlock`):
/// always on debug builds (`QS_DEV_AUTH`, as Android's `DEV_AUTH_ENABLED`), else after 7 quick taps on the version line.
@MainActor @Observable
final class DevOptions {
    let debugBuild: Bool
    private(set) var optedIn: Bool
    @ObservationIgnored private let prefs: AppPreferences
    @ObservationIgnored private let now: () -> Int64
    @ObservationIgnored private var unlock = DevOptionsUnlock(taps: 0, lastTapAtMillis: nil)

    /// `now`: a monotonic clock in milliseconds (tests pass their own).
    init(prefs: AppPreferences, debugBuild: Bool = AppConfig.devAuthEnabled, now: (() -> Int64)? = nil) {
        self.prefs = prefs
        self.debugBuild = debugBuild
        self.now = now ?? { Int64(ProcessInfo.processInfo.systemUptime * 1000) }
        optedIn = prefs.devOptionsOn
    }

    /// The Developer options row shows on Accounts.
    var visible: Bool { DevOptionsUnlock.companion.visible(debugBuild: debugBuild, optedIn: optedIn) }
    /// The screen's Show developer options switch: production builds only.
    var showsSwitch: Bool { DevOptionsUnlock.companion.showsSwitch(debugBuild: debugBuild) }

    /// A tap on the version line: what to say (nil: nothing yet). Debug builds don't count.
    func tapVersion() -> String? {
        guard !debugBuild else { return nil }
        let r = unlock.tap(atMillis: now(), alreadyOn: optedIn)
        unlock = r.next
        if r.turnOn { setOptedIn(true) }
        return r.snackbar
    }

    /// Leaving Accounts starts the count again.
    func resetCount() { unlock = DevOptionsUnlock(taps: 0, lastTapAtMillis: nil) }

    func setOptedIn(_ on: Bool) {
        optedIn = on
        prefs.devOptionsOn = on
    }
}
