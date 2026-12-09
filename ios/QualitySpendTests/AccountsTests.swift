import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Accounts (Hide balances and peek, Manage accounts, account settings, devices, delete) against FakeBackend.
@MainActor
final class AccountsTests: XCTestCase {
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    private func model(reauth: Bool = true, checking: Bool = false) async throws -> AccountsModel {
        let backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: reauth, includeBcuChecking: checking, include529Example: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        let m = AccountsModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.rows?.activeAccounts.isEmpty == false && m.state.devices != nil && m.state.canEditAccountSettings }
        return m
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func balances(_ m: AccountsModel) -> [String?] { m.state.rows?.activeAccounts.map { $0.value?.balanceText } ?? [] }

    func testListsBanksAndShownAccounts() async throws {
        let m = try await model()
        XCTAssertEqual(m.state.connections.count, 2)
        XCTAssertNotNil(m.state.banks, "2+ banks: one summary")
        XCTAssertTrue(m.state.rows?.needsAttention ?? false)
        XCTAssertFalse(balances(m).contains(HiddenAmounts.shared.TEXT))
    }

    func testHideBalancesMasksAndPeekShowsOneRowThenMasksAgain() async throws {
        let m = try await model()
        m.setHideBalances(true)
        XCTAssertTrue(app.prefs.hideBalances)
        XCTAssertTrue(balances(m).allSatisfy { $0 == HiddenAmounts.shared.TEXT })
        let first = try XCTUnwrap(m.state.rows?.activeAccounts.first?.value?.id)
        m.togglePeek(AccountsPeekRow(accountId: first))
        let rows = try XCTUnwrap(m.state.rows?.activeAccounts)
        XCTAssertNotEqual(rows[0].value?.balanceText, HiddenAmounts.shared.TEXT)
        XCTAssertTrue(rows.dropFirst().allSatisfy { $0.hidden })
        m.maskAll()
        XCTAssertTrue(balances(m).allSatisfy { $0 == HiddenAmounts.shared.TEXT })
    }

    func testTheLastShownAccountCannotBeHidden() async throws {
        let m = try await model(reauth: false)
        let only = try XCTUnwrap(m.state.connections.first?.accounts.first)
        XCTAssertFalse(only.canToggle)
        m.setShown(only.id, false)
        try await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(m.state.rows?.activeAccountCount, 1)
    }

    func testHidingAnAccountTakesItOutOfTheList() async throws {
        let m = try await model(reauth: false, checking: true)
        XCTAssertEqual(m.state.rows?.activeAccountCount, 2)
        let checking = try XCTUnwrap(m.state.connections.first?.accounts.first { $0.title.contains("Checking") })
        m.setShown(checking.id, false)
        try await waitUntil { m.state.rows?.activeAccountCount == 1 }
        XCTAssertEqual(m.state.rows?.activeAccounts.count, 1)
    }

    func testCreditLimitMustBeMoreThanZero() async throws {
        let m = try await model()
        let visa = try XCTUnwrap(m.state.rows?.activeAccounts.first { $0.value?.typeLabel == "Credit card" }?.value?.id)
        m.openSettings(visa)
        XCTAssertTrue(m.state.settings?.canSetLimit ?? false)
        m.editLimit("0")
        m.saveLimit()
        XCTAssertEqual(m.state.settings?.form.limitError, AccountsDisplay.shared.LIMIT_INVALID)
    }

    func testSavingAndRemovingACreditLimit() async throws {
        let m = try await model()
        let visa = try XCTUnwrap(m.state.rows?.activeAccounts.first { $0.value?.typeLabel == "Credit card" }?.value?.id)
        m.openSettings(visa)
        m.editLimit("7500")
        m.saveLimit()
        try await waitUntil { m.state.settings?.savedLimit != nil && m.state.settings?.form.savingLimit == false }
        XCTAssertEqual(m.state.settings?.form.limitText, "7500.00")
        XCTAssertFalse(m.state.settings?.limitChanged ?? true)
        m.saveLimit(clear: true)
        try await waitUntil { m.state.settings?.savedLimit == nil && m.state.settings?.form.savingLimit == false }
        XCTAssertEqual(m.state.settings?.form.limitText, "")
    }

    func testClosingSettingsMasksAPeekedBreakdown() async throws {
        let m = try await model()
        m.setHideBalances(true)
        let id = try XCTUnwrap(m.state.rows?.activeAccounts.first?.value?.id)
        m.openSettings(id)
        m.togglePeek(AccountsPeekBreakdown(accountId: id))
        m.closeSettings()
        XCTAssertNil(m.state.settings)
        XCTAssertTrue(balances(m).allSatisfy { $0 == HiddenAmounts.shared.TEXT })
    }

