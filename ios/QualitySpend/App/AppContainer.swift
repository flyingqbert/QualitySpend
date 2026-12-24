import SwiftUI
@preconcurrency import Shared

/// Everything the app wires at launch (Android's Koin `appModule`): preferences, auth, the shared core, the session
/// controller and the toast host. Views get it from the environment.
@MainActor @Observable
final class AppContainer {
    let prefs: AppPreferences
    let auth: AuthManager
    let toasts = ToastCenter()
    let router = AppRouter()
    /// Upcoming's Not recurring / Undo / Bring back, in order, outliving the screen that started them.
    let upcomingWrites = UpcomingWrites()
    /// Overview's and a category's graph, from one saved choice.
    let graphs: SpendingGraphChoice
    /// Accounts › Developer options: on for debug builds, or after 7 taps on the version line (this device).
    let devOptions: DevOptions
    private(set) var repos: SharedRepositories
    private(set) var session: SessionController
    private(set) var shell: AppShellModel
    /// The server this run talks to (Debug can override it on the dev sign-in sheet).
    private(set) var baseUrl: String
    /// Plaid Link (link a bank, Fix connection), shared by Overview and Accounts.
    private(set) var plaid: PlaidLinkController!
    /// Push notifications (delivery.md §6.2); nil on fake data (previews, tests).
    private(set) var push: PushCenter?

    private init(prefs: AppPreferences, auth: AuthManager, baseUrl: String, fake: FakeBackend?) {
        self.prefs = prefs
        self.auth = auth
        graphs = SpendingGraphChoice(prefs: prefs)
        devOptions = DevOptions(prefs: prefs)
        self.baseUrl = baseUrl
        if let fake {
            IosKoinKt.startQualitySpendFake(backend: fake)
        } else {
            IosKoinKt.startQualitySpend(auth: auth.tokens, device: Self.device(prefs), config: ApiConfig(baseUrl: baseUrl, clientVersion: AppConfig.version))
        }
        let repos = SharedRepositories()
        self.repos = repos
        self.session = SessionController(auth: auth, session: repos.session, push: nil)
        self.shell = AppShellModel(transactions: repos.transactions, connections: repos.connections)
        if fake == nil {
            let push = PushCenter(
                tokens: FirebasePushTokenSource.make(), push: { IosPush() },
                deviceId: { [unowned self] in self.recipientDeviceId() }, open: { [router] in router.open($0) }
            )
            self.push = push
            session = SessionController(auth: auth, session: repos.session, push: push)
        }
        session.start()
        plaid = PlaidLinkController(
            connections: { [unowned self] in self.repos.connections }, toasts: toasts,
            opener: fake == nil ? LinkKitOpener() : StubPlaidLinkOpener()
        )
    }

    /// The real app: Firebase when configured, the build's server (or the Debug override).
    static func live() -> AppContainer {
        let prefs = AppPreferences()
        let auth = AuthManager(prefs: prefs, firebase: FirebaseAuthGateway.make())
        let base = (AppConfig.devAuthEnabled ? prefs.baseUrlOverride : nil) ?? AppConfig.apiBaseUrl
        return AppContainer(prefs: prefs, auth: auth, baseUrl: base, fake: nil)
    }

    /// Previews and tests: the November 2026 sample data in memory (iPhone is "This device"), no network.
    static func fake(signedIn: Bool = true, backend: FakeBackend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))) -> AppContainer {
        let prefs = AppPreferences(defaults: UserDefaults(suiteName: "qs-fake-\(UUID().uuidString)")!)
        if signedIn { prefs.devUser = "matt" }
        let auth = AuthManager(prefs: prefs, firebase: nil, devAuthEnabled: true)
        return AppContainer(prefs: prefs, auth: auth, baseUrl: "http://localhost:8080", fake: backend)
    }

    /// Debug: point the shared core at another server before signing in (last start wins; repositories are new).
    func useServer(_ url: String) {
        guard url != baseUrl else { return }
        baseUrl = url
        prefs.baseUrlOverride = url == AppConfig.apiBaseUrl ? nil : url
        IosKoinKt.startQualitySpend(auth: auth.tokens, device: Self.device(prefs), config: ApiConfig(baseUrl: url, clientVersion: AppConfig.version))
        repos = SharedRepositories()
        session = SessionController(auth: auth, session: repos.session, push: push)
        shell = AppShellModel(transactions: repos.transactions, connections: repos.connections)
        session.start()
    }

    /// The recipient guard's device row: what this install registered (cleared first at sign-out). Debug in the
    /// simulator also accepts `to: "simulator"` while signed in, so `ios/dev/push/*.apns` can be tapped without a team.
    private func recipientDeviceId() -> String? {
        if let id = IosPush().registeredDeviceId() { return id }
        #if DEV_AUTH && targetEnvironment(simulator)
        if case .signedIn = auth.state { return "simulator" }
        #endif
        return nil
    }

    private static func device(_ prefs: AppPreferences) -> DeviceInfo {
        DeviceInfo(id: prefs.deviceId, name: UIDevice.current.model, platform: .ios)
    }
}
