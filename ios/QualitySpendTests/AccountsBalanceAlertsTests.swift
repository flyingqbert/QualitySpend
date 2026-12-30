import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Account settings' balance alert switch and amount, and the credit limit without Save (custom-amounts.md §3.3, §3.4, §4),
/// and Accounts opened from a balance alert (balance-alerts §3, §4, §7; Android `AccountsBalanceAlertsTest`).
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

    /// The real screen: an account in a closed group's card is laid out and scrolled to, past one in an earlier card.
    func testTheScreenScrollsToAnAccountInAClosedGroupsCard() async throws {
        struct Host: View {
            let model: AccountsModel
            var body: some View { AccountsContent(state: model.state, actions: AccountsActions(model, navigate: { _ in })) }
        }
        func offset(revealing id: String) async throws -> CGFloat {
            app.prefs.collapsedAccountGroups = Set(AccountGroup.allCases.map(\.key))
            let m = try await model()
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 400)
            let host = UIHostingController(rootView: Host(model: m).environment(app))
            window.rootViewController = host
            window.makeKeyAndVisible()
            defer { window.isHidden = true }
            host.view.layoutIfNeeded()
            func lists(_ v: UIView) -> [UIScrollView] { v.subviews.flatMap { ($0 as? UIScrollView).map { [$0] } ?? lists($0) } }
            let list = try XCTUnwrap(lists(host.view).first)
            let closed = list.contentSize.height
            let top = list.contentOffset.y
            m.revealFromNotification(id)
            try await waitUntil { m.state.revealAccountId == id }
            try await waitUntil { m.state.revealAccountId == nil }
            try await Task.sleep(for: .milliseconds(500))
            XCTAssertGreaterThan(list.contentSize.height, closed + 40, "its group opened")
            return list.contentOffset.y - top
        }
        let first = try await offset(revealing: visa)
        let second = try await offset(revealing: checking)
        XCTAssertGreaterThan(first, 0)
        XCTAssertGreaterThan(second, first, "a later card is further down")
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

    // MARK: The amount field and the credit limit: keyboard Done, blur, close (custom-amounts.md §3.3)

    /// Every settings PATCH that reached the fake server, as `limit 600000`, `alert 30050`, `alert off`, `low 50000`.
    private var sent: [String] {
        backend.settingsSent.compactMap { $0 as? AccountUpdate }.map { u in
            [
                u.creditLimitCents.map { "limit \($0.int64Value)" }, u.clearCreditLimit ? "limit off" : nil,
                u.creditAlertLeftCents.map { "alert \($0.int64Value)" }, u.clearCreditAlert ? "alert off" : nil,
                u.lowBalanceCents.map { "low \($0.int64Value)" }, u.clearLowBalance ? "low off" : nil,
            ].compactMap { $0 }.joined(separator: ", ")
        }
    }

    private func alertCents(_ id: String) -> Int64? { account(id)?.creditAlertLeftCents?.int64Value }

    func testKeyboardDoneSavesATypedAmountOnceAndBlurAfterItSendsNothingMore() async throws {
        let m = try await model()
        m.openSettings(visa)
        XCTAssertEqual(control(m)?.fieldText, "500")
        m.editAlertAmount("300.50")
        XCTAssertEqual(control(m)?.fieldText, "300.50")
        m.saveAlertAmount() // keyboard Done
        m.saveAlertAmount() // blur
        try await waitUntil { self.alertCents(self.visa) == 30_050 }
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(sent, ["alert 30050"])
        XCTAssertEqual(control(m)?.description_, "When $300.50 or less of credit is left.")
        XCTAssertEqual(control(m)?.fieldText, "300.50")
        // The same amount typed again changes nothing.
        m.editAlertAmount("$300.50")
        m.saveAlertAmount()
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(sent.count, 1)
    }

    func testBadTextShowsTheFieldErrorAndSendsNothingEditingClearsIt() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.editAlertAmount("5000")
        m.saveAlertAmount()
        XCTAssertEqual(control(m)?.fieldError, "Enter an amount less than the $5,000.00 limit.")
        XCTAssertEqual(control(m)?.description_, "When $500 or less of credit is left.")
        m.editAlertAmount("")
        XCTAssertNil(control(m)?.fieldError)
        m.saveAlertAmount()
        XCTAssertEqual(control(m)?.fieldError, "Enter an amount, or turn the alert off.")
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertTrue(sent.isEmpty)
        XCTAssertNil(app.toasts.message)
    }

    func testClosingWithBadTextClosesTheSheetAndAccountsSaysItWasntSaved() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.editAlertAmount("abc")
        m.closeSettings()
        XCTAssertNil(m.state.settings)
        XCTAssertEqual(app.toasts.message, "Alert amount not saved. Enter an amount like 500 or 500.50.")
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertTrue(sent.isEmpty)
        XCTAssertEqual(alertCents(visa), 50_000)
    }

    func testClosingWithAGoodAmountSavesIt() async throws {
        let m = try await model()
        m.openSettings(checking)
        m.setBalanceAlert(true)
        try await waitUntil { self.control(m)?.on == true }
        m.editAlertAmount("250")
        m.closeSettings()
        try await waitUntil { self.account(self.checking)?.lowBalanceCents?.int64Value == 25_000 }
        XCTAssertEqual(sent, ["low 50000", "low 25000"])
        XCTAssertNil(app.toasts.message)
    }

    func testAFailedAmountSaveRollsBackKeepsTheTypedTextWithTheReasonAndDoneAgainRetries() async throws {
        let m = try await model()
        m.openSettings(visa)
        backend.failNext = AppErrorOffline.shared
        m.editAlertAmount("300")
        m.saveAlertAmount()
        try await waitUntil { self.control(m)?.fieldError != nil }
        XCTAssertEqual(alertCents(visa), 50_000)
        XCTAssertEqual(control(m)?.description_, "When $500 or less of credit is left.")
        XCTAssertEqual(control(m)?.fieldText, "300")
        XCTAssertEqual(control(m)?.fieldError, AppErrorOffline.shared.message)
        XCTAssertNil(app.toasts.message)
        m.saveAlertAmount()
        try await waitUntil { self.alertCents(self.visa) == 30_000 }
        XCTAssertNil(control(m)?.fieldError)
    }

    func testACloseTimeSaveThatFailsSaysSoOnAccounts() async throws {
        let m = try await model()
        m.openSettings(visa)
        backend.holdSettingsSaves()
        m.editAlertAmount("300")
        m.closeSettings()
        try await Task.sleep(for: .milliseconds(100))
        backend.failNext = AppErrorOffline.shared
        backend.releaseSettingsSaves()
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertEqual(alertCents(visa), 50_000)
        XCTAssertEqual(app.toasts.message, "Couldn't save the alert. \(AppErrorOffline.shared.message)")
    }

    func testTurnedOffAndOnAgainInTheSheetItComesBackAtTheAmountItHeld() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.editAlertAmount("300")
        m.saveAlertAmount()
        try await waitUntil { self.alertCents(self.visa) == 30_000 }
        m.setBalanceAlert(false)
        try await waitUntil { self.control(m)?.on == false }
        m.setBalanceAlert(true)
        try await waitUntil { self.control(m)?.on == true }
        XCTAssertEqual(alertCents(visa), 30_000)
        XCTAssertEqual(control(m)?.fieldText, "300")
    }

    func testAnAmountQueuedBehindTheSwitchTurningOffIsNeverSent() async throws {
        let m = try await model()
        m.openSettings(visa)
        backend.holdSettingsSaves()
        m.editLimit("6000")
        m.saveLimit() // in flight
        try await Task.sleep(for: .milliseconds(100))
        m.editAlertAmount("300")
        m.saveAlertAmount() // queued
        try await Task.sleep(for: .milliseconds(100))
        m.setBalanceAlert(false) // replaces it
        try await Task.sleep(for: .milliseconds(100))
        backend.releaseSettingsSaves()
        try await waitUntil { self.sent.count == 2 }
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(sent, ["limit 600000", "alert off"])
        XCTAssertNil(alertCents(visa))
        XCTAssertEqual(control(m)?.on, false)
    }

    func testALimitAndAnAmountTypedThenClosedReachTheServerInOrderTheAmountCheckedAgainstTheNewLimit() async throws {
        let m = try await model()
        m.openSettings(visa)
        backend.holdSettingsSaves()
        m.editLimit("8,000")
        m.editAlertAmount("6000") // over the bank's $5,000, under the typed $8,000
        m.closeSettings()
        XCTAssertNil(app.toasts.message)
        try await Task.sleep(for: .milliseconds(100))
        backend.releaseSettingsSaves()
        try await waitUntil { self.sent.count == 2 }
        XCTAssertEqual(sent, ["limit 800000", "alert 600000"])
        try await waitUntil { self.alertCents(self.visa) == 600_000 }
        XCTAssertEqual(account(visa)?.manualLimitText, "8000.00")
    }

    func testTheCreditLimitSavesOnDoneClearedRemovesItBadTextOnCloseSaysSo() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.editLimit("3,000")
        m.saveLimit()
        try await waitUntil { self.account(self.visa)?.manualLimitText == "3000.00" }
        XCTAssertEqual(m.state.settings?.form.limitText, "3000.00")
        // Lowered under the $500 amount: the alert is Paused, the amount kept.
        m.editLimit("400")
        m.saveLimit()
        try await waitUntil { self.control(m)?.paused == true }
        XCTAssertEqual(control(m)?.description_, "Paused: the amount isn't less than the $400.00 limit.")
        XCTAssertEqual(alertCents(visa), 50_000)
        m.editLimit("")
        m.saveLimit() // blur on an empty field = Remove limit
        try await waitUntil { self.account(self.visa)?.manualLimitText == "" }
        m.editLimit("0")
        m.saveLimit()
        XCTAssertEqual(m.state.settings?.form.limitError, "Enter a limit like 5,000")
        m.closeSettings()
        XCTAssertEqual(app.toasts.message, "Credit limit not saved. Enter a limit like 5,000")
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(sent.count, 3)
    }

    func testAFailedLimitSavePutsTheTypedTextBackWithTheReason() async throws {
        let m = try await model()
        m.openSettings(visa)
        backend.failNext = AppErrorOffline.shared
        m.editLimit("3000")
        m.saveLimit()
        try await waitUntil { m.state.settings?.form.limitError != nil }
        XCTAssertEqual(account(visa)?.manualLimitText, "")
        XCTAssertEqual(m.state.settings?.form.limitText, "3000")
        XCTAssertEqual(m.state.settings?.form.limitError, AppErrorOffline.shared.message)
        m.clearLimit() // nothing saved to remove
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertTrue(sent.isEmpty)
    }

    /// The switch's pre-fill and remembered amount live in the form: turning it off remembers the saved amount, and the
    /// field drops anything typed.
    func testTurningTheSwitchOffRemembersTheSavedAmountAndDropsTypedText() async throws {
        let m = try await model()
        m.openSettings(visa)
        m.editAlertAmount("abc")
        m.saveAlertAmount()
        XCTAssertNotNil(control(m)?.fieldError)
        m.setBalanceAlert(false)
        XCTAssertEqual(m.state.settings?.form.rememberedAlertCents?.int64Value, 50_000)
        XCTAssertNil(m.state.settings?.form.alertText)
        XCTAssertNil(m.state.settings?.form.alertError)
        try await waitUntil { self.control(m)?.on == false }
        XCTAssertEqual(sent, ["alert off"])
    }
}
