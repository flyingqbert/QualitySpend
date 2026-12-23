import UserNotifications
@preconcurrency import Shared

/// Notification identifiers (design/push-notifications/delivery.md §6.2, events.md §4.4). A remote alert's identifier is
/// its `apns-collapse-id`, which is the payload's `nid`.
enum PushIds {
    static let mute = "MUTE"
    static let muteAll = "MUTE_ALL"
    static let fix = "FIX"
    static let undo = "UNDO"
    static let muteDoneCategory = "MUTE_DONE"
    /// Our local notifications carry this key in `userInfo` (a remote one never does).
    static let localKey = "qsLocal"

    static func muting(_ nid: String) -> String { "muting-\(nid)" }
    static func muteDone(_ nid: String) -> String { "\(muteDonePrefix)\(nid)" }
    static func muteFailed(_ nid: String) -> String { "mute-failed-\(nid)" }
    static func undoFailed(_ nid: String) -> String { "undo-failed-\(nid)" }
    static let muteDonePrefix = "mute-done-"
}

/// What the responder posts and removes: `UNUserNotificationCenter` in the app, a recorder in tests.
@MainActor
protocol NotificationPosting: AnyObject {
    /// A local notification now (passive, no sound): `category` gives it an action (`MUTE_DONE`'s Undo).
    func post(id: String, _ notification: PostedNotification, category: String?, userInfo: [String: String]) async
    /// Delivered and pending notifications with these identifiers.
    func remove(_ ids: [String])
}

/// One mute or undo call (shared `MuteRunner`). `lastTry`: the answer can't be `Retry` (the failure shows instead).
protocol MuteRunning {
    func run(_ req: MuteRequest, undo: Bool, lastTry: Bool) async -> MuteStep
}

/// The app's: shared `MuteRunner` over the API. The last try runs as if the retry window were over, so a retryable
/// error answers with the failure notice instead of `Retry`.
struct SharedMuteRunner: MuteRunning {
    let runner: MuteRunner

    func run(_ req: MuteRequest, undo: Bool, lastTry: Bool) async -> MuteStep {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let tappedAt = lastTry ? now - NotificationMutes.shared.RETRY_WINDOW_MS : now
        return (try? await runner.run(req: req, undo: undo, tappedAt: tappedAt)) ?? MuteStepRetry.shared
    }
}

/// The platform-free half of iOS notifications (delivery.md §6.2), apart from `UNUserNotificationCenter` so it can be
/// tested: the recipient guard, what a tap or an action opens, and Mute / Mute all / Undo with their local notices.
@MainActor
final class NotificationResponder {
    /// iOS gives a background action about 30 s: two calls (up to 5 s each) and this wait fit well inside it.
    static let retryWait: Duration = .seconds(8)
    /// How long a confirmation stays before the next foreground removes it (shared `UNDO_TIMEOUT_MS`).
    static let confirmationShown: TimeInterval = TimeInterval(PushNotifications.shared.UNDO_TIMEOUT_MS) / 1000

    private let poster: NotificationPosting
    private let mutes: () -> MuteRunning?
    private let deviceId: () -> String?
    private let open: (NotificationRoute) -> Void
    private let sleep: (Duration) async -> Void

    init(
        poster: NotificationPosting, mutes: @escaping () -> MuteRunning?, deviceId: @escaping () -> String?,
        open: @escaping (NotificationRoute) -> Void, sleep: @escaping (Duration) async -> Void = { try? await Task.sleep(for: $0) }
    ) {
        self.poster = poster
        self.mutes = mutes
        self.deviceId = deviceId
        self.open = open
        self.sleep = sleep
    }

    /// `userInfo` as strings (FCM data values are strings; `aps` and anything else is left out).
    nonisolated static func strings(_ userInfo: [AnyHashable: Any]) -> [String: String] {
        var out: [String: String] = [:]
        for (k, v) in userInfo {
            guard let key = k as? String else { continue }
            if let s = v as? String { out[key] = s } else if let n = v as? NSNumber { out[key] = n.stringValue }
        }
        return out
    }

    /// The recipient guard (shared `PushNotifications.accept`): a remote push names this install's registered device
    /// row; a local notice carries the `to` it was posted for.
    func accepts(_ info: [String: String]) -> Bool {
        let guardRule = PushNotifications.shared
        if info[PushIds.localKey] != nil { return guardRule.accept(to: info[PushPayload.companion.TO], registeredDeviceId: deviceId()) }
        guard let route = PushPayload.companion.parseRouting(map: info) else { return false }
        return guardRule.accept(route: route, registeredDeviceId: deviceId())
    }

    /// `willPresent` in the foreground: a banner and the list, like Android's heads-up; nothing when the guard fails.
    func presentation(_ info: [String: String]) -> UNNotificationPresentationOptions {
        accepts(info) ? [.banner, .list] : []
    }

