import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Accounts (banks, balances, Hide balances), its settings card and devices, and its sheets on the fake data.
@MainActor
final class AccountsSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func model(_ app: AppContainer, owner: Bool = true) async throws -> AccountsModel {
        let m = AccountsModel(app: app)
        run = Task { await m.run() }
        let end = Date().addingTimeInterval(3)
        while m.state.rows?.activeAccounts.isEmpty != false || m.state.devices == nil || m.state.canEditAccountSettings != owner || m.state.familyPeople == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        return m
    }

    private func oneBank() -> AppContainer {
        AppContainer.fake(backend: FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: true, include529Example: false, includeRetirementExample: false, thisDevice: .ios)))
    }

    func testVersionLine() {
        snap(VersionLine(text: "Version 0.1.0 (292)").padding(QsSpacing.gutter).frame(width: 393), named: "version_line", fullScreen: false)
    }

    func testAccountsTwoBanks() async throws {
        let app = AppContainer.fake()
        let m = try await model(app)
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts")
    }

    func testAccountsBanksOpen() async throws {
        let app = AppContainer.fake()
        let m = try await model(app)
        m.toggleBanks()
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_banks_open", looks: [.light, .largeFont])
    }

    /// Honest sync: banks Plaid last checked 13 hours ago say "updated 13 hours ago" (summary and each card).
    func testAccountsBanksCheckedByPlaid() async throws {
        let app = AppContainer.fake(backend: FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: true, include529Example: true, includeRetirementExample: false, thisDevice: .ios)))
        let m = try await model(app)
        m.toggleBanks()
        let now = app.repos.clock.now()
        let checked = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: now.toEpochMilliseconds() - 13 * 3_600_000)
        let list = (app.repos.connections.connections.value.value as? [Connection] ?? []).map {
            Connection(
                id: $0.id, institutionName: $0.institutionName, status: $0.status, lastSyncedAt: $0.lastSyncedAt, historyPending: $0.historyPending,
                accounts: $0.accounts, logoUrl: $0.logoUrl, brandColor: $0.brandColor, bankCheckedAt: checked
            )
        }
        XCTAssertGreaterThan(list.count, 1)
        var s = m.state
        s.rows = AccountsRowsKt.accountsRows(
            connections: list, now: now, goals: app.repos.goals.goals.value.value as? [SavingsGoal], hideBalances: KotlinBoolean(bool: false),
            collapsedGroups: [], peeking: nil
        )
        s.banks = AccountsDisplay.shared.banksSummary(connections: list, canManageBanks: s.canManageBanks, syncing: false, now: now)
        XCTAssertEqual(s.banks?.detail, "updated 13 hours ago")
        snap(AccountsContent(state: s, actions: .init()).environment(app), named: "accounts_bank_checked", looks: [.light, .largeFont])
    }

    func testAccountsOneBank() async throws {
        let app = oneBank()
        let m = try await model(app)
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_one_bank")
    }

    /// Account groups, a card each, at full height: checking and savings closed, 529 plans open with a line between its two.
    func testAccountsGroups() async throws {
        let app = groups(closed: .checkingAndSavings)
        let m = try await model(app)
        XCTAssertEqual(m.state.rows?.accountGroups?.map(\.expanded), [true, false, true])
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_groups", fullScreen: false)
    }

    /// A family member: no Manage or Link, no chevron on rows they can't open, the last group closed, then the owner note.
    func testAccountsGroupsMember() async throws {
        let app = groups(closed: .plans529) { $0.memberFamily }
        let m = try await model(app, owner: false)
        XCTAssertTrue(m.state.isMember)
        XCTAssertEqual(m.state.rows?.accountGroups?.map(\.expanded), [true, true, false])
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_groups_member", fullScreen: false, looks: [.light, .dark])
    }

    private func groups(closed: AccountGroup, _ family: ((FakeQualitySpendData) -> Family)? = nil) -> AppContainer {
        let data = FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: true, include529Example: true, includeRetirementExample: false, thisDevice: .ios)
        let backend = FakeBackend(data: data)
        if let family { backend.setFamily(f: family(data)) }
        let app = AppContainer.fake(backend: backend)
        app.prefs.collapsedAccountGroups = [closed.key]
        return app
    }

    func testAccountsHiddenWithAPeek() async throws {
        let app = oneBank()
        let m = try await model(app)
        m.setHideBalances(true)
        m.togglePeek(AccountsPeekRow(accountId: try XCTUnwrap(m.state.rows?.activeAccounts.last?.value?.id)))
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_hidden", looks: [.light, .largeFont])
    }

    func testSettingsCardWithDevices() async throws {
        let app = AppContainer.fake()
        let m = try await model(app)
        if let group = m.state.devices?.entries.compactMap({ $0 as? DeviceEntryGroup }).first { m.toggleDeviceGroup(group.platform) }
        snap(SettingsCard(state: m.state, actions: .init()).padding(QsSpacing.gutter).environment(app), named: "settings_devices", fullScreen: false)
    }

    func testManageAccountsSheet() async throws {
        let app = oneBank()
        let m = try await model(app)
        snap(ManageAccountsSheet(state: m.state, onSetShown: { _, _ in }, onClose: {}).environment(app), named: "manage_accounts", fullScreen: false)
    }

    func testCreditCardSettingsSheet() async throws {
        let app = oneBank()
        let m = try await model(app)
        m.openSettings(try XCTUnwrap(m.state.rows?.activeAccounts.first { $0.value?.typeLabel == "Credit card" }?.value?.id))
        snap(AccountSettingsSheet(model: try XCTUnwrap(m.state.settings), onClose: {}).environment(app), named: "account_settings_card", fullScreen: false)
    }

    func testCheckingSettingsSheetWithBreakdown() async throws {
        let app = AppContainer.fake()
        let m = try await model(app)
        m.openSettings(try XCTUnwrap(m.state.rows?.activeAccounts.first { $0.value?.setAsideText != nil }?.value?.id))
        XCTAssertNotNil(m.state.settings?.breakdown)
        snap(AccountSettingsSheet(model: try XCTUnwrap(m.state.settings), onClose: {}).environment(app), named: "account_settings_checking", fullScreen: false)
    }

    private func plans529(_ accountId: String) async throws -> (AppContainer, AccountsModel) {
        let app = AppContainer.fake(backend: FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: true, includeRetirementExample: false, thisDevice: .ios)))
        let m = try await model(app)
        m.openSettings(accountId)
        return (app, m)
    }

    private func snapSettings(_ app: AppContainer, _ m: AccountsModel, named name: String, looks: [Look] = Look.allCases, testName: String = #function) throws {
        snap(AccountSettingsSheet(model: try XCTUnwrap(m.state.settings), onClose: {}).environment(app), named: name, fullScreen: false, looks: looks, testName: testName)
    }

    func testProjection() async throws {
        let (app, m) = try await plans529("acc-529-5521")
        try snapSettings(app, m, named: "projection")
        m.togglePlanTable()
        m.editContribution("abc")
        m.commitContribution()
        try snapSettings(app, m, named: "projection_table_error", looks: [.light, .largeFont])
    }

    func testProjectionBeforeSetup() async throws {
        let (app, m) = try await plans529("acc-529-7710")
        try snapSettings(app, m, named: "projection_setup", looks: [.light])
    }

    func testProjectionHidden() async throws {
        let (app, m) = try await plans529("acc-529-5521")
        m.setHideBalances(true)
        try snapSettings(app, m, named: "projection_hidden", looks: [.light, .largeFont])
    }

    func testDrawStartGrid() async throws {
        let (app, m) = try await plans529("acc-529-5521")
        m.openDrawStart()
        let editor = try XCTUnwrap(m.state.settings?.plan529?.section.editor)
        snap(DrawStartSheet(accountTitle: "Kids 529 ••5521", editor: editor, onPick: { _ in }, onClose: {}).environment(app), named: "draw_start", fullScreen: false)
    }

    func testDeleteAccountSheet() async throws {
        let app = AppContainer.fake()
        snap(DeleteAccountSheet(form: DeleteAccountForm(), onConfirm: {}, onClose: {}).environment(app), named: "delete_account", fullScreen: false)
    }
}
