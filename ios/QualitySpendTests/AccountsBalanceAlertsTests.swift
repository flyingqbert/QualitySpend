import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Account settings' balance alert switch (custom-amounts.md C1), and Accounts opened from a balance alert (balance-alerts §3, §4,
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

    private func control(_ m: AccountsModel) -> BalanceAlertSheetItemControl? { m.state.settings?.balanceAlert as? BalanceAlertSheetItemControl }

    private func account(_ id: String) -> Account? {
        ((app.repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts).first { $0.id == id }
    }

    func testACardsSwitchTurnsItOffAndOnAgainAtTenPercentOfTheLimit() async throws {
        let m = try await model()
        m.openSettings(visa)
        XCTAssertEqual(control(m)?.description_, "When $500 or less of credit is left.")
        m.setBalanceAlert(false)
        try await waitUntil { self.control(m)?.on == false }
        XCTAssertNil(account(visa)?.creditAlertLeftCents)
        m.setBalanceAlert(true)
        try await waitUntil { self.control(m)?.on == true }
        XCTAssertEqual(account(visa)?.creditAlertLeftCents?.int64Value, 50_000)
        XCTAssertNil(app.toasts.message)
    }

    func testAFailedSaveRollsBackAndSaysWhy() async throws {
        let m = try await model()
        m.openSettings(checking)
        XCTAssertEqual(control(m)?.on, false)
        backend.failNext = AppErrorOffline.shared
        m.setBalanceAlert(true)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "Couldn't save the alert. \(AppErrorOffline.shared.message)")
        XCTAssertEqual(control(m)?.on, false)
    }

    func testTheOffForYouNotesTurnOnSavesTheSwitchAndAFailureSaysSo() async throws {
        _ = try await app.repos.notificationSettings.setEnabled(switch: .lowBalance, on: false)
        let m = try await model()
        m.openSettings(checking)
        XCTAssertNil(control(m)?.offNote, "only while the alert is on")
        m.setBalanceAlert(true)
        try await waitUntil { self.control(m)?.offNote != nil }
        let note = try XCTUnwrap(control(m)?.offNote)
        XCTAssertEqual(note.text, "Low balance alerts are off for you.")
        backend.failNext = AppErrorOffline.shared
        m.turnOnBalanceAlerts(note.`switch`)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(app.toasts.message, "Couldn't turn on alerts. \(AppErrorOffline.shared.message)")
        XCTAssertNotNil(control(m)?.offNote)
        m.turnOnBalanceAlerts(note.`switch`)
        try await waitUntil { self.control(m)?.offNote == nil }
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

    func testAMemberIsScrolledToTheRowTooAndGetsNoAlertSwitch() async throws {
        backend.setFamily(f: backend.data.memberFamily)
        let m = try await model(owner: false)
        m.revealFromNotification(visa)
        try await waitUntil { m.state.revealAccountId == self.visa }
        XCTAssertNil(m.state.settings)
        m.openSettings(visa)
        m.setBalanceAlert(false)
        try await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(account(visa)?.creditAlertLeftCents?.int64Value, 50_000)
    }

    func testTheRouterCarriesABalanceAlertsAccount() {
        let router = AppRouter()
        router.open(NotificationRouteAccounts(fixConnectionId: nil, accountId: "acc-1"))
        XCTAssertEqual(router.tab, .accounts)
        XCTAssertEqual(router.accountsRequest?.accountId, "acc-1")
        XCTAssertNil(router.accountsRequest?.fixConnectionId)
    }
}
