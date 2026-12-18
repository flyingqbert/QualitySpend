import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I6: Retirement (Matt and Kelly, Dec 2026 as on the wireframes), its sheets, the Add person wizard and Overview's card.
@MainActor
final class RetirementSnapshotTests: XCTestCase {
    private let data = FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    private let today = Kotlinx_datetimeYearMonth(year: 2026, month: 12)
    private let zone = Kotlinx_datetimeTimeZone.companion.UTC
    private typealias Local = RetirementUiState.Local

    private func plan(_ people: [RetirementPerson]? = nil, before: Int32 = 700, after: Int32 = 500) -> Retirement {
        Retirement(settings: RetirementSettings(roiBeforeBp: before, roiAfterBp: after, taxRateBp: 2800), people: people ?? data.retirement.people, outlook: nil, eligibleAccounts: [])
    }

    private func state(_ r: Retirement? = nil, _ change: (inout Local) -> Void = { _ in }) -> RetirementUiState {
        var l = Local()
        change(&l)
        return RetirementUiState.map(r ?? plan(), error: nil, today: today, zone: zone, local: l, canEdit: true, ownerName: "Matt", now: data.now)
    }

    private func screen(_ s: RetirementUiState, _ name: String, looks: [Look] = Look.allCases) {
        snap(RetirementContent(state: s, actions: .init()), named: name, looks: looks)
    }

    /// The whole scroll, without the dock.
    private func list(_ s: RetirementUiState, _ name: String, looks: [Look] = Look.allCases) {
        snap(RetirementCardsList(state: s, actions: .init()).padding(16), named: name, fullScreen: false, looks: looks)
    }

    private func sheet(_ sheet: any RetirementSheet, _ name: String, hide: Bool = false, _ r: Retirement? = nil, looks: [Look] = Look.allCases) {
        let s = state(r, { $0.sheet = sheet; $0.hideBalances = hide })
        guard let ui = s.sheet else { return XCTFail("no sheet") }
        snap(RetirementSheetView(sheet: ui, balance: s.balance), named: name, fullScreen: false, looks: looks)
    }

    private var matt: RetirementPerson { data.retirementMatt }
    private var kelly: RetirementPerson { data.retirementKelly }

    func testTwoPeople() { screen(state(), "retirement_two_people") }
    func testTwoPeopleFull() { list(state(plan(before: 900, after: 600)), "retirement_two_people_full") }
    func testOnePerson() { screen(state(plan([matt])), "retirement_one_person", looks: [.light]) }
    func testEmpty() { screen(state(plan([])), "retirement_empty") }
    func testTable() { list(state { $0.showTable = true }, "retirement_table", looks: [.light, .largeFont]) }
    func testReturnsExpanded() { screen(state { $0.returnsExpanded = true }, "retirement_returns_expanded", looks: [.largeFont]) }

    func testHidden() {
        screen(state { $0.hideBalances = true }, "retirement_hidden")
        list(state { $0.hideBalances = true; $0.showTable = true }, "retirement_hidden_full", looks: [.light])
        screen(state { $0.hideBalances = true; $0.peeking = RetirementPeekDock.shared }, "retirement_hidden_peek", looks: [.light])
    }

    /// Stopped already, returns 0% / 0%: no Growth, keep the principal $0.
    func testPastStopZeroReturns() {
        let d = matt.toDraft().withStop(month: Kotlinx_datetimeYearMonth(year: 2026, month: 3))
        list(state(plan([d.asPerson(position: 0, balanceUpdatedAt: matt.balanceUpdatedAt)], before: 0, after: 0)), "retirement_past_stop", looks: [.light])
    }

