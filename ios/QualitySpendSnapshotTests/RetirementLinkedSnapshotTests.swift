import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Retirement balances from Plaid (design/retirement-balances, frames A–S; Android `RetirementLinkedSnapshotTest`): the
/// Balance sheet in every state (typed field-first with accounts, released accounts-first, linked with Kelly's account,
/// paused re-auth for the owner and a member, paused hidden, Kelly after a move took her last account, nothing to offer,
/// a member's linked sheet), the person cards linked and paused (and with Hide balances), person settings' suffix,
/// wizard step 3, and Accounts' "Counts toward retirement" row and picker. Now is the fake data's (Nov 28 2026, 9 pm UTC).
@MainActor
final class RetirementLinkedSnapshotTests: XCTestCase {
    private let data = FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    private let today = Kotlinx_datetimeYearMonth(year: 2026, month: 12)
    private let zone = Kotlinx_datetimeTimeZone.companion.UTC
    private let ids = FakeQualitySpendData.companion
    private var linked: Retirement { data.retirementLinked }
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func waitUntil(_ condition: @MainActor () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !condition() {
            if Date() > end { return XCTFail("timed out") }
            try await Task.sleep(for: .milliseconds(20))
        }
    }

    private func state(_ r: Retirement, member: Bool = false, hide: Bool = false, _ change: (inout RetirementUiState.Local) -> Void = { _ in }) -> RetirementUiState {
        var l = RetirementUiState.Local()
        l.hideBalances = hide
        change(&l)
        return RetirementUiState.map(r, error: nil, today: today, zone: zone, local: l, canEdit: !member, ownerName: "Matt", now: data.now)
    }

    private func balance(_ name: String, _ r: Retirement, _ personId: String, member: Bool = false) {
        guard let p = r.person(id: personId) else { return XCTFail("no person") }
        let s = state(r, member: member) {
            $0.sheet = RetirementSheetBalance(personId: personId, text: RetirementInput.shared.amountText(m: p.balance), fromSettings: false, error: nil)
        }
        guard let ui = s.sheet else { return XCTFail("no sheet") }
        XCTAssertNotNil(s.balance)
        snap(RetirementSheetView(sheet: ui, balance: s.balance), named: name, fullScreen: false)
    }

    /// Kotlin `copy` for the fields these states change (SKIE's `doCopy` needs every argument).
    private func with(
        _ p: RetirementPerson, source: RetirementBalanceSource? = nil, paused: RetirementPaused? = nil, released: RetirementReleased? = nil
    ) -> RetirementPerson {
        p.doCopy(
            id: p.id, position: p.position, name: p.name, birthMonth: p.birthMonth, salary: p.salary, contributionBp: p.contributionBp,
            matchBp: p.matchBp, matchUpToBp: p.matchUpToBp, pensionBp: p.pensionBp, balance: p.balance, balanceUpdatedAt: p.balanceUpdatedAt,
            stopWorkMonth: p.stopWorkMonth, withdrawalAge: p.withdrawalAge, retirementYears: p.retirementYears, contributionKind: p.contributionKind,
            contributionMonthly: p.contributionMonthly, matchKind: p.matchKind, matchMonthly: p.matchMonthly, balanceSource: source ?? p.balanceSource,
            balanceAsOf: p.balanceAsOf, paused: paused ?? p.paused, released: released ?? p.released, accountIds: p.accountIds,
            growsFrom: p.growsFrom, growthYears: p.growthYears
        )
    }

    private func plan(_ r: Retirement, people: [RetirementPerson]? = nil, accounts: [RetirementAccount]? = nil) -> Retirement {
        Retirement(settings: r.settings, people: people ?? r.people, outlook: nil, eligibleAccounts: accounts ?? r.eligibleAccounts)
    }

    private func person(_ r: Retirement, _ id: String, _ f: (RetirementPerson) -> RetirementPerson) -> Retirement {
        plan(r, people: r.people.map { $0.id == id ? f($0) : $0 })
    }

    // MARK: The Balance sheet (§3.2)

    /// C: typed, the field first (focused in the app), then the accounts to tick and the unmarked one; Save.
    func testTypedWithAccounts() { balance("retirement_balance_typed_accounts", data.retirement, ids.PERSON_MATT) }

    /// G: Fidelity was unlinked: the note, the accounts first, then "Or type it in".
    func testReleased() {
        let r = person(data.retirement, ids.PERSON_MATT) { with($0, released: RetirementReleased(at: data.now, kind: .unlinked, name: "Fidelity")) }
        balance("retirement_balance_released", r, ids.PERSON_MATT)
    }

    /// D: linked: the total, both accounts ticked, Kelly's ("counted for Kelly") and the unmarked one; no Save.
    func testLinked() { balance("retirement_balance_linked", linked, ids.PERSON_MATT) }

    /// E: Vanguard needs re-auth: the warning line, Fix Vanguard, the prefilled field and "A newer sync replaces this."
    func testPausedReauth() { balance("retirement_balance_paused_reauth", linked, ids.PERSON_KELLY) }

    /// I (bottom): the same for a member: "Ask Matt to fix it in Accounts.", no Fix, plain rows.
    func testPausedReauthMember() { balance("retirement_balance_paused_reauth_member", linked, ids.PERSON_KELLY, member: true) }

