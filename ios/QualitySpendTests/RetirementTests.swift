import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I6: Retirement and the Add person wizard against FakeBackend (Matt and Kelly).
@MainActor
final class RetirementTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: false, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
        app.prefs.hideBalances = false
    }

    override func tearDown() async throws {
        app.prefs.hideBalances = false
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func loaded() async throws -> RetirementModel {
        let m = RetirementModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.people.count == 2 }
        return m
    }

    private func person(_ m: RetirementModel, _ name: String) throws -> String { try XCTUnwrap(m.state.people.first { $0.person.value.card.name == name }).id }
    private func saved(_ id: String) -> RetirementPerson? { app.repos.retirement.person(id: id) }

    func testMapsTheScreen() async throws {
        let m = try await loaded()
        XCTAssertNotNil(m.state.together)
        XCTAssertFalse(m.state.canAddPerson)
        XCTAssertNil(m.state.resetReturnsText)
        XCTAssertEqual(m.state.chart?.value.tops.count, 2)
        XCTAssertEqual(m.state.dock?.value.returnsSummary, "7% · 5%")
    }

    func testReturnsRecomputeWhileDraggingAndSaveOnRelease() async throws {
        let m = try await loaded()
        let before = m.state.dock?.value.income.spendDownAfterTax
        m.dragReturn(before: 900)
        XCTAssertNotEqual(m.state.dock?.value.income.spendDownAfterTax, before)
        XCTAssertEqual(app.repos.retirement.retirement.value.value?.settings.roiBeforeBp, 700)
        m.releaseReturns()
        try await waitUntil { self.app.repos.retirement.retirement.value.value?.settings.roiBeforeBp == 900 }
        XCTAssertEqual(m.state.dock?.value.roiBeforeBp, 900)
        try await waitUntil { m.state.resetReturnsText == "Reset returns to 7% / 5%" }
        m.resetReturns()
        try await waitUntil { m.state.resetReturnsText == nil }
    }

    func testAFailedReturnsSaveRollsBack() async throws {
        let m = try await loaded()
        backend.failNext = AppErrorOffline.shared
        m.dragReturn(after: 300)
        m.releaseReturns()
        try await waitUntil { self.app.toasts.message != nil }
        try await waitUntil { m.state.dock?.value.roiAfterBp == 500 }
    }

    func testBalanceFromTheCardSavesAndCloses() async throws {
        let m = try await loaded()
        let id = try person(m, "Matt")
        m.openBalance(id)
        m.editBalance("abc")
        m.saveBalance()
        XCTAssertEqual((m.state.sheet as? RetirementSheetUiBalance)?.error, "Enter an amount.")
        m.editBalance("2,000,000.50")
        m.saveBalance()
        XCTAssertNil(m.state.sheet)
        try await waitUntil { self.saved(id)?.balance == 200_000_050 }
    }

    func testEditorsGoBackToSettings() async throws {
        let m = try await loaded()
        let id = try person(m, "Kelly")
        m.openSettings(id)
        for field in [RetirementField.balance, .name, .birth, .pay, .stop, .withdrawalAge, .years] {
            m.openField(id, field)
            XCTAssertFalse(m.state.sheet is RetirementSheetUiSettings, "\(field)")
            m.closeSheet()
            XCTAssertTrue(m.state.sheet is RetirementSheetUiSettings, "\(field)")
        }
        m.closeSheet()
        XCTAssertNil(m.state.sheet)
        XCTAssertNil(app.toasts.message)
    }

    /// One Undo for the whole visit; the name saved in it stays.
    func testOneUndoForTheSettingsVisit() async throws {
        let m = try await loaded()
        let id = try person(m, "Kelly")
        let before = try XCTUnwrap(saved(id))
        m.openSettings(id)
        m.openField(id, .years)
        m.setYears(35)
        try await waitUntil { self.saved(id)?.retirementYears == 35 }
        m.closeSheet()
        m.openField(id, .stop)
        m.pickStop(Kotlinx_datetimeYearMonth(year: 2038, month: 7))
        try await waitUntil { self.saved(id)?.stopWorkMonth.year == 2038 }
        m.openField(id, .name)
        m.editName("Kel")
        m.saveName()
        try await waitUntil { self.saved(id)?.name == "Kel" }
        XCTAssertNil(app.toasts.message)
        m.dismissAll()
        try await waitUntil { self.app.toasts.action != nil }
        app.toasts.action?.run()
        try await waitUntil { self.saved(id)?.retirementYears == before.retirementYears }
        XCTAssertEqual(saved(id)?.stopWorkMonth, before.stopWorkMonth)
        XCTAssertEqual(saved(id)?.name, "Kel")
    }

    func testBirthStaysOpenForTheFix() async throws {
        let m = try await loaded()
        let id = try person(m, "Kelly")
        m.openSettings(id)
        m.openField(id, .withdrawalAge)
        // Withdrawals at 56 start with the stop month (Jul 2037); a younger birth date then lands after it.
        for age in stride(from: Int32(59), through: 56, by: -1) {
            m.stepWithdrawalAge(-1)
            try await waitUntil { self.saved(id)?.withdrawalAge == age }
        }
        m.closeSheet()
        m.openField(id, .birth)
        m.pickBirth(Kotlinx_datetimeYearMonth(year: 1978, month: 7))
        try await waitUntil { (m.state.sheet as? RetirementSheetUiBirth)?.fix != nil }
        m.fixWithdrawalAge()
        XCTAssertTrue(m.state.sheet is RetirementSheetUiSettings)
        try await waitUntil { self.saved(id)?.withdrawalAge == 59 }
    }

    func testWorkLongerMovesTheGrid() async throws {
        let m = try await loaded()
        let id = try person(m, "Kelly")
        m.openSettings(id)
        m.openField(id, .stop)
        m.workLonger()
        try await waitUntil { self.saved(id)?.withdrawalAge == 61 }
        XCTAssertEqual((m.state.sheet as? RetirementSheetUiStop)?.shownYear, 2042)
    }

    func testTaxPresetsAndTyped() async throws {
        let m = try await loaded()
        m.openTax()
        m.typeTax()
        XCTAssertEqual((m.state.sheet as? RetirementSheetUiTaxOther)?.text, "28")
        m.editTax("")
        m.saveTax()
        XCTAssertNotNil((m.state.sheet as? RetirementSheetUiTaxOther)?.error)
        m.editTax("31.5")
        m.saveTax()
        XCTAssertNil(m.state.sheet)
        try await waitUntil { m.state.dock?.value.income.taxLink == "31.5% tax" }
    }

    func testDeletingLeavesOnePerson() async throws {
        let m = try await loaded()
        m.openSettings(try person(m, "Kelly"))
        m.askDelete()
        XCTAssertEqual(m.state.confirmDelete?.title, "Delete Kelly?")
        m.confirmDeletion()
        try await waitUntil { m.state.people.count == 1 }
        XCTAssertNil(m.state.sheet)
        XCTAssertNil(m.state.together)
        XCTAssertTrue(m.state.canAddPerson)
    }

    func testOneGroupPeeksAtATime() async throws {
        app.prefs.hideBalances = true
        let m = try await loaded()
        let id = try person(m, "Matt")
        XCTAssertEqual(m.state.people[0].person.value.card.balance, HiddenAmounts.shared.TEXT)
        m.togglePeek(RetirementPeekPerson(personId: id))
        XCTAssertFalse(m.state.people[0].person.hidden)
        XCTAssertTrue(m.state.people[1].person.hidden)
        m.togglePeek(RetirementPeekDock.shared)
        XCTAssertTrue(m.state.people[0].person.hidden)
        XCTAssertEqual(m.state.dock?.hidden, false)
        m.maskAll()
        XCTAssertEqual(m.state.dock?.hidden, true)
    }

    // MARK: Add person

    func testTheWizardCreatesOnePerson() async throws {
        let m = try await loaded()
        m.openSettings(try person(m, "Kelly"))
        m.askDelete()
        m.confirmDeletion()
        try await waitUntil { m.state.people.count == 1 }
        let w = AddRetirementPersonModel(app: app)
        w.act(RetirementWizardActionNext.shared)
        XCTAssertEqual((w.view.content as? RetirementWizardContentWho)?.nameError, "Enter a name.")
        w.act(RetirementWizardActionNameText(text: "Sam"))
        w.act(RetirementWizardActionPickBirth(month: Kotlinx_datetimeYearMonth(year: 1985, month: 5)))
        w.act(RetirementWizardActionNext.shared)
        w.act(RetirementWizardActionPayChange(form: RetirementWizardAnswers.companion.DEFAULT_PAY.withSalary(text: "90000")))
        w.act(RetirementWizardActionNext.shared)
        w.act(RetirementWizardActionBalanceText(text: "50000"))
        for _ in 0..<3 { w.act(RetirementWizardActionNext.shared) }
        XCTAssertEqual(w.view.stepLabel, "Review")
        backend.failNext = AppErrorOffline.shared
        w.act(RetirementWizardActionNext.shared)
        try await waitUntil { self.app.toasts.message != nil }
        XCTAssertFalse(w.done)
        w.act(RetirementWizardActionNext.shared)
        w.act(RetirementWizardActionNext.shared)
        try await waitUntil { w.done }
        try await waitUntil { m.state.people.count == 2 }
        XCTAssertEqual(m.state.people.last?.person.value.card.name, "Sam")
    }
}
