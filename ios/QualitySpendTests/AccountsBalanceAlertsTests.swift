import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Account settings' balance alert row and level list, and Accounts opened from a balance alert (balance-alerts §3, §4,
/// §7; Android `AccountsBalanceAlertsTest`).
@MainActor
final class AccountsBalanceAlertsTests: XCTestCase {
    private var app: AppContainer!
    private var backend: FakeBackend!
    private var runs: [Task<Void, Never>] = []
    private let visa = FakeQualitySpendData.companion.ACCOUNT_BCU
    private let checking = FakeQualitySpendData.companion.ACCOUNT_SAMPLE

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func model(owner: Bool = true) async throws -> AccountsModel {
        let m = AccountsModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.rows?.activeAccounts.isEmpty == false && m.state.canEditAccountSettings == owner && m.state.isMember == !owner }
        return m
    }

    private func row(_ m: AccountsModel) -> BalanceAlertSheetItemRow? { m.state.settings?.balanceAlert as? BalanceAlertSheetItemRow }

    private func account(_ id: String) -> Account? {
        ((app.repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts).first { $0.id == id }
    }

    func testACardsLevelListOpensInTheSheetAndATapSavesAndGoesBack() async throws {
        let m = try await model()
        m.openSettings(visa)
        XCTAssertEqual(row(m)?.trailing, "90%")
        m.openBalanceAlert()
        let list = try XCTUnwrap(m.state.alertList)
        XCTAssertEqual(list.kind, .nearLimit)
        XCTAssertEqual(list.selectedIndex, 4)
        XCTAssertEqual(list.selectedRowId, "alert-level-90")
        XCTAssertNil(list.offNote)
        XCTAssertEqual(list.options.map(\.id), [nil, 50, 75, 80, 90, 95])
        m.pickAlertLevel(80)
        XCTAssertNil(m.state.alertList)
        XCTAssertFalse(m.state.alertListOpen)
        try await waitUntil { self.row(m)?.trailing == "80%" }
        XCTAssertNil(app.toasts.message)
    }

    func testAFailedSaveRollsBackAndSaysWhy() async throws {
        let m = try await model()
        m.openSettings(checking)
        XCTAssertEqual(row(m)?.trailing, "Off")
        m.openBalanceAlert()
        XCTAssertEqual(m.state.alertList?.kind, .lowBalance)
        backend.failNext = AppErrorOffline.shared
        m.pickAlertLevel(50_000)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "Couldn't save the alert. \(AppErrorOffline.shared.message)")
        XCTAssertEqual(row(m)?.trailing, "Off")
    }

    func testTheSameLevelAgainSendsNothing() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.openBalanceAlert()
        backend.failNext = AppErrorOffline.shared
        m.pickAlertLevel(90)
        XCTAssertNil(m.state.alertList)
        try await Task.sleep(for: .milliseconds(200))
        XCTAssertNil(app.toasts.message, "nothing was sent, so nothing failed")
        backend.failNext = nil
    }

    func testTheOffForYouNotesTurnOnSavesTheSwitchAndAFailureSaysSo() async throws {
        _ = try await app.repos.notificationSettings.setEnabled(switch: .lowBalance, on: false)
        let m = try await model()
        m.openSettings(checking)
        m.openBalanceAlert()
        try await waitUntil { m.state.alertList?.offNote != nil }
        let note = try XCTUnwrap(m.state.alertList?.offNote)
        XCTAssertEqual(note.text, "Low balance alerts are off for you.")
        backend.failNext = AppErrorOffline.shared
        m.turnOnBalanceAlerts(note.`switch`)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "Couldn't turn on alerts. \(AppErrorOffline.shared.message)")
        XCTAssertNotNil(m.state.alertList?.offNote)
        m.turnOnBalanceAlerts(note.`switch`)
        try await waitUntil { m.state.alertList?.offNote == nil }
        XCTAssertNotNil(m.state.alertList)
    }

    func testClosingTheSheetClosesTheList() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.openBalanceAlert()
        m.closeBalanceAlert()
        XCTAssertNil(m.state.alertList)
        XCTAssertNotNil(m.state.settings)
        m.openBalanceAlert()
        m.closeSettings()
        m.openSettings(visa)
        XCTAssertNil(m.state.alertList)
    }

    func testABalanceAlertsTapScrollsToTheRowOnceOpeningItsGroup() async throws {
        app.prefs.collapsedAccountGroups = [AccountGroup.checkingAndSavings.key]
        let m = try await model()
        m.revealFromNotification(checking)
        try await waitUntil { m.state.revealAccountId == self.checking }
        XCTAssertFalse(app.prefs.collapsedAccountGroups.contains(AccountGroup.checkingAndSavings.key))
        XCTAssertNil(m.state.settings, "never a sheet")
        m.accountRevealed()
        XCTAssertNil(m.state.revealAccountId)
    }

    func testAGoneAccountJustSaysSo() async throws {
        let m = try await model()
        m.revealFromNotification("gone")
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "That account isn't in QualitySpend anymore.")
        XCTAssertNil(m.state.revealAccountId)
    }

    func testAMemberIsScrolledToTheRowTooAndGetsNoAlertRowOrList() async throws {
        backend.setFamily(f: backend.data.memberFamily)
        let m = try await model(owner: false)
        m.revealFromNotification(visa)
        try await waitUntil { m.state.revealAccountId == self.visa }
        XCTAssertNil(m.state.settings)
        m.openSettings(visa)
        m.openBalanceAlert()
        m.pickAlertLevel(50)
        XCTAssertNil(m.state.alertList)
        try await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(account(visa)?.creditAlertPercent?.int32Value, 90)
    }

    func testTheRouterCarriesABalanceAlertsAccount() {
        let router = AppRouter()
        router.open(NotificationRouteAccounts(fixConnectionId: nil, accountId: "acc-1"))
        XCTAssertEqual(router.tab, .accounts)
        XCTAssertEqual(router.accountsRequest?.accountId, "acc-1")
        XCTAssertNil(router.accountsRequest?.fixConnectionId)
    }
}