    /// `didReceive`: the tap or one of the actions. Ignored when the guard fails (signed out, another person's push).
    func respond(action: String, info: [String: String]) async {
        guard accepts(info) else { return }
        if info[PushIds.localKey] != nil {
            switch action {
            case PushIds.undo:
                if let req = MuteRequest.companion.decode(map: info) { await mute(req, undo: true) }
            case UNNotificationDefaultActionIdentifier:
                if let route = NotificationRouteCompanion.shared.decode(map: info) { open(route) }
            default: break
            }
            return
        }
        guard let route = PushPayload.companion.parseRouting(map: info) else { return }
        switch action {
        case PushIds.mute, PushIds.muteAll:
            if let req = PushNotifications.shared.muteRequest(r: route) { await mute(req, undo: false) }
        case PushIds.fix:
            open(NotificationRouteCompanion.shared.fix(r: route) ?? NotificationRouteCompanion.shared.tap(r: route))
        case UNNotificationDefaultActionIdentifier:
            open(NotificationRouteCompanion.shared.tap(r: route))
        default: break
        }
    }

    /// delivery.md §6.2 steps 1–3: the call first (the alert stays while it runs), one retry after `retryWait` with a
    /// passive "Muting Groceries…" notice, then the confirmation with Undo or the failure. Nothing sleeps to remove the
    /// confirmation (that would outlast iOS's ~30 s for a background action): the next foreground removes it once it's
    /// over 10 s old (`staleConfirmations`), and Undo removes it.
    func mute(_ req: MuteRequest, undo: Bool) async {
        guard let runner = mutes() else { return }
        var step = await runner.run(req, undo: undo, lastTry: false)
        if step is MuteStepRetry {
            let progress = undo ? PushNotifications.shared.unmuting(req: req) : PushNotifications.shared.muting(req: req)
            await poster.post(id: PushIds.muting(req.nid), progress, category: nil, userInfo: [:])
            await sleep(Self.retryWait)
            step = await runner.run(req, undo: undo, lastTry: true)
            poster.remove([PushIds.muting(req.nid)])
        }
        let done = PushIds.muteDone(req.nid)
        switch onEnum(of: step) {
        case .show(let show):
            let n = show.notification
            if n.action is NotificationActionUndo {
                // Muted: the alert goes, the confirmation (with Undo) takes its place.
                poster.remove([req.nid, PushIds.muteFailed(req.nid)])
                await poster.post(id: done, n, category: PushIds.muteDoneCategory, userInfo: localInfo(req, tap: n.tap))
            } else if undo {
                // The confirmation goes; the failure says why (its tap opens the category).
                poster.remove([done])
                await poster.post(id: PushIds.undoFailed(req.nid), n, category: nil, userInfo: localInfo(req, tap: n.tap))
            } else {
                // The alert stays, so Mute can be tapped again later.
                await poster.post(id: PushIds.muteFailed(req.nid), n, category: nil, userInfo: localInfo(req, tap: n.tap))
            }
        case .remove:
            // Undo done, signed out meanwhile, or the month is over: nothing left to show.
            poster.remove(undo ? [done] : [req.nid, done])
        case .retry:
            break
        }
    }

    /// Confirmations shown for over 10 s (`delivered`: identifier and delivery date), removed when the app comes to the
    /// foreground or launches.
    static func staleConfirmations(_ delivered: [(id: String, date: Date)], now: Date = Date()) -> [String] {
        delivered.filter { $0.id.hasPrefix(PushIds.muteDonePrefix) && now.timeIntervalSince($0.date) >= confirmationShown }.map(\.id)
    }

    // MARK: Local notifications' userInfo

    /// What a local notice carries (shared codecs): the mute for Undo, where its tap opens, and the device row it was
    /// posted for (the guard's `to`).
    func localInfo(_ req: MuteRequest, tap: NotificationRoute?) -> [String: String] {
        var info = (tap?.encode() ?? [:]).merging(req.encode()) { $1 }
        info[PushIds.localKey] = "1"
        if let id = deviceId() { info[PushPayload.companion.TO] = id }
        return info
    }
}

/// The categories registered at launch (events.md §4.4): action titles are fixed here, so iOS uses the short mute
/// labels (delivery.md §11 decision 1); each has its hidden-preview placeholder and summary format from shared copy.
enum NotificationCategories {
    static func all() -> Set<UNNotificationCategory> {
        let copy = NotificationCopy.shared
        // Mute, Mute all and Undo run in the background from the lock screen (they only silence alerts); Fix opens the app.
        let mute = UNNotificationAction(identifier: PushIds.mute, title: copy.muteActionIos(many: false), options: [])
        let muteAll = UNNotificationAction(identifier: PushIds.muteAll, title: copy.muteActionIos(many: true), options: [])
        let fix = UNNotificationAction(identifier: PushIds.fix, title: copy.FIX_CONNECTION, options: [.foreground])
        let undo = UNNotificationAction(identifier: PushIds.undo, title: copy.UNDO, options: [])
        let actions: [String: [UNNotificationAction]] = [
            "OVER_BUDGET": [mute], "OVER_BUDGET_MANY": [muteAll], "REAUTH": [fix], PushIds.muteDoneCategory: [undo],
        ]
        return Set(copy.iosCategories.map { id, texts in
            UNNotificationCategory(
                identifier: id, actions: actions[id] ?? [], intentIdentifiers: [],
                hiddenPreviewsBodyPlaceholder: texts.first as String? ?? "", categorySummaryFormat: texts.second as String? ?? "",
                options: []
            )
        })
    }
}
