import UserNotifications
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// N4 (design/push-notifications/delivery.md §6.2): the recipient guard, taps and actions into the app's navigation, and
/// Mute / Mute all / Undo with their local notices, over a recording poster and scripted mute answers.
@MainActor
final class NotificationResponderTests: XCTestCase {
    private final class Poster: NotificationPosting {
        var posted: [(id: String, title: String, category: String?, info: [String: String])] = []
        var removed: [[String]] = []

        func post(id: String, _ notification: PostedNotification, category: String?, userInfo: [String: String]) async {
            posted.append((id, notification.title, category, userInfo))
        }

        func remove(_ ids: [String]) { removed.append(ids) }
    }

    private final class Mutes: MuteRunning, @unchecked Sendable {
        var answers: [MuteStep]
        var calls: [(undo: Bool, lastTry: Bool)] = []
        init(_ answers: [MuteStep]) { self.answers = answers }

        func run(_ req: MuteRequest, undo: Bool, lastTry: Bool) async -> MuteStep {
            calls.append((undo, lastTry))
            return answers.isEmpty ? MuteStepRemove.shared : answers.removeFirst()
        }
    }

    private var poster: Poster!
    private var opened: [NotificationRoute] = []
    private var slept: [Duration] = []
    private var deviceId: String? = "row-1"

    private let groceries = MuteRequest(nid: "nid-1", categoryIds: ["groc"], month: "2026-12", categoryName: "Groceries")

    override func setUp() async throws {
        poster = Poster()
        opened = []
        slept = []
        deviceId = "row-1"
    }

    private func responder(_ mutes: Mutes?) -> NotificationResponder {
        NotificationResponder(
            poster: poster, mutes: { mutes }, deviceId: { self.deviceId }, open: { self.opened.append($0) },
            sleep: { d in self.slept.append(d) }
        )
    }

    private func remote(_ type: String, _ extra: [String: String] = [:]) -> [String: String] {
        ["v": "1", "type": type, "nid": "nid-1", "to": "row-1"].merging(extra) { $1 }
    }

    // MARK: Guard and presentation

