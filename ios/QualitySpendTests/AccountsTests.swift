import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Accounts (Hide balances and peek, Manage accounts, account settings, devices, delete) against FakeBackend.
@MainActor
final class AccountsTests: XCTestCase {
    private var app: AppContainer!
    private var backend: FakeBackend!
    private var runs: [Task<Void, Never>] = []

    private func model(reauth: Bool = true, checking: Bool = false, plans529: Bool = false) async throws -> AccountsModel {
        let backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: reauth, includeBcuChecking: checking, include529Example: plans529, includeRetirementExample: false, thisDevice: .ios))
        self.backend = backend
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

    // MARK: 529 projection

    private let kids = "acc-529-5521"
    private let sam = "acc-529-7710"

    private func plan(_ m: AccountsModel) -> Plan529? { m.state.settings?.plan529?.section.chartPlan }

    private func open529(_ id: String) async throws -> AccountsModel {
        let m = try await model(plans529: true)
        m.openSettings(id)
        XCTAssertNotNil(m.state.settings?.plan529)
        return m
    }

    func testGrowthFollowsTheDragAndSavesOnRelease() async throws {
        let m = try await open529(kids)
        m.dragGrowth(800)
        XCTAssertEqual(plan(m)?.growthBp, 800)
        XCTAssertEqual(m.state.settings?.form.growthDragBp?.int32Value, 800)
        m.releaseGrowth()
        XCTAssertNil(m.state.settings?.form.growthDragBp)
        try await waitUntil { self.plan(m)?.growthBp == 800 }
    }

    func testFirstDrawStartSavesADefaultPlanAndGoesBack() async throws {
        let m = try await open529(sam)
        XCTAssertTrue(m.state.settings?.plan529?.section.showSetupButton ?? false)
        m.openDrawStart()
        XCTAssertNotNil(m.state.settings?.plan529?.section.editor?.hint)
        m.pickDrawStart(Kotlinx_datetimeYearMonth(year: 2036, month: 9))
        XCTAssertNil(m.state.settings?.plan529?.section.editor)
        try await waitUntil { m.state.settings?.plan529?.section.saved == true }
        XCTAssertEqual(plan(m)?.drawStartMonth.year, 2036)
        XCTAssertEqual(plan(m)?.growthBp, Plan529Math.shared.DEFAULT_GROWTH_BP)
    }

    func testADrawStartOutOfRangeIsIgnored() async throws {
        let m = try await open529(kids)
        m.openDrawStart()
        m.pickDrawStart(Kotlinx_datetimeYearMonth(year: 2100, month: 1))
        XCTAssertNotNil(m.state.settings?.plan529?.section.editor)
        XCTAssertEqual(plan(m)?.drawStartMonth.year, 2031)
    }

    func testYearsStopAtTheEnds() async throws {
        let m = try await open529(kids)
        for _ in 0..<12 {
            let before = plan(m)?.drawYears
            m.stepDrawYears(1)
            if before == 10 { break }
            try await waitUntil { self.plan(m)?.drawYears == (before ?? 0) + 1 }
        }
        XCTAssertEqual(plan(m)?.drawYears, 10)
        XCTAssertFalse(m.state.settings?.plan529?.section.canMoreYears ?? true)
    }

    func testContributionShowsItsErrorThenSaves() async throws {
        let m = try await open529(kids)
        m.editContribution("abc")
        m.commitContribution()
        XCTAssertEqual(m.state.settings?.plan529?.section.contributionError, Plan529Input.shared.parseContribution(text: "abc").error)
        m.editContribution("300")
        XCTAssertNil(m.state.settings?.plan529?.section.contributionError)
        m.commitContribution()
        try await waitUntil { self.plan(m)?.monthlyContributionCents == 30_000 }
        XCTAssertNil(m.state.settings?.form.contributionText)
    }

    func testClosingTheSheetSavesATypedContribution() async throws {
        let m = try await open529(kids)
        m.editContribution("410")
        m.closeSettings()
        XCTAssertNil(m.state.settings)
        m.openSettings(kids)
        try await waitUntil { self.plan(m)?.monthlyContributionCents == 41_000 }
    }

    func testAFailedContributionComesBackWithItsError() async throws {
        let m = try await open529(kids)
        backend.failNext = AppErrorOffline.shared
        m.editContribution("300")
        m.commitContribution()
        try await waitUntil { m.state.settings?.plan529?.section.contributionError != nil }
        XCTAssertEqual(m.state.settings?.plan529?.section.contributionText, "300")
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.message)
    }

    func testHideBalancesMasksTheProjectionUntilPeeked() async throws {
        let m = try await open529(kids)
        let real = m.state.settings?.plan529?.shown?.value?.view?.summary?.headline
        m.setHideBalances(true)
        XCTAssertTrue(m.state.settings?.plan529?.shown?.hidden ?? false)
        XCTAssertNotEqual(m.state.settings?.plan529?.shown?.value?.view?.summary?.headline, real)
        m.togglePeek(AccountsPeekProjection(accountId: kids))
        XCTAssertEqual(m.state.settings?.plan529?.shown?.value?.view?.summary?.headline, real)
        m.closeSettings()
        m.openSettings(kids)
        XCTAssertTrue(m.state.settings?.plan529?.shown?.hidden ?? false)
    }

    func testPendingReversedIsForCardsOnly() async throws {
        let m = try await model()
        let visa = try XCTUnwrap(m.state.rows?.activeAccounts.first { $0.value?.typeLabel == "Credit card" }?.value?.id)
        m.openSettings(visa)
        XCTAssertTrue(m.state.settings?.canReversePending ?? false)
        m.setPendingReversed(visa, true)
        try await waitUntil { m.state.settings?.pendingReversed == true }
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

    // MARK: Honest sync

    func testNothingNewWhileTheBankIsCheckedSaysSo() {
        let checking = ApiResultOk(value: SyncResult(added: 0, modified: 0, removed: 0, refreshing: true))
        XCTAssertEqual(TransactionsModel.syncMessage(checking), OverviewDisplay.shared.SYNC_CHECKING_BANK)
        let upToDate = ApiResultOk(value: SyncResult(added: 0, modified: 0, removed: 0, refreshing: false))
        XCTAssertEqual(TransactionsModel.syncMessage(upToDate), OverviewDisplay.shared.SYNC_UP_TO_DATE)
        let found = ApiResultOk(value: SyncResult(added: 3, modified: 0, removed: 0, refreshing: true))
        XCTAssertEqual(TransactionsModel.syncMessage(found), "3 new transactions.")
    }

    func testSyncAllShowsTheButtonAndTheResult() async throws {
        let m = try await model()
        XCTAssertEqual(m.state.banks?.showSyncAll, true, "2 banks, one Connected: Sync all banks")
        await m.syncAll()
        XCTAssertFalse(m.state.syncingAll)
        XCTAssertEqual(app.toasts.message, OverviewDisplay.shared.SYNC_UP_TO_DATE)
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
