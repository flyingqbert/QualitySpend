import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I6: savings goals and "Paid from savings" against FakeBackend (Couch saving, Summer trip reached).
@MainActor
final class GoalsTests: XCTestCase {
    private var backend: FakeBackend!
    private var app: AppContainer!
    private var runs: [Task<Void, Never>] = []

    override func setUp() async throws {
        backend = FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios))
        app = AppContainer.fake(backend: backend)
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    private func goals(loadOnStart: Bool = true) async throws -> GoalsModel {
        let m = GoalsModel(app: app, loadOnStart: loadOnStart)
        runs.append(Task { await m.run() })
        if loadOnStart { try await waitUntil { m.state.loaded } }
        return m
    }

    private func detail(_ m: GoalsModel) -> GoalDetailState? { if case .detail(let d) = m.state.sheet { d } else { nil } }
    private func editor(_ m: GoalsModel) -> GoalEditorState? { if case .editor(let e) = m.state.sheet { e } else { nil } }
    private func money(_ m: GoalsModel) -> GoalMoneyState? { if case .money(let s) = m.state.sheet { s } else { nil } }
    private func picker(_ m: GoalsModel) -> PaycheckPickerState? { if case .paycheck(let p) = m.state.sheet { p } else { nil } }
    private func row(_ m: GoalsModel, _ name: String) -> GoalRow? { m.state.rows.first { $0.model.categoryName == name } }

    private func openCouch(_ m: GoalsModel) async throws {
        m.open(try XCTUnwrap(row(m, "Couch")).id)
        try await waitUntil { self.detail(m)?.history.isEmpty == false }
    }

    func testMapsTheSavingRows() async throws {
        let m = try await goals()
        XCTAssertEqual(m.state.rows.map(\.model.categoryName), ["Couch", "Summer trip"])
        XCTAssertEqual(row(m, "Couch")?.model.spent, "$1,700")
        XCTAssertEqual(row(m, "Couch")?.model.status, "$200 on the 1st")
        XCTAssertEqual(row(m, "Summer trip")?.model.done, true)
    }

    func testNewGoalValidatesThenCreates() async throws {
        let m = try await goals()
        m.newGoal()
        m.saveGoal()
        XCTAssertEqual(editor(m)?.form.errors[.name], "Give the goal a name.")
        XCTAssertEqual(editor(m)?.form.errors[.goal], "Enter the goal amount.")
        var f = try XCTUnwrap(editor(m)?.form)
        f.name = "Bike"
        f.goalText = "1200"
        f.amountText = "100"
        f.setAccount(try XCTUnwrap(editor(m)?.accounts.first).id)
        m.setForm(f)
        XCTAssertNotNil(editor(m)?.preview?.nextText)
        m.saveGoal()
        try await waitUntil { m.state.sheet == nil && self.row(m, "Bike") != nil }
        XCTAssertEqual(app.toasts.message, "Bike added to Saving.")
    }

    func testADuplicateNameStaysUnderName() async throws {
        let m = try await goals()
        m.newGoal()
        var f = try XCTUnwrap(editor(m)?.form)
        f.name = "Couch"
        f.goalText = "100"
        f.autoSave = false
        f.setAccount(try XCTUnwrap(editor(m)?.accounts.first).id)
        m.setForm(f)
        m.saveGoal()
        try await waitUntil { self.editor(m)?.form.errors[.name] != nil }
        XCTAssertEqual(editor(m)?.form.saving, false)
    }

    func testAddMoneyUpdatesTheGoalAndUndoes() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.openMoney(takeOut: false)
        m.saveMoney()
        XCTAssertEqual(money(m)?.error, "Enter an amount like 50.")
        m.editMoney(amount: "50")
        XCTAssertEqual(money(m)?.amountLabel, "$50")
        m.saveMoney()
        try await waitUntil { self.detail(m)?.savedText == "$1,750" }
        XCTAssertEqual(app.toasts.message, "Added $50 to Couch.")
        app.toasts.action?.run()
        try await waitUntil { self.detail(m)?.savedText == "$1,700" }
    }

    func testTakingOutTooMuchIsBlocked() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.openMoney(takeOut: true)
        m.editMoney(amount: "1701")
        m.saveMoney()
        XCTAssertEqual(money(m)?.error, "You can take out up to $1,700.")
        m.takeOutAll()
        XCTAssertEqual(money(m)?.amountText, "1700")
        XCTAssertNil(money(m)?.error)
    }

    func testAFailedAddKeepsWhatWasTyped() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.openMoney(takeOut: false)
        m.editMoney(amount: "50")
        backend.failNext = AppErrorOffline.shared
        m.saveMoney()
        try await waitUntil { self.money(m)?.saving == false }
        XCTAssertEqual(money(m)?.amountText, "50")
        XCTAssertEqual(app.toasts.message, AppErrorOffline.shared.writeMessage)
    }

    func testRemoveAnEntryThenUndo() async throws {
        let m = try await goals()
        try await openCouch(m)
        let before = try XCTUnwrap(detail(m))
        m.openEntry(before.history[0].id)
        guard case .entry = m.state.sheet else { return XCTFail("no entry sheet") }
        m.removeEntry()
        try await waitUntil { self.detail(m).map { $0.savedText != before.savedText } ?? false }
        try await waitUntil { self.app.toasts.action != nil }
        app.toasts.action?.run()
        try await waitUntil { self.detail(m)?.savedText == before.savedText }
    }

    func testPauseAndResume() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.togglePause()
        try await waitUntil { self.detail(m)?.savingPaused == true }
        m.togglePause()
        try await waitUntil { self.detail(m)?.savingPaused == false }
    }

    func testMarkCompleteMovesItToCompletedAndReopens() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.markComplete()
        try await waitUntil { m.state.completed.count == 1 }
        XCTAssertNil(m.state.sheet)
        m.openCompleted()
        m.open(m.state.completed[0].id)
        XCTAssertEqual(detail(m)?.completed, true)
        // Closing goes back to Completed goals.
        m.closeSheet()
        guard case .completed = m.state.sheet else { return XCTFail("not back on Completed goals") }
        m.open(m.state.completed[0].id)
        m.reopen()
        try await waitUntil { self.row(m, "Couch") != nil }
    }

    func testDeleteAsksFirst() async throws {
        let m = try await goals()
        try await openCouch(m)
        m.edit()
        m.askDelete()
        XCTAssertEqual(m.state.confirmDelete?.name, "Couch")
        m.confirmDeletion()
        try await waitUntil { self.row(m, "Couch") == nil }
        XCTAssertNil(m.state.sheet)
    }

    func testPaychecksOpenThePickerAndClosingItGoesBackToADay() async throws {
        let m = try await goals()
        m.newGoal()
        XCTAssertNotNil(editor(m)?.form.accountId, "the only account is picked")
        m.setSchedule(.paycheck)
        try await waitUntil { self.picker(m)?.loading == false }
        m.closeSheet()
        XCTAssertEqual(editor(m)?.form.schedule, .dayOfMonth)
        m.setSchedule(.paycheck)
        try await waitUntil { self.picker(m)?.loading == false }
        let payer = try XCTUnwrap(picker(m)?.candidates.first)
        m.pickPaycheck(payer.payer)
        XCTAssertEqual(editor(m)?.form.paycheck?.payer, payer.payer)
    }

    func testOverviewLoadsGoalsOnlyWhenOneOpens() async throws {
        let m = try await goals(loadOnStart: false)
        m.open("goal_couch_missing")
        XCTAssertNil(m.state.sheet)
        m.dismissAll()
        XCTAssertNil(m.state.sheet)
    }

    // MARK: Paid from savings

    private func purchase() async throws -> TransactionDetailModel {
        _ = try await app.repos.goals.refresh()
        let t = try XCTUnwrap(backend.data.transactions.first { $0.canPayFromSavings && $0.paidFromGoal == nil && $0.merchant.contains("Costco") })
        let d = TransactionDetailModel(app: app, id: t.id)
        runs.append(Task { await d.run() })
        try await waitUntil { !d.state.goalOptions.isEmpty }
        return d
    }

    func testPayFromAGoalStillSavingKeepsTheRestAndUndoes() async throws {
        let d = try await purchase()
        let couch = try XCTUnwrap(d.state.goalOptions.first { $0.name == "Couch" })
        d.payFromGoal(couch.id)
        try await waitUntil { d.state.paidFrom?.pending == false }
        XCTAssertEqual(d.state.paidFrom?.title, "Paid from Couch")
        XCTAssertNil(d.moneyLeft)
        d.removePaidFrom()
        try await waitUntil { d.state.paidFrom == nil }
        try await waitUntil { self.app.toasts.message == "Back in your budget." }
    }

    func testPayFromAReachedGoalAsksAboutTheRest() async throws {
        let d = try await purchase()
        let trip = try XCTUnwrap(d.state.goalOptions.first { $0.name == "Summer trip" })
        d.payFromGoal(trip.id)
        try await waitUntil { d.moneyLeft != nil }
        d.keepOrRelease(release: true)
        XCTAssertNil(d.moneyLeft)
        try await waitUntil { self.app.repos.goals.goal(id: trip.id)?.status == .paid }
    }
}