    /// F: the Roth is hidden in Accounts: one muted note (EyeOff), its row still ticked with no amount.
    func testPausedHidden() {
        let hidden = plan(linked, accounts: linked.eligibleAccounts.filter { $0.accountId != ids.ACCOUNT_ROTH })
        let r = person(hidden, ids.PERSON_MATT) {
            with($0, source: .paused, paused: RetirementPaused(reason: .hidden, accountId: ids.ACCOUNT_ROTH, itemId: ids.ITEM_VANGUARD, institutionName: "Vanguard", accountLabel: "Roth IRA ••0912"))
        }
        balance("retirement_balance_paused_hidden", r, ids.PERSON_MATT)
    }

    /// S: Matt ticked Kelly's IRA, her last account: her sheet afterwards (note, accounts first, field).
    func testMovedRelease() throws {
        let after = try XCTUnwrap(linked.withLink(personId: ids.PERSON_MATT, accountId: ids.ACCOUNT_IRA, now: data.now)).retirement
        balance("retirement_balance_moved_release", after, ids.PERSON_KELLY)
    }

    /// H: nothing to offer: today's sheet plus the hint to link the bank in Accounts.
    func testNoAccounts() { balance("retirement_balance_no_accounts", plan(data.retirement, accounts: []), ids.PERSON_KELLY) }

    /// I: a member's linked sheet: the total, the ticked accounts as plain rows, "Only Matt can change synced accounts."
    func testMemberLinked() { balance("retirement_balance_member_linked", linked, ids.PERSON_MATT, member: true) }

    // MARK: Person cards (§3.1), settings (§3.4)

    /// A: Matt synced ("Synced yesterday · 2 accounts"), Kelly paused ("Vanguard needs re-auth").
    func testCards() { snap(RetirementCardsList(state: state(linked), actions: .init()).padding(16), named: "retirement_linked_cards", fullScreen: false) }

    /// Q: Hide balances: amounts masked, the captions stay.
    func testCardsHidden() {
        snap(RetirementCardsList(state: state(linked, hide: true), actions: .init()).padding(16), named: "retirement_linked_cards_hidden", fullScreen: false)
    }

    /// B: "$1,007,700.58 · synced yesterday".
    func testSettings() throws {
        let s = state(linked) { $0.sheet = RetirementSheetSettings(personId: ids.PERSON_MATT) }
        snap(RetirementSheetView(sheet: try XCTUnwrap(s.sheet)), named: "retirement_linked_settings", fullScreen: false)
    }

    // MARK: Wizard step 3 (§3.3)

    private func wizard(_ name: String, ticks: [String]) {
        let pay = RetirementWizardAnswers.companion.DEFAULT_PAY.withSalary(text: "102,948")
        var actions: [any RetirementWizardAction] = [
            RetirementWizardActionNameText(text: "Kelly"), RetirementWizardActionPickBirth(month: Kotlinx_datetimeYearMonth(year: 1981, month: 7)),
            RetirementWizardActionNext.shared, RetirementWizardActionPayChange(form: pay), RetirementWizardActionNext.shared,
        ]
        actions += ticks.map { RetirementWizardActionToggleAccount(accountId: $0) }
        let a = actions.reduce(RetirementWizard.shared.start()) { RetirementWizard.shared.reduce(a: $0, action: $1, today: today) }
        XCTAssertEqual(a.step, .balance)
        let oneMatt = Retirement(settings: RetirementUiState.defaultSettings, people: [data.retirementMatt], outlook: nil, eligibleAccounts: data.retirementAccounts)
        let view = RetirementWizardDisplayKt.retirementWizardView(
            a: a, settings: RetirementUiState.defaultSettings, today: today, r: oneMatt, canLink: true, now: data.now, zone: zone
        )
        snap(AddRetirementPersonContent(view: view), named: name)
    }

    /// Nothing ticked: the accounts first, then "Or type it in" (keyboard down).
    func testWizardAccounts() { wizard("retirement_wizard_balance_accounts", ticks: []) }

    /// J: two ticked: the field becomes the read-only total.
    func testWizardTicked() { wizard("retirement_wizard_balance_ticked", ticks: [ids.ACCOUNT_401K, ids.ACCOUNT_ROTH]) }

    // MARK: Accounts › account settings (§3.5)

    private func rothSettings() async throws -> (AppContainer, AccountsModel) {
        let backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: true, thisDevice: .ios))
        backend.setRetirement(r: backend.data.retirementLinked)
        let app = AppContainer.fake(backend: backend)
        let m = AccountsModel(app: app)
        run = Task { await m.run() }
        try await waitUntil { m.state.canEditAccountSettings && m.state.rows?.activeAccounts.isEmpty == false }
        m.openSettings(ids.ACCOUNT_ROTH)
        try await waitUntil { m.state.countsToward != nil }
        return (app, m)
    }

    /// K: "Counts toward retirement · Matt".
    func testCountsTowardRow() async throws {
        let (app, m) = try await rothSettings()
        snap(
            AccountSettingsSheet(model: try XCTUnwrap(m.state.settings), countsToward: m.state.countsToward, onClose: {}).environment(app),
            named: "account_settings_counts_toward", fullScreen: false
        )
    }

    /// L: the picker: Matt (selected), Kelly, Not counted; plain names, no person squares.
    func testCountsTowardPicker() async throws {
        let (app, m) = try await rothSettings()
        snap(
            CountsTowardSheet(model: try XCTUnwrap(m.state.countsToward), onPick: { _ in }, onClose: {}).environment(app),
            named: "account_settings_counts_toward_picker", fullScreen: false
        )
    }
}
