import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Retirement balances from Plaid (design/retirement-balances) against FakeBackend: the Balance sheet's order and ticks,
/// Undo after an untick and after a move that releases the other person, members, Fix, the wizard's create-then-link
/// notice, and Accounts' "Counts toward retirement".
@MainActor
final class RetirementLinkedTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []
    private let ids = FakeQualitySpendData.companion

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: true, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        app.prefs.hideBalances = false
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func loaded(_ r: Retirement? = nil) async throws -> RetirementModel {
        if let r { backend.setRetirement(r: r) }
        let m = RetirementModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.people.count == (r?.people.count ?? 2) }
        return m
    }

    private func saved(_ id: String) -> RetirementPerson? { app.repos.retirement.person(id: id) }

    private func undo() throws {
        let run = try XCTUnwrap(app.toasts.action?.run)
        app.toasts.dismiss()
        run()
    }

    func testATypedPersonTypesFirstAndTickingLinks() async throws {
        let m = try await loaded()
        m.openBalance(ids.PERSON_MATT)
        let sheet = try XCTUnwrap(m.state.balance)
        XCTAssertEqual(sheet.order, .fieldFirst)
        XCTAssertTrue(sheet.focusField)
        XCTAssertEqual(sheet.sections.map(\.header), ["Sync from your accounts", "Not marked as retirement"])
        XCTAssertTrue(sheet.showSave)

        m.toggleAccount(ids.ACCOUNT_401K, true)
        try await waitUntil { self.saved(self.ids.PERSON_MATT)?.balanceSource == .linked }
        XCTAssertEqual(m.state.balance?.total?.detail, "From 401(k) ••3318")
        XCTAssertEqual(m.state.balance?.showSave, false)
        XCTAssertEqual(m.state.people.first?.person.value.caption?.text.hasSuffix("· 401(k) ••3318"), true)
    }

    func testUntickingTheLastAccountTypesItInAgainWithUndo() async throws {
        let m = try await loaded()
        m.openBalance(ids.PERSON_MATT)
        m.toggleAccount(ids.ACCOUNT_401K, true)
        try await waitUntil { self.saved(self.ids.PERSON_MATT)?.balanceSource == .linked }
        let synced = try XCTUnwrap(saved(ids.PERSON_MATT)).balance

        m.toggleAccount(ids.ACCOUNT_401K, false)
        try await waitUntil { self.app.toasts.message == "Matt's balance is typed in again." }
        XCTAssertEqual(saved(ids.PERSON_MATT)?.balanceSource, .typed)
        // The field comes back prefilled with the synced total.
        XCTAssertEqual((m.state.sheet as? RetirementSheetUiBalance)?.text, RetirementInput.shared.amountText(m: synced))
        XCTAssertEqual(m.state.balance?.fieldLabel, "All retirement accounts, today")

        try undo()
        try await waitUntil { self.saved(self.ids.PERSON_MATT)?.balanceSource == .linked }
    }

    func testAMoveThatTakesKellysLastAccountSaysSoAndUndoes() async throws {
        let m = try await loaded(backend.data.retirementLinked)
        m.openBalance(ids.PERSON_MATT)
        m.toggleAccount(ids.ACCOUNT_IRA, true)
        try await waitUntil { self.app.toasts.message == "IRA ••5521 moved to Matt. Kelly's balance is typed in again." }
        XCTAssertEqual(saved(ids.PERSON_KELLY)?.balanceSource, .typed)
        XCTAssertEqual(saved(ids.PERSON_KELLY)?.released?.kind, .moved)

        try undo()
        try await waitUntil { self.saved(self.ids.PERSON_KELLY)?.accountIds == [self.ids.ACCOUNT_IRA] }
        XCTAssertFalse(saved(ids.PERSON_MATT)?.accountIds.contains(ids.ACCOUNT_IRA) ?? true)
    }

    func testAFailedTickRollsBackAndSaysWhy() async throws {
        let m = try await loaded()
        m.openBalance(ids.PERSON_KELLY)
        backend.failNext = AppErrorOffline.shared
        m.toggleAccount(ids.ACCOUNT_IRA, true)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertNil(app.toasts.action)
        XCTAssertEqual(saved(ids.PERSON_KELLY)?.balanceSource, .typed)
    }

    func testPausedForReauthOffersFixThroughPlaid() async throws {
        let m = try await loaded(backend.data.retirementLinked)
        m.openBalance(ids.PERSON_KELLY)
        let paused = try XCTUnwrap(m.state.balance?.paused)
        XCTAssertTrue(paused.isReauth)
        XCTAssertEqual(paused.fixLabel, "Fix Vanguard")
        XCTAssertEqual(m.state.balance?.focusField, false)
        XCTAssertEqual(m.state.balance?.fieldHelper, "A newer sync replaces this.")
        XCTAssertEqual(m.state.people.last?.person.value.caption?.isReauth, true)

        m.fix(paused.itemId)
        try await waitUntil { self.app.plaid.fixedCount == 1 }
        XCTAssertEqual((app.plaid.opener as? StubPlaidLinkOpener)?.openedTokens.count, 1)
    }

    func testAMemberSeesLinksButCannotChangeThem() async throws {
        backend.setFamily(f: backend.data.memberFamily)
        let m = try await loaded(backend.data.retirementLinked)
        m.openBalance(ids.PERSON_KELLY)
        let sheet = try XCTUnwrap(m.state.balance)
        XCTAssertNil(sheet.paused?.fixLabel)
        XCTAssertTrue(sheet.sections.flatMap(\.rows).allSatisfy { !$0.checkable })
        XCTAssertTrue(sheet.showSave, "members still type a balance")

        m.toggleAccount(ids.ACCOUNT_IRA, false)
        m.fix(ids.ITEM_VANGUARD)
        try await Task.sleep(for: .milliseconds(200))
        XCTAssertEqual(saved(ids.PERSON_KELLY)?.accountIds, [ids.ACCOUNT_IRA])
        XCTAssertNil(app.plaid.preparing)
    }

    func testSettingsSuffixAndCardWordsCarryNoAmountWhileHidden() async throws {
        app.prefs.hideBalances = true
        let m = try await loaded(backend.data.retirementLinked)
        let matt = try XCTUnwrap(m.state.people.first?.person.value)
        XCTAssertTrue(matt.balanceDescription.hasPrefix("Matt's balance today hidden, "))
        XCTAssertFalse(matt.balanceDescription.contains("$"))
        m.openSettings(ids.PERSON_MATT)
        let row = try XCTUnwrap((m.state.sheet as? RetirementSheetUiSettings)?.rows.first { $0.field == .balance })
        XCTAssertTrue(row.value.contains(" · synced "), row.value)
        XCTAssertFalse(row.value.contains("1,007"), row.value)
        XCTAssertTrue(row.spokenValue?.hasPrefix("hidden, synced ") == true, row.spokenValue ?? "")
        app.prefs.hideBalances = false
    }

    // MARK: Wizard

    private func wizardToBalance(_ w: AddRetirementPersonModel) {
        w.act(RetirementWizardActionNameText(text: "Kelly"))
        w.act(RetirementWizardActionPickBirth(month: Kotlinx_datetimeYearMonth(year: 1981, month: 7)))
        w.act(RetirementWizardActionNext.shared)
        w.act(RetirementWizardActionPayChange(form: RetirementWizardAnswers.companion.DEFAULT_PAY.withSalary(text: "90000")))
        w.act(RetirementWizardActionNext.shared)
    }

    func testTheWizardCreatesThenLinksAndHandsRetirementTheMove() async throws {
        // Matt alone, linked to the 401(k) and the Roth.
        let linked = backend.data.retirementLinked
        let matt = try XCTUnwrap(linked.person(id: ids.PERSON_MATT))
        let r = Retirement(settings: linked.settings, people: [matt], outlook: nil,
                           eligibleAccounts: linked.eligibleAccounts.map { $0.accountId == ids.ACCOUNT_IRA ? $0.doCopy(accountId: $0.accountId, label: $0.label, mask: $0.mask, institutionName: $0.institutionName, unmarked: $0.unmarked, balance: $0.balance, balanceDate: $0.balanceDate, balanceAsOf: $0.balanceAsOf, personId: nil, itemStatus: .connected) : $0 })
        _ = try await loaded(r)
        let w = AddRetirementPersonModel(app: app)
        runs.append(Task { await w.load() })
        wizardToBalance(w)
        let step = try XCTUnwrap(w.view.content as? RetirementWizardContentBalance)
        XCTAssertTrue(step.accountsFirst)
        XCTAssertNil(step.total)

        w.act(RetirementWizardActionToggleAccount(accountId: ids.ACCOUNT_IRA))
        w.act(RetirementWizardActionToggleAccount(accountId: ids.ACCOUNT_ROTH))
        XCTAssertEqual((w.view.content as? RetirementWizardContentBalance)?.total?.detail, "From 2 accounts")
        for _ in 0..<3 { w.act(RetirementWizardActionNext.shared) }
        XCTAssertEqual(w.view.stepLabel, "Review")
        w.act(RetirementWizardActionNext.shared)
        try await waitUntil { w.done }
        let notice = try XCTUnwrap(w.notice)
        XCTAssertEqual(notice.text, "Roth IRA ••0912 moved to Kelly.")
        XCTAssertEqual(notice.undo?.personId, ids.PERSON_MATT)
        let kelly = try XCTUnwrap(app.repos.retirement.retirement.value.value?.people.first { $0.name == "Kelly" })
        XCTAssertEqual(Set(kelly.accountIds), [ids.ACCOUNT_IRA, ids.ACCOUNT_ROTH])
    }

    func testAMemberTypesTheWizardBalance() async throws {
        backend.setFamily(f: backend.data.memberFamily)
        _ = try await loaded(Retirement(settings: backend.data.retirement.settings, people: [backend.data.retirementMatt], outlook: nil, eligibleAccounts: backend.data.retirementAccounts))
        let w = AddRetirementPersonModel(app: app)
        runs.append(Task { await w.load() })
        wizardToBalance(w)
        XCTAssertEqual((w.view.content as? RetirementWizardContentBalance)?.accountsFirst, false)
        w.act(RetirementWizardActionToggleAccount(accountId: ids.ACCOUNT_IRA))
        XCTAssertNil((w.view.content as? RetirementWizardContentBalance)?.total)
    }

    // MARK: Accounts › Counts toward retirement

    private func accounts() async throws -> AccountsModel {
        backend.setRetirement(r: backend.data.retirementLinked)
        let m = AccountsModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.canEditAccountSettings && m.state.rows?.activeAccounts.isEmpty == false }
        return m
    }

    func testCountsTowardMovesTheAccountWithUndo() async throws {
        let m = try await accounts()
        m.openSettings(ids.ACCOUNT_ROTH)
        try await waitUntil { m.state.countsToward != nil }
        let ct = try XCTUnwrap(m.state.countsToward)
        XCTAssertEqual(ct.subtitle, "Matt")
        XCTAssertEqual(ct.options.map(\.label), ["Matt", "Kelly", "Not counted"])

        m.openCountsToward()
        XCTAssertTrue(m.state.countsTowardOpen)
        m.pickCountsToward(ids.PERSON_KELLY)
        XCTAssertFalse(m.state.countsTowardOpen)
        try await waitUntil { self.app.toasts.message == "Roth IRA ••0912 moved to Kelly." }
        XCTAssertEqual(m.state.countsToward?.subtitle, "Kelly")

        try undo()
        try await waitUntil { m.state.countsToward?.subtitle == "Matt" }
    }

    func testClosingThePickerKeepsTheAccountSheet() async throws {
        let m = try await accounts()
        m.openSettings(ids.ACCOUNT_ROTH)
        try await waitUntil { m.state.countsToward != nil }
        m.openCountsToward()
        m.closeCountsToward()
        XCTAssertFalse(m.state.countsTowardOpen)
        XCTAssertNotNil(m.state.settings)
        XCTAssertEqual(saved(ids.PERSON_MATT)?.accountIds.contains(ids.ACCOUNT_ROTH), true)
    }

    func testNotCountedUnlinks() async throws {
        let m = try await accounts()
        m.openSettings(ids.ACCOUNT_ROTH)
        try await waitUntil { m.state.countsToward != nil }
        m.pickCountsToward(nil)
        try await waitUntil { m.state.countsToward?.subtitle == "No" }
        XCTAssertEqual(saved(ids.PERSON_MATT)?.accountIds, [ids.ACCOUNT_401K])
    }

    func testAccountsThatCantCountHaveNoRow() async throws {
        let m = try await accounts()
        m.openSettings(ids.ACCOUNT_BCU)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertNotNil(m.state.settings)
        XCTAssertNil(m.state.countsToward)
    }
}
