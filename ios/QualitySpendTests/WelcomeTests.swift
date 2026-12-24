import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// W3 (design/onboarding/plan.md §1, §2.2, §8, §9): Getting started opening by itself, its Skip, seen (pending before the
/// PUT, written once, never on a replay), the permission ask, the shell order, and Developer options' 7-tap opt-in.
@MainActor
final class WelcomeTests: XCTestCase {
    /// The phone's permission, scripted: what the prompt answers, and what the prefs said when it showed.
    private final class Device: NotificationDevice {
        var status: IosAuthorization = .notDetermined
        var answer: IosAuthorization = .authorized
        var requests = 0
        var opened = 0
        var requestedOnceAtPrompt: Bool?
        var prefs: AppPreferences?

        func read() async -> PermissionInputsIos { PermissionInputsIos(status: status, alertsEnabled: status == .authorized) }
        func requestAuthorization() async {
            requests += 1
            requestedOnceAtPrompt = prefs?.notificationPermissionRequested
            status = answer
        }
        func openSettings() { opened += 1 }
    }

    private var backend: FakeBackend!
    private var app: AppContainer!
    private var device: Device!
    private var model: WelcomeModel!
    private var run: Task<Void, Never>?

    private let guide = Me.companion.GUIDE_WELCOME

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        device = Device()
        device.prefs = app.prefs
    }

    override func tearDown() async throws { run?.cancel() }

    /// The shell's model, started, with nothing above it.
    private func start(seen: [String]? = [], status: IosAuthorization = .notDetermined, shell: (Bool, Bool, Bool, Bool) = (false, false, false, false)) async throws {
        backend.setSeenGuides(guides: seen)
        device.status = status
        model = WelcomeModel(app: app, device: device)
        model.shellChanged(joinFamily: shell.0, plaidBusy: shell.1, notificationRoute: shell.2, fixing: shell.3)
        let m = model!
        run = Task { await m.run() }
        try await settle()
    }

    private func settle() async throws { try await Task.sleep(for: .milliseconds(150)) }

    /// Every `PUT /v1/me/guides/{guide}` that landed.
    private var puts: [String] { (backend.guidePuts as NSArray) as? [String] ?? [] }

    private var pending: Set<String> { Set(backend.pendingGuides.all.value[backend.data.me.userId] ?? []) }

    // MARK: Opening by itself

    func testOpensForANewPersonWithFivePagesAndTheAlertsAsk() async throws {
        try await start()
        let s = try XCTUnwrap(model.showing)
        XCTAssertFalse(s.replay)
        XCTAssertEqual(s.pages.map(\.title), ["Link your bank once", "Review in three taps", "Rules do the rest", "Budgets and bills", "Get alerts"])
        XCTAssertEqual(model.permission, .notAsked)
        XCTAssertTrue(puts.isEmpty, "opening isn't seen")
    }

    func testDoesntOpenOnAnOlderServerOrWhenSeenOrPending() async throws {
        try await start(seen: nil)
        XCTAssertNil(model.showing, "seenGuides null: an older server")
        run?.cancel()

        try await start(seen: [guide])
        XCTAssertNil(model.showing)
        run?.cancel()

        try await start(seen: ["welcome_web", "something_newer"])
        XCTAssertNotNil(model.showing, "a web finish doesn't cover the phone; unknown ids are ignored")
        run?.cancel()

        backend.setSeenGuides(guides: [])
        model = WelcomeModel(app: app, device: device, pendingSeen: { _ in [Me.companion.GUIDE_WELCOME] })
        let m = model!
        run = Task { await m.run() }
        try await settle()
        XCTAssertNil(model.showing, "pending on this device")
    }

    func testWaitsForJoinAFamilyAndSkipsARunANotificationStarted() async throws {
        try await start(shell: (true, false, false, false))
        XCTAssertNil(model.showing, "Join a family is open")
        model.shellChanged(joinFamily: false, plaidBusy: false, notificationRoute: false, fixing: false)
        XCTAssertNotNil(model.showing, "opens once it closes")
        run?.cancel()

        try await start(shell: (false, false, true, false))
        XCTAssertNil(model.showing, "started from a notification tap")
        run?.cancel()

        try await start(shell: (false, true, false, true))
        XCTAssertNil(model.showing, "a Fix connection flow")
        model.shellChanged(joinFamily: false, plaidBusy: false, notificationRoute: false, fixing: true)
        XCTAssertNil(model.showing, "still not on this run")
    }

    func testANotificationTapWhileOpenClosesItUnseen() async throws {
        try await start()
        XCTAssertNotNil(model.showing)
        model.shellChanged(joinFamily: false, plaidBusy: false, notificationRoute: true, fixing: false)
        try await settle()
        XCTAssertNil(model.showing)
        XCTAssertTrue(puts.isEmpty, "it opens again on the next plain start")
    }

    func testAMemberGetsTheMemberPages() async throws {
        backend.setFamily(f: backend.data.memberFamily)
        try await start()
        let pages = try XCTUnwrap(model.showing?.pages)
        XCTAssertEqual(pages.first?.title, "Matt links the banks")
        XCTAssertEqual(pages.last?.text, WelcomeText.shared.ALERTS_TEXT_MEMBER)
    }

    // MARK: Seen

    func testReachingTheAlertsPageWritesSeenOnceBeforeLeaving() async throws {
        try await start()
        model.pageOpened(0)
        model.pageOpened(3)
        try await settle()
        XCTAssertTrue(puts.isEmpty)
        model.pageOpened(4)
        try await settle()
        XCTAssertEqual(puts, [guide])
        model.close() // Not now
        try await settle()
        XCTAssertNil(model.showing)
        XCTAssertEqual(puts, [guide], "written once")
    }

    func testEveryWayOutWritesSeenOnce() async throws {
        try await start()
        model.close() // ×, plain Skip, a swipe down
        model.close()
        try await settle()
        XCTAssertNil(model.showing)
        XCTAssertEqual(puts, [guide])
        XCTAssertEqual(app.repos.session.me.value.value?.seenGuides?.contains(guide), true)
        model.shellChanged(joinFamily: false, plaidBusy: false, notificationRoute: false, fixing: false)
        XCTAssertNil(model.showing, "it doesn't open again")
    }

    func testAFailedSaveStaysPendingAndNeverReopens() async throws {
        try await start()
        backend.failNext = AppErrorOffline.shared
        model.pageOpened(4)
        try await settle()
        XCTAssertTrue(puts.isEmpty)
        XCTAssertEqual(pending, [guide], "on disk before the PUT, kept when it fails")
        model.close()
        try await settle()
        XCTAssertNil(model.showing)
        // Next start: the pending entry is sent again.
        _ = try await app.repos.session.refreshMe()
        XCTAssertEqual(puts, [guide])
        XCTAssertTrue(pending.isEmpty)
    }

    func testAReplayNeverWrites() async throws {
        try await start(seen: [guide])
        model.replay()
        let s = try XCTUnwrap(model.showing)
        XCTAssertTrue(s.replay)
        model.pageOpened(4)
        model.close()
        model.replay()
        model.finish(.close)
        try await settle()
        XCTAssertTrue(puts.isEmpty)
        XCTAssertTrue(pending.isEmpty)
    }

    // MARK: The last page

    func testTurnOnSavesRequestedFirstThenClosesWithTheResult() async throws {
        try await start()
        XCTAssertFalse(app.prefs.notificationPermissionRequested)
        model.pageOpened(4)
        model.finish(.requestPermission)
        model.finish(.requestPermission) // a second tap does nothing
        try await settle()
        XCTAssertEqual(device.requests, 1)
        XCTAssertEqual(device.requestedOnceAtPrompt, true, "requestedOnce is on disk before the prompt")
        XCTAssertNil(model.showing)
        XCTAssertEqual(app.toasts.message, "Notifications are on. Change them in Accounts.")
        XCTAssertEqual(puts, [guide])
    }

    func testDenyClosesWithTheOffMessageAndReadsBlocked() async throws {
        try await start()
        device.answer = .denied
        model.pageOpened(4)
        model.finish(.requestPermission)
        try await settle()
        XCTAssertNil(model.showing)
        XCTAssertEqual(app.toasts.message, "Notifications are off. Turn them on in Accounts.")
        XCTAssertEqual(model.permission, .blocked, "iOS never asks twice")
        XCTAssertEqual(WelcomeGuideKt.welcomeFinish(permission: model.permission, platform: .phone).action, .openSettings)
    }

    func testBlockedOpensSettingsAndGrantedSkipCloses() async throws {
        try await start(status: .denied)
        model.finish(.openSettings)
        try await settle()
        XCTAssertNil(model.showing)
        XCTAssertEqual(device.opened, 1)
        XCTAssertEqual(puts, [guide])

        let skip = WelcomeGuideKt.welcomeSkip(page: 0, permission: .granted, platform: .phone)
        XCTAssertEqual(skip?.label, "Skip")
        XCTAssertNil(skip?.jumpToPage, "already granted: plain Skip closes")
        let toAlerts = WelcomeGuideKt.welcomeSkip(page: 2, permission: .notAsked, platform: .phone)
        XCTAssertEqual(toAlerts?.label, "Skip to alerts")
        XCTAssertEqual(toAlerts?.jumpToPage?.intValue, 4)
    }

    // MARK: The pager

    func testSkipToAlertsJumpsStraightToTheLastPage() {
        var now = Date()
        let pager = GuidePager(count: 5, now: { now })
        pager.next()
        XCTAssertEqual(pager.page, 1)
        pager.jump(to: 4) // within the Next pause: still goes
        XCTAssertEqual(pager.page, 4)
        XCTAssertEqual(pager.moves, 2, "VoiceOver moves to the alerts page")
        now = now.addingTimeInterval(1)
        XCTAssertTrue(pager.isLast)
    }

    // MARK: Developer options

    func testSevenQuickTapsTurnOnDeveloperOptionsOnAProductionBuild() {
        var t: Int64 = 10_000
        let prefs = app.prefs
        let dev = DevOptions(prefs: prefs, debugBuild: false, now: { t })
        XCTAssertFalse(dev.visible)
        XCTAssertTrue(dev.showsSwitch)
        var said: [String?] = []
        for _ in 0..<6 { said.append(dev.tapVersion()); t += 500 }
        XCTAssertFalse(dev.visible, "6 taps aren't enough")
        XCTAssertEqual(said, [nil, nil, nil, "3 more taps", "2 more taps", "1 more tap"])
        XCTAssertEqual(dev.tapVersion(), "Developer options are on.")
        XCTAssertTrue(dev.visible)
        XCTAssertEqual(dev.tapVersion(), "Developer options are already on.")
        // This device's pref: a new container (sign-out, another person) still has it.
        XCTAssertTrue(DevOptions(prefs: prefs, debugBuild: false).visible)
        dev.setOptedIn(false)
        XCTAssertFalse(DevOptions(prefs: prefs, debugBuild: false).visible)
    }

    func testASlowTapOrLeavingStartsTheCountAgain() {
        var t: Int64 = 0
        let dev = DevOptions(prefs: app.prefs, debugBuild: false, now: { t })
        for _ in 0..<5 { _ = dev.tapVersion(); t += 1_000 }
        t += 1_100 // 2.1 s after the last
        XCTAssertNil(dev.tapVersion(), "back to tap 1")
        for _ in 0..<5 { t += 100; _ = dev.tapVersion() }
        dev.resetCount()
        t += 100
        XCTAssertNil(dev.tapVersion())
        XCTAssertFalse(dev.visible)
    }

    func testDebugBuildsAlwaysShowItWithoutTheSwitch() {
        let dev = DevOptions(prefs: app.prefs, debugBuild: true)
        XCTAssertTrue(dev.visible)
        XCTAssertFalse(dev.showsSwitch)
        XCTAssertNil(dev.tapVersion(), "debug builds don't count")
    }
}