    func testTypedEditors() {
        sheet(RetirementSheetBalance(personId: matt.id, text: "1,007,700.58", fromSettings: false, error: nil), "retirement_balance")
        sheet(RetirementSheetName(personId: kelly.id, text: "", error: "Enter a name."), "retirement_name", looks: [.light])
        sheet(RetirementSheetPay(personId: kelly.id, form: RetirementPayForm.companion.from(d: kelly.toDraft())), "retirement_pay")
        let form = RetirementPayForm.companion.from(d: kelly.toDraft()).withSalary(text: "").withContributionKind(kind: .amount).withContribution(text: "x")
        sheet(RetirementSheetPay(personId: kelly.id, form: form.validate().first!), "retirement_pay_errors", looks: [.light, .largeFont])
    }

    func testTapEditors() {
        sheet(RetirementSheetBirth(personId: kelly.id), "retirement_birth")
        sheet(RetirementSheetStop(personId: kelly.id, year: nil), "retirement_stop")
        sheet(RetirementSheetWithdrawalAge(personId: kelly.id), "retirement_withdrawal_age")
        sheet(RetirementSheetYears(personId: kelly.id), "retirement_years")
        let late = kelly.toDraft().withWithdrawalAge(age: 52).asPerson(position: 1, balanceUpdatedAt: kelly.balanceUpdatedAt)
        sheet(RetirementSheetBirth(personId: late.id), "retirement_birth_fix", plan([late]), looks: [.light])
    }

    func testSettingsAndTax() {
        sheet(RetirementSheetSettings(personId: kelly.id), "retirement_settings")
        sheet(RetirementSheetSettings(personId: kelly.id), "retirement_settings_hidden", hide: true, looks: [.light])
        sheet(RetirementSheetTax.shared, "retirement_tax")
        sheet(RetirementSheetTaxOther(text: "99", error: RetirementInput.shared.percentProblem(maxBp: 6000)), "retirement_tax_other", looks: [.light])
    }

    // MARK: Add person

    private func wizard(_ step: RetirementWizardStep, _ name: String, stop: Int32 = 2037, looks: [Look] = Look.allCases) {
        let month = today
        let pay = RetirementWizardAnswers.companion.DEFAULT_PAY.withSalary(text: "102,948").withContribution(text: "4").withMatch(text: "75").withMatchUpTo(text: "4")
        let actions: [any RetirementWizardAction] = [
            RetirementWizardActionNameText(text: "Kelly"), RetirementWizardActionPickBirth(month: Kotlinx_datetimeYearMonth(year: 1981, month: 7)),
            RetirementWizardActionPayChange(form: pay), RetirementWizardActionBalanceText(text: "416,672.81"),
            RetirementWizardActionPickStop(month: Kotlinx_datetimeYearMonth(year: stop, month: 7)), RetirementWizardActionSetYears(years: 40),
        ]
        var a = actions.reduce(RetirementWizard.shared.start()) { RetirementWizard.shared.reduce(a: $0, action: $1, today: month) }
        while a.step != step {
            let next = RetirementWizard.shared.reduce(a: a, action: RetirementWizardActionNext.shared, today: month)
            guard next.step != a.step else { return XCTFail("stuck on \(a.step)") }
            a = next
        }
        let view = RetirementWizardDisplayKt.retirementWizardView(a: a, settings: RetirementUiState.defaultSettings, today: today)
        snap(AddRetirementPersonContent(view: view), named: name, looks: looks)
    }

    func testWizard() {
        wizard(.who, "wizard_who")
        wizard(.pay, "wizard_pay")
        wizard(.balance, "wizard_balance")
        wizard(.dates, "wizard_dates")
        wizard(.dates, "wizard_dates_fix", stop: 2043)
        wizard(.years, "wizard_years")
        wizard(.review, "wizard_review")
    }

    // MARK: Overview's card

    func testOverviewCard() {
        let day = Kotlinx_datetimeLocalDate(year: 2026, month: 12, day: 4)
        func card(_ r: Retirement, hide: Bool) -> RetirementCard { RetirementCard(card: RetirementCardState.of(r, today: day, hideBalances: hide, peeking: false)!) }
        snap(VStack(spacing: 12) { card(plan(), hide: false); card(plan(), hide: true); card(plan([]), hide: false) }.padding(16), named: "overview_retirement", fullScreen: false)
    }
}
