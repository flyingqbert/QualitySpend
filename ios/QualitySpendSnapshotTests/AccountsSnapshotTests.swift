import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Accounts (banks, balances, Hide balances), its settings card and devices, and its sheets on the fake data.
@MainActor
final class AccountsSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func model(_ app: AppContainer) async throws -> AccountsModel {
        let m = AccountsModel(app: app)
        run = Task { await m.run() }
        let end = Date().addingTimeInterval(3)
        while m.state.rows?.activeAccounts.isEmpty != false || m.state.devices == nil || !m.state.canEditAccountSettings || m.state.familyPeople == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        return m
    }

    private func oneBank() -> AppContainer {
        AppContainer.fake(backend: FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: true, include529Example: false, thisDevice: .ios)))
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

    func testAccountsOneBank() async throws {
        let app = oneBank()
        let m = try await model(app)
        snap(AccountsContent(state: m.state, actions: .init()).environment(app), named: "accounts_one_bank")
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

    func testDeleteAccountSheet() async throws {
        let app = AppContainer.fake()
        snap(DeleteAccountSheet(form: DeleteAccountForm(), onConfirm: {}, onClose: {}).environment(app), named: "delete_account", fullScreen: false)
    }
}
