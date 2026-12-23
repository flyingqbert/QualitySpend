import OSLog
import UIKit
import UserNotifications
@preconcurrency import FirebaseCore
@preconcurrency import FirebaseMessaging
@preconcurrency import Shared

/// Where this install's FCM registration token comes from (Firebase Messaging in the app; nil without
/// `GoogleService-Info.plist`, so push is off and sign-out only clears what's stored).
@MainActor
protocol PushTokenSource: AnyObject {
    /// Called with every token Firebase hands out (the first one after the APNs token, and each refresh).
    var onToken: ((String) -> Void)? { get set }
    func setApnsToken(_ token: Data)
    /// The current token, or nil while there's no APNs token yet (or no team: see `PushCenter`).
    func token() async -> String?
    func deleteToken() async
}

/// iOS notifications (design/push-notifications/delivery.md §6.2): the `UNUserNotificationCenter` delegate and categories,
/// APNs → FCM token → the shared register-on-start rule (`PushTokenRegistrar`, platform `ios`), and sign-out cleanup.
/// What a tap or an action does is `NotificationResponder`.
///
/// **No Apple team yet** (gate G1, ios/PLAN.md §7a): the `.dev` app has the `aps-environment` entitlement, but an
/// unsigned build can't register with APNs, so `registerForRemoteNotifications` fails, `didFailToRegister` logs it once,
/// and nothing is sent to the server. Local and `xcrun simctl push` notifications still work (`ios/dev/push/`).
@MainActor
final class PushCenter: NSObject {
    private let tokens: PushTokenSource?
    private let push: () -> IosPush?
    private(set) var responder: NotificationResponder!
    private let center = UNUserNotificationCenter.current()
    private let log = Logger(subsystem: "com.qualityspend.app", category: "push")
    /// `Me.deviceId` while signed in, for a token that arrives after sign-in (APNs answers asynchronously).
    private var deviceId: String?

    /// How long "Sign out of this device" waits for `DELETE /v1/devices/push-token` (revoking clears it too).
    static let unregisterWait: Duration = .seconds(3)

    /// `push` gives the shared pieces of the running Koin graph (it's restarted when Debug switches servers);
    /// `deviceId` is the recipient guard's device row; `open` routes a tap into the app.
    init(tokens: PushTokenSource?, push: @escaping () -> IosPush?, deviceId: @escaping () -> String?, open: @escaping (NotificationRoute) -> Void) {
        self.tokens = tokens
        self.push = push
        super.init()
        responder = NotificationResponder(
            poster: SystemNotificationPoster(), mutes: { push().map { SharedMuteRunner(runner: $0.muteRunner()) } },
            deviceId: deviceId, open: open
        )
    }

    /// At launch (`didFinishLaunching`), so a tap that launched the app reaches the delegate.
    func start() {
        center.delegate = self
        center.setNotificationCategories(NotificationCategories.all())
        tokens?.onToken = { [weak self] token in Task { await self?.sync(token) } }
        removeStaleConfirmations()
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.removeStaleConfirmations() }
        }
    }

    /// Mute confirmations past their 10 s, at launch and each time the app comes to the foreground.
    private func removeStaleConfirmations() {
        Task {
            let delivered = await center.deliveredNotifications().map { (id: $0.request.identifier, date: $0.date) }
            let stale = NotificationResponder.staleConfirmations(delivered)
            if !stale.isEmpty { center.removeDeliveredNotifications(withIdentifiers: stale) }
        }
    }

    /// After sign-in and on every start while signed in, with `Me.deviceId`. No permission is needed for the token.
    func signedIn(deviceId: String) async {
        self.deviceId = deviceId
        UIApplication.shared.registerForRemoteNotifications()
        if let token = await tokens?.token() { await sync(token) }
    }

    func didRegister(apnsToken: Data) { tokens?.setApnsToken(apnsToken) }

    /// Expected until gate G1 (no team, so no valid `aps-environment`): quiet, logged once per launch.
    func didFailToRegister(_ error: Error) {
        log.info("Remote notifications unavailable: \(error.localizedDescription, privacy: .public)")
    }

    private func sync(_ token: String) async {
        guard let registrar = push()?.registrar else { return }
        let result = if let deviceId { try? await registrar.sync(token: token, deviceId: deviceId) } else { try? await registrar.tokenRefreshed(token: token) }
        // Never the token itself.
        if let failed = result as? PushTokenSyncResultFailed {
            log.info("Push token not registered: \(failed.error.readMessage, privacy: .public)")
        } else {
            log.info("Push token: \(String(describing: result), privacy: .public)")
        }
    }

    /// "Sign out of this device" while still online: best effort and bounded.
    func unregister() async {
        guard let registrar = push()?.registrar else { return }
        await withCheckedContinuation { (done: CheckedContinuation<Void, Never>) in
            let once = ResumeOnce(done)
            Task { _ = try? await registrar.unregister(); once.resume() }
            Task { try? await Task.sleep(for: Self.unregisterWait); once.resume() }
        }
    }

    /// First thing at every local sign-out: the store (so nothing arriving later passes the guard), then what's shown,
    /// then APNs and FCM (local, works offline; the FCM delete isn't awaited).
    func signedOut() async {
        deviceId = nil
        try? await push()?.registrar.signedOut()
        center.removeAllDeliveredNotifications()
        center.removeAllPendingNotificationRequests()
        UIApplication.shared.unregisterForRemoteNotifications()
        if let tokens { Task { await tokens.deleteToken() } }
    }

    /// A background action (Mute, Undo) runs inside a background task (iOS allows about 30 s). If iOS ends it first, the
    /// expiry handler calls `done` right away and ends the task; `done` runs once either way.
    fileprivate func handle(action: String, info: [String: String], done: @escaping () -> Void) async {
        let box = BackgroundTaskBox(done: done)
        box.id = UIApplication.shared.beginBackgroundTask(withName: "push-action") { box.finish() }
        await responder.respond(action: action, info: info)
        box.finish()
    }
}