    func testSigningOutAnotherDevice() async throws {
        let m = try await model()
        let before = try XCTUnwrap(m.state.devices?.total)
        let row = try XCTUnwrap(m.state.devices?.entries.compactMap { $0 as? DeviceEntryGroup }.first?.rows.first)
        m.requestSignOut(.otherDevice(id: row.id, name: row.name))
        XCTAssertNotNil(m.state.confirmSignOut)
        m.confirmSignOut()
        XCTAssertNil(m.state.confirmSignOut)
        try await waitUntil { (m.state.devices?.total ?? 0) == before - 1 }
        try await waitUntil { app.toasts.message == "\(row.name) is signed out." }
    }

    func testSigningOutAPlatformGroup() async throws {
        let m = try await model()
        let group = try XCTUnwrap(m.state.devices?.entries.compactMap { $0 as? DeviceEntryGroup }.first)
        m.requestSignOut(.platform(group.signOutAll))
        m.confirmSignOut()
        try await waitUntil { !(m.state.devices?.entries.contains { ($0 as? DeviceEntryGroup)?.platform == group.platform } ?? true) }
        XCTAssertNotNil(app.toasts.message)
    }

    func testDeleteAccountSheetSaysWhatGoes() async throws {
        let m = try await model()
        m.openDeleteAccount()
        let form = try XCTUnwrap(m.state.deleteAccount)
        XCTAssertNil(form.memberOf)
        XCTAssertTrue(form.body.hasPrefix("Your banks are unlinked at Plaid"))
        m.closeDeleteAccount()
        XCTAssertNil(m.state.deleteAccount)
    }

    func testCountsForTheSettingsRows() async throws {
        let m = try await model()
        try await waitUntil { m.state.rulesCount != nil && m.state.categoriesCount != nil && m.state.familyPeople != nil }
        XCTAssertGreaterThan(m.state.categoriesCount ?? 0, 0)
    }
}

/// I5: Plaid Link (link token → Link → exchange / re-auth complete) with the stub opener against FakeBackend.
@MainActor
final class PlaidLinkTests: XCTestCase {
    private var app: AppContainer!
    private var stub: StubPlaidLinkOpener!

    override func setUp() async throws {
        app = AppContainer.fake()
        stub = StubPlaidLinkOpener()
        app.plaid.opener = stub
    }

    private func connections() -> [Connection] { (app.repos.connections.connections.value.value as? [Connection]) ?? [] }

    func testLinkingABankExchangesThePublicTokenAndSaysSo() async throws {
        _ = try await app.repos.connections.refresh()
        let before = connections().count
        app.plaid.link()
        XCTAssertEqual(app.plaid.preparing, .newAccount)
        try await waitUntil { self.app.toasts.message?.hasPrefix("Linked First Platypus Bank.") == true }
        XCTAssertNil(app.plaid.preparing)
        XCTAssertEqual(stub.openedTokens.count, 1)
        try await waitUntil { self.connections().count == before + 1 }
    }

    func testFixingAConnectionCompletesReauth() async throws {
        _ = try await app.repos.connections.refresh()
        let reauth = try XCTUnwrap(connections().first { $0.status == .needsReauth })
        app.plaid.fix(reauth.id)
        XCTAssertEqual(app.plaid.preparing, .fix(reauth.id))
        try await waitUntil { self.app.toasts.message == "Connection fixed. Syncing resumes on every device." }
        try await waitUntil { self.connections().first { $0.id == reauth.id }?.status == .connected }
    }

    func testClosingLinkSaysNothingAndAFailureSaysWhy() async throws {
        stub.outcome = .exited(nil)
        app.plaid.link()
        try await waitUntil { self.stub.openedTokens.count == 1 }
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertNil(app.toasts.message)
        stub.outcome = .exited("The bank is down. Try again later.")
        app.plaid.link()
        try await waitUntil { self.app.toasts.message == "The bank is down. Try again later." }
    }

    func testOverviewFixOpensPlaid() async throws {
        let m = OverviewModel(app: app)
        _ = try await app.repos.connections.refresh()
        let reauth = try XCTUnwrap(connections().first { $0.status == .needsReauth })
        m.fix(reauth.id)
        try await waitUntil { self.stub.openedTokens.count == 1 }
    }
}
