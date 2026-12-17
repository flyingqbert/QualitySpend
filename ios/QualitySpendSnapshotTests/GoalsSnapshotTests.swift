import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I6: Budgets › Saving, the goal sheets, Overview's Saving card and "Pay from savings", on the sample goals.
@MainActor
final class GoalsSnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?
    private var app: AppContainer!

    override func setUp() async throws {
        app = AppContainer.fake(backend: FakeBackend(data: FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)))
    }

    override func tearDown() async throws { run?.cancel() }

    private func wait(_ done: () -> Bool) async throws {
        let end = Date().addingTimeInterval(3)
        while !done() {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
    }

    private func goals() async throws -> GoalsModel {
        let m = GoalsModel(app: app)
        run = Task { await m.run() }
        try await wait { m.state.loaded && m.state.rows.first?.model.status != "Paused: pick an account" }
        return m
    }

    private func openDetail(_ m: GoalsModel, _ name: String) async throws -> GoalDetailState {
        m.open(try XCTUnwrap(m.state.rows.first { $0.model.categoryName == name }).id)
        try await wait { if case .detail(let d) = m.state.sheet { !d.historyLoading } else { false } }
        guard case .detail(let d) = m.state.sheet else { throw XCTSkip("no detail") }
        return d
    }

    func testSaving() async throws {
        let m = try await goals()
        var s = BudgetsUiState()
        s.view = .saving
        s.loading = false
        snap(BudgetsContentView(state: s, actions: .init(), saving: AnyView(SavingSection(state: m.state))).environment(app), named: "saving", fullScreen: false)
    }

    func testGoalDetail() async throws {
        let d = try await openDetail(try await goals(), "Couch")
        snap(GoalDetailSheet(detail: d), named: "goal_detail", fullScreen: false)
    }

    func testGoalReached() async throws {
        let d = try await openDetail(try await goals(), "Summer trip")
        snap(GoalDetailSheet(detail: d), named: "goal_reached", fullScreen: false)
    }

    func testGoalEditor() async throws {
        let m = try await goals()
        m.newGoal()
        guard case .editor(var e) = m.state.sheet else { return XCTFail("no editor") }
        e.form.name = "Bike"
        e.form.goalText = "1200"
        e.form.amountText = "100"
        e.form.setAccount(e.accounts[0].id)
        e.form.increaseOn = true
        e.form.increaseText = "5"
        m.setForm(e.form)
        guard case .editor(let e2) = m.state.sheet else { return XCTFail("no editor") }
        snap(GoalEditorSheet(editor: e2), named: "goal_new", fullScreen: false)
    }

    func testGoalEditorErrors() async throws {
        let m = try await goals()
        m.newGoal()
        guard case .editor(var e) = m.state.sheet else { return XCTFail("no editor") }
        e.form.dayText = "40"
        e.form.increaseOn = true
        m.setForm(e.form)
        m.saveGoal()
        guard case .editor(let e2) = m.state.sheet else { return XCTFail("no editor") }
        snap(GoalEditorSheet(editor: e2), named: "goal_errors", fullScreen: false, looks: [.light, .largeFont])
    }

    func testPaycheckSchedule() async throws {
        let m = try await goals()
        m.newGoal()
        guard case .editor(var e) = m.state.sheet else { return XCTFail("no editor") }
        e.form.setAccount(e.accounts[0].id)
        e.form.name = "Bike"
        e.form.goalText = "1200"
        e.form.amountText = "100"
        m.setForm(e.form)
        m.setSchedule(.paycheck)
        try await wait { if case .paycheck(let p) = m.state.sheet { !p.loading } else { false } }
        guard case .paycheck(let p) = m.state.sheet, let payer = p.candidates.first else { return XCTFail("no paychecks") }
        snap(PaycheckPickerSheet(picker: p), named: "paycheck_picker", fullScreen: false)
        m.pickPaycheck(payer.payer)
        guard case .editor(let e2) = m.state.sheet else { return XCTFail("no editor") }
        snap(GoalEditorSheet(editor: e2), named: "goal_paycheck", fullScreen: false, looks: [.light, .largeFont])
    }

    func testNoAccounts() {
        snap(GoalEditorSheet(editor: GoalEditorState(goalId: nil, originalName: nil, form: GoalForm())), named: "goal_no_accounts", fullScreen: false)
    }

    func testMoneySheets() {
        var add = GoalMoneyState(goalId: "g", goalName: "Couch", takeOut: false, savedText: "$1,700", savedPlain: "1700")
        add.amountText = "50"
        snap(GoalMoneySheet(money: add), named: "goal_add_money", fullScreen: false)
        var out = GoalMoneyState(goalId: "g", goalName: "Couch", takeOut: true, savedText: "$1,700", savedPlain: "1700")
        out.amountText = "1800"
        out.error = "You can take out up to $1,700."
        snap(GoalMoneySheet(money: out), named: "goal_take_out", fullScreen: false, looks: [.light, .largeFont])
    }

    func testEntry() async throws {
        let d = try await openDetail(try await goals(), "Couch")
        snap(GoalEntrySheet(row: d.history[0], goalName: "Couch"), named: "goal_entry", fullScreen: false)
    }

    func testOverviewSavingCard() async throws {
        let m = try await goals()
        snap(
            SavingCard(rows: m.state.rows, total: "$3,900 saved of $7,200", onOpenSaving: {}, onOpenGoal: { _ in }).padding(16),
            named: "saving_card", fullScreen: false
        )
    }

    func testPayFromSavings() async throws {
        _ = try await goals()
        let t = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first { $0.canPayFromSavings })
        let d = TransactionDetailModel(app: app, id: t.id)
        let r = Task { await d.run() }
        defer { r.cancel() }
        try await wait { !d.state.goalOptions.isEmpty }
        snap(TransactionDetailContent(state: d.state, onBack: {}), named: "detail_pay_row", fullScreen: false, looks: [.light, .largeFont])
        snap(GoalPickerSheet(options: d.state.goalOptions, onPick: { _ in }, onClose: {}), named: "pay_from_goal", fullScreen: false)
        var paid = d.state
        paid.paidFrom = ("Paid from Couch", "Couch", "$212.63", "Paid from Couch, $212.63 from savings, left out of budgets", false)
        snap(TransactionDetailContent(state: paid, onBack: {}), named: "detail_paid", fullScreen: false)
        snap(
            MoneyLeftSheet(text: MoneyLeftDisplay(title: "$150 left in Couch", keepText: "Keep $150 in Couch", takeOutText: "Take $150 out", stillInText: ""), onChoose: { _ in }),
            named: "money_left", fullScreen: false
        )
    }
}