extension PushCenter: UNUserNotificationCenterDelegate {
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        let info = NotificationResponder.strings(notification.request.content.userInfo)
        nonisolated(unsafe) let done = completionHandler
        Task { @MainActor in done(self.responder.presentation(info)) }
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let action = response.actionIdentifier
        let info = NotificationResponder.strings(response.notification.request.content.userInfo)
        nonisolated(unsafe) let done = completionHandler
        Task { @MainActor in await self.handle(action: action, info: info, done: done) }
    }
}

/// Resumes its continuation the first time only (the call or the timeout, whichever ends first).
@MainActor
private final class ResumeOnce {
    private var continuation: CheckedContinuation<Void, Never>?
    init(_ c: CheckedContinuation<Void, Never>) { continuation = c }

    func resume() {
        continuation?.resume()
        continuation = nil
    }
}

/// The background task and the delegate's completion handler, each finished once.
@MainActor
private final class BackgroundTaskBox {
    var id: UIBackgroundTaskIdentifier = .invalid
    private var done: (() -> Void)?

    init(done: @escaping () -> Void) { self.done = done }

    func finish() {
        done?()
        done = nil
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}

/// Local notifications through `UNUserNotificationCenter`: passive, no sound, in the budget alerts' thread.
@MainActor
final class SystemNotificationPoster: NotificationPosting {
    private let center = UNUserNotificationCenter.current()

    func post(id: String, _ notification: PostedNotification, category: String?, userInfo: [String: String]) async {
        let content = UNMutableNotificationContent()
        content.title = notification.title
        content.body = notification.body
        content.threadIdentifier = PushType.overBudget.threadId
        content.interruptionLevel = .passive
        content.userInfo = userInfo.isEmpty ? [PushIds.localKey: "1"] : userInfo
        if let category { content.categoryIdentifier = category }
        try? await center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }

    func remove(_ ids: [String]) {
        center.removeDeliveredNotifications(withIdentifiers: ids)
        center.removePendingNotificationRequests(withIdentifiers: ids)
    }
}

/// Firebase Messaging with swizzling off (`FirebaseAppDelegateProxyEnabled = NO` in Info.plist): the app hands it the
/// APNs token itself. Registration tokens, like Android (the server sends to tokens): the pinned SDK marks `token()` and
/// `deleteToken()` deprecated in favor of installation-id registration, which the backend doesn't speak.
@MainActor
final class FirebasePushTokenSource: NSObject, PushTokenSource, MessagingDelegate {
    var onToken: ((String) -> Void)?

    /// Nil when Firebase isn't configured (no `GoogleService-Info.plist`; `FirebaseAuthGateway.make` configures it).
    static func make() -> FirebasePushTokenSource? {
        guard FirebaseApp.app() != nil else { return nil }
        let source = FirebasePushTokenSource()
        Messaging.messaging().delegate = source
        return source
    }

    func setApnsToken(_ token: Data) { Messaging.messaging().apnsToken = token }

    func token() async -> String? {
        guard Messaging.messaging().apnsToken != nil else { return nil }
        return try? await Messaging.messaging().token()
    }

    func deleteToken() async { try? await Messaging.messaging().deleteToken() }

    nonisolated func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
        guard let fcmToken else { return }
        Task { @MainActor in self.onToken?(fcmToken) }
    }
}