    func testOnlyThisInstallsPushesShowAndOpen() async {
        let r = responder(nil)
        let info = remote("over_budget", ["categoryId": "groc", "month": "2026-12"])
        XCTAssertEqual(r.presentation(info), [.banner, .list])
        XCTAssertEqual(r.presentation(info.merging(["to": "row-2"]) { $1 }), [])
        XCTAssertEqual(r.presentation(info.merging(["v": "2"]) { $1 }), [], "an unknown payload version is dropped")
        deviceId = nil // signed out: the store was cleared first
        XCTAssertEqual(r.presentation(info), [])
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: info)
        XCTAssertTrue(opened.isEmpty)
    }

    func testUserInfoStringsKeepOnlyStringsAndNumbers() {
        let info: [AnyHashable: Any] = ["aps": ["alert": "x"], "v": NSNumber(value: 1), "type": "reauth", 3: "skipped"]
        XCTAssertEqual(NotificationResponder.strings(info), ["v": "1", "type": "reauth"])
    }

    // MARK: Taps and Fix connection

    func testTapsOpenWhereTheEventSays() async {
        let r = responder(nil)
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("over_budget", ["categoryId": "groc", "month": "2026-12"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("over_budget_many", ["categoryIds": "a,b", "month": "2026-12"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("reauth", ["itemId": "item-1"]))
        await r.respond(action: PushIds.fix, info: remote("reauth", ["itemId": "item-1"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("upcoming", ["seriesId": "s-1"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("review_digest", ["transactionId": "t-1"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("credit_limit", ["accountId": "acc-1"]))
        await r.respond(action: UNNotificationDefaultActionIdentifier, info: remote("low_balance", ["accountId": "acc-2"]))
        XCTAssertEqual(opened.map { $0.encode() }, [
            NotificationRouteCategoryMonth(categoryId: "groc", month: "2026-12").encode(),
            NotificationRouteBudgets(month: "2026-12").encode(),
            NotificationRouteAccounts(fixConnectionId: nil, accountId: nil).encode(),
            NotificationRouteAccounts(fixConnectionId: "item-1", accountId: nil).encode(),
            NotificationRouteUpcoming(seriesId: "s-1").encode(),
            NotificationRouteReview(transactionId: "t-1").encode(),
            NotificationRouteAccounts(fixConnectionId: nil, accountId: "acc-1").encode(),
            NotificationRouteAccounts(fixConnectionId: nil, accountId: "acc-2").encode(),
        ])
    }

    // MARK: Mute

    func testMuteRemovesTheAlertAndShowsTheConfirmationWithoutWaiting() async {
        let mutes = Mutes([MuteStepShow(notification: PushNotifications.shared.muteDone(req: groceries))])
        let r = responder(mutes)
        await r.respond(action: PushIds.mute, info: remote("over_budget", ["categoryId": "groc", "categoryName": "Groceries", "month": "2026-12"]))
        XCTAssertEqual(mutes.calls.map(\.undo), [false])
        XCTAssertEqual(poster.removed.first, ["nid-1", PushIds.muteFailed("nid-1")])
        XCTAssertEqual(poster.posted.map(\.id), [PushIds.muteDone("nid-1")])
        XCTAssertEqual(poster.posted.first?.title, "Groceries muted for December")
        XCTAssertEqual(poster.posted.first?.category, PushIds.muteDoneCategory)
        XCTAssertTrue(slept.isEmpty, "nothing sleeps inside the background action")
        XCTAssertEqual(poster.removed.count, 1)
        // Its Undo carries the mute, and it's for this device row.
        XCTAssertEqual(MuteRequest.companion.decode(map: poster.posted[0].info), groceries)
        XCTAssertEqual(poster.posted[0].info["to"], "row-1")
    }

    func testMuteAllActsOnEveryCategory() async {
        let all = MuteRequest(nid: "nid-1", categoryIds: ["a", "b"], month: "2026-12", categoryName: nil)
        let mutes = Mutes([MuteStepShow(notification: PushNotifications.shared.muteDone(req: all))])
        await responder(mutes).respond(action: PushIds.muteAll, info: remote("over_budget_many", ["categoryIds": "a,b", "month": "2026-12"]))
        XCTAssertEqual(MuteRequest.companion.decode(map: poster.posted[0].info)?.categoryIds, ["a", "b"])
    }

    func testOfflineRetriesOnceWellInsideTheBackgroundBudgetThenSaysWhyAndKeepsTheAlert() async {
        let failed = PushNotifications.shared.muteFailed(req: groceries, error: AppErrorOffline.shared)
        let mutes = Mutes([MuteStepRetry.shared, MuteStepShow(notification: failed)])
        await responder(mutes).mute(groceries, undo: false)
        XCTAssertEqual(mutes.calls.map(\.lastTry), [false, true])
        XCTAssertEqual(slept, [NotificationResponder.retryWait])
        XCTAssertLessThanOrEqual(NotificationResponder.retryWait, .seconds(10))
        XCTAssertEqual(poster.posted.map(\.id), [PushIds.muting("nid-1"), PushIds.muteFailed("nid-1")])
        XCTAssertEqual(poster.posted.map(\.title), ["Muting Groceries…", "Couldn't mute Groceries"])
        XCTAssertEqual(poster.removed, [[PushIds.muting("nid-1")]], "the alert stays, so Mute can be tapped again")
        // The failure's tap opens the category's purchases.
        XCTAssertEqual(NotificationRouteCompanion.shared.decode(map: poster.posted[1].info)?.encode(), NotificationRouteCategoryMonth(categoryId: "groc", month: "2026-12").encode())
    }

    func testUndoRemovesTheConfirmation() async {
        let r = responder(Mutes([MuteStepRemove.shared]))
        await r.respond(action: PushIds.undo, info: r.localInfo(groceries, tap: nil))
        XCTAssertEqual(poster.removed, [[PushIds.muteDone("nid-1")]])
    }

    func testANoticeFromBeforeSignOutIsIgnored() async {
        let mutes = Mutes([MuteStepRemove.shared])
        let r = responder(mutes)
        let info = r.localInfo(groceries, tap: nil)
        deviceId = "row-9" // someone else signed in on this phone
        await r.respond(action: PushIds.undo, info: info)
        XCTAssertTrue(mutes.calls.isEmpty)
        XCTAssertEqual(r.presentation(info), [])
    }

    func testAFailedUndoReplacesTheConfirmationWithWhy() async {
        let mutes = Mutes([MuteStepShow(notification: PushNotifications.shared.undoFailed(req: groceries, error: AppErrorOffline.shared))])
        await responder(mutes).mute(groceries, undo: true)
        XCTAssertEqual(poster.removed, [[PushIds.muteDone("nid-1")]])
        XCTAssertEqual(poster.posted.map(\.id), [PushIds.undoFailed("nid-1")])
        XCTAssertEqual(poster.posted.map(\.title), ["Couldn't undo the mute"])
    }

    func testOnlyConfirmationsOverTenSecondsOldAreRemovedOnForeground() {
        let now = Date()
        let stale = NotificationResponder.staleConfirmations([
            (PushIds.muteDone("a"), now.addingTimeInterval(-11)),
            (PushIds.muteDone("b"), now.addingTimeInterval(-3)),
            (PushIds.undoFailed("c"), now.addingTimeInterval(-60)),
            ("nid-d", now.addingTimeInterval(-60)),
        ], now: now)
        XCTAssertEqual(stale, [PushIds.muteDone("a")])
    }

    func testSignedOutMeanwhileRemovesTheAlert() async {
        await responder(Mutes([MuteStepRemove.shared])).mute(groceries, undo: false)
        XCTAssertEqual(poster.removed, [["nid-1", PushIds.muteDone("nid-1")]])
        XCTAssertTrue(poster.posted.isEmpty)
    }

    func testCategoriesUseTheShortIosLabels() {
        let categories = Dictionary(uniqueKeysWithValues: NotificationCategories.all().map { ($0.identifier, $0) })
        XCTAssertEqual(Set(categories.keys), ["OVER_BUDGET", "OVER_BUDGET_MANY", "REAUTH", "CREDIT_LIMIT", "LOW_BALANCE", "UPCOMING", "REVIEW", "MUTE_DONE"])
        XCTAssertEqual(categories["OVER_BUDGET"]?.actions.map(\.title), ["Mute for this month"])
        XCTAssertEqual(categories["OVER_BUDGET_MANY"]?.actions.map(\.title), ["Mute all for this month"])
        XCTAssertEqual(categories["REAUTH"]?.actions.first?.options, [.foreground])
        XCTAssertEqual(categories["OVER_BUDGET"]?.actions.first?.options, [], "Mute runs from the lock screen, in the background")
        XCTAssertEqual(categories["MUTE_DONE"]?.actions.map(\.title), ["Undo"])
        XCTAssertEqual(categories["REAUTH"]?.hiddenPreviewsBodyPlaceholder, "Bank connection")
        XCTAssertEqual(categories["UPCOMING"]?.categorySummaryFormat, "%u upcoming charges")
        // Balance alerts: no actions; lock screens show neither name nor amount.
        XCTAssertEqual(categories["CREDIT_LIMIT"]?.actions.count, 0)
        XCTAssertEqual(categories["LOW_BALANCE"]?.actions.count, 0)
        XCTAssertEqual(categories["CREDIT_LIMIT"]?.hiddenPreviewsBodyPlaceholder, "Card alert")
        XCTAssertEqual(categories["LOW_BALANCE"]?.hiddenPreviewsBodyPlaceholder, "Balance alert")
    }
}

/// Notification routes into the tabs (Android `AppNavHost`'s notification opening), and the screens that read them once.
@MainActor
final class NotificationRoutingTests: XCTestCase {
    func testRoutesPickTheTabAndPushTheScreen() throws {
        let router = AppRouter()
        router.open(NotificationRouteCategoryMonth(categoryId: "groc", month: "2026-12"))
        XCTAssertEqual(router.tab, .budgets)
        XCTAssertEqual(router.budgetsRequest?.month, Kotlinx_datetimeYearMonth(year: 2026, month: 12))
        XCTAssertEqual(router.budgetsPath.count, 1)

        router.open(NotificationRouteReview(transactionId: "t-1"))
        XCTAssertEqual(router.tab, .transactions)
        XCTAssertEqual(router.transactionsRequest?.view, .needsReview)
        XCTAssertEqual(router.transactionsPath.count, 1)

        router.open(NotificationRouteAccounts(fixConnectionId: "item-1", accountId: nil))
        XCTAssertEqual(router.tab, .accounts)
        XCTAssertEqual(router.accountsRequest?.fixConnectionId, "item-1")

        router.open(NotificationRouteUpcoming(seriesId: "s-1"))
        XCTAssertEqual(router.tab, .overview)
        XCTAssertEqual(router.upcomingRequest?.seriesId, "s-1")

        router.open(NotificationRouteBudgets(month: nil))
        XCTAssertEqual(router.tab, .budgets)
        XCTAssertEqual(router.budgetsPath.count, 0)
        XCTAssertNil(AppRouter.month("2026-13"))
    }

    func testFixFromANotificationSaysWhenTheBankIsAlreadyConnected() async throws {
        let app = AppContainer.fake()
        let m = AccountsModel(app: app)
        m.fixFromNotification(FakeQualitySpendData.companion.ITEM_BCU)
        try await waitUntil { app.toasts.message == "Baxter Credit Union is connected again." }
        XCTAssertNil(app.plaid.preparing)
    }

    func testFixFromANotificationOpensLinkForABankNeedingReauth() async throws {
        let app = AppContainer.fake()
        let stub = StubPlaidLinkOpener()
        app.plaid.opener = stub
        AccountsModel(app: app).fixFromNotification(FakeQualitySpendData.companion.ITEM_SAMPLE)
        try await waitUntil { stub.openedTokens.count == 1 }
    }

    func testUpcomingFromANotificationOpensTheSeriesOrSaysItsGone() async throws {
        let app = AppContainer.fake()
        let m = UpcomingModel(app: app)
        m.openFromNotification(FakeUpcoming.shared.NETFLIX)
        try await waitUntil { m.series.sheet != nil }
        m.series.close()
        m.openFromNotification("s_gone")
        try await waitUntil { app.toasts.message == "That charge isn't coming up anymore." }
        XCTAssertNil(m.series.sheet)
    }
}

/// The Accounts › Notifications sheet's model (settings-sheet.md) over the fake settings and a scripted phone.
@MainActor
final class NotificationsModelTests: XCTestCase {
    private final class Device: NotificationDevice {
        var status: IosAuthorization = .authorized
        var alerts = true
        var requests = 0
        var opened = 0

        func read() async -> PermissionInputsIos { PermissionInputsIos(status: status, alertsEnabled: alerts) }
        func requestAuthorization() async {
            requests += 1
            status = .authorized
        }
        func openSettings() { opened += 1 }
    }

    private var backend: FakeBackend!
    private var app: AppContainer!
    private var device: Device!
    private var run: Task<Void, Never>?

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        device = Device()
    }

    override func tearDown() async throws { run?.cancel() }

    private func model() async throws -> NotificationsModel {
        let m = NotificationsModel(app: app, device: device)
        run = Task { await m.run() }
        try await waitUntil { m.state.view.content != nil }
        await m.readDevice() // what `run` reads first, done here so the permission is known
        return m
    }

    private func toggle(_ m: NotificationsModel, _ sw: NotificationSwitch) -> NotificationEventRowToggle? {
        m.state.view.content?.events.compactMap { $0 as? NotificationEventRowToggle }.first { $0.`switch` == sw }
    }

    func testAccountsRowSaysOffOnlyWhenThisPhoneCantShowThem() async throws {
        let m = try await model()
        XCTAssertNil(m.state.entryTrailing)
        XCTAssertNil(m.state.view.content?.banner)
        device.status = .denied
        await m.readDevice()
        XCTAssertEqual(m.state.entryTrailing, "Off")
        XCTAssertEqual(m.state.view.content?.banner?.title, "Notifications are off")
        m.bannerAction(.openSettings)
        XCTAssertEqual(device.opened, 1)
    }

    func testDeliverQuietlyOffersTurnOnAlerts() async throws {
        device.alerts = false
        let m = try await model()
        XCTAssertEqual(m.state.view.content?.banner?.actionLabel, "Turn on alerts")
        XCTAssertNil(m.state.entryTrailing, "quiet alerts still arrive")
    }

    func testTurningOnASwitchBeforeTheOsWasAskedSavesThenAsks() async throws {
        device.status = .notDetermined
        let m = try await model()
        XCTAssertEqual(m.state.view.content?.banner?.title, "Turn on notifications")
        m.setEnabled(.reviewDigest, true)
        try await waitUntil { self.toggle(m, .reviewDigest)?.checked == true && self.device.requests == 1 }
        try await waitUntil { m.state.view.content?.banner == nil }
        XCTAssertTrue(app.prefs.notificationPermissionRequested)
        // Turning one off never asks.
        m.setEnabled(.upcoming, false)
        try await waitUntil { self.toggle(m, .upcoming)?.checked == false }
        XCTAssertEqual(device.requests, 1)
    }

    func testTheBalanceAlertSwitchesShowForOwnerAndMember() async throws {
        let m = try await model()
        XCTAssertEqual(toggle(m, .creditLimit)?.title, "Near credit limit")
        XCTAssertEqual(toggle(m, .lowBalance)?.title, "Low balance")
        m.setEnabled(.lowBalance, false)
        try await waitUntil { self.toggle(m, .lowBalance)?.checked == false }
    }

    func testATurnOnElsewhereAsksTheOsOnlyWhenNeverAsked() async throws {
        let m = try await model()
        m.switchTurnedOnElsewhere()
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(device.requests, 0, "already allowed")
        device.status = .notDetermined
        await m.readDevice()
        m.switchTurnedOnElsewhere()
        try await waitUntil { self.device.requests == 1 }
        XCTAssertTrue(app.prefs.notificationPermissionRequested)
    }

    func testAFailedSaveRollsBackAndSaysWhy() async throws {
        let m = try await model()
        backend.failNext = AppErrorOffline.shared
        m.setEnabled(.overBudget, false)
        try await waitUntil { self.app.toasts.message == AppErrorOffline.shared.message }
        XCTAssertEqual(toggle(m, .overBudget)?.checked, true)
    }

    func testQuietHoursTimesSwapInTheListAndAPickSavesAndGoesBack() async throws {
        let m = try await model()
        XCTAssertEqual(m.state.view.content?.quietHours.times.map(\.title), ["Starts", "Ends"])
        m.openTime(.start)
        XCTAssertEqual(m.state.timeList?.title, "Quiet hours start")
        XCTAssertEqual(m.state.timeList?.options.count, 48)
        m.pickTime("23:00")
        XCTAssertNil(m.state.timeList)
        try await waitUntil { (self.app.repos.notificationSettings.settings.value.value)?.quietStart == "23:00" }
        // Quiet hours off: no time rows.
        m.setEnabled(.quietHours, false)
        try await waitUntil { m.state.view.content?.quietHours.times.isEmpty == true }
    }

    func testOpenAndCloseReturnToTheMainContent() async throws {
        let m = try await model()
        m.show()
        m.openTime(.end)
        m.close()
        XCTAssertFalse(m.state.open)
        m.show()
        XCTAssertTrue(m.state.open)
        XCTAssertNil(m.state.timeList)
    }
}
