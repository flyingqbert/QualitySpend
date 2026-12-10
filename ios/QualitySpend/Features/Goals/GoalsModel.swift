import SwiftUI
@preconcurrency import Shared

struct GoalEditorState {
    /// Nil for a new goal.
    let goalId: String?
    /// The goal's saved name (the sheet's subtitle), not what's being typed.
    let originalName: String?
    var form: GoalForm
    /// False when editing a goal whose bank was removed: it can be renamed before an account is picked.
    var accountRequired = true
    /// Eligible accounts, plus the goal's current one when it's no longer shown.
    var accounts: [GoalAccountOption] = []
    /// What the goal would do, as typed; nil while it isn't valid.
    var preview: GoalFormPreview?
}

/// "Pick a paycheck": repeating deposits into the goal's account.
struct PaycheckPickerState {
    var loading = true
    var error: String?
    var candidates: [PaycheckCandidate] = []
    /// The payer the form has, shown selected.
    var selected: String?

    var options: [PickOption<String>] {
        candidates.map { PickOption(id: $0.payer, key: $0.payer, name: $0.name, selected: $0.payer == selected, subtitle: $0.subtitle()) }
    }
}

/// Add money / Take money out.
struct GoalMoneyState {
    let goalId: String
    let goalName: String
    let takeOut: Bool
    /// "$1,700": the most that can come out; "1700" is what "Take out all" fills in.
    let savedText: String
    let savedPlain: String
    var amountText = ""
    var note = ""
    var error: String?
    var saving = false

    /// "$50" once the amount parses and nothing's wrong, for the button ("Add $50").
    var amountLabel: String? { error == nil ? GoalFormDisplayKt.positiveAmountText(text: amountText) : nil }
}

/// `paidPurchases`: purchases paid from this goal, which count in budgets again once it's deleted.
struct ConfirmDeleteGoal {
    let goalId: String
    let name: String
    let paidPurchases: Int

    var message: String {
        switch paidPurchases {
        case 0: "Its history goes too. Nothing moves at the bank."
        case 1: "Its history goes too, and 1 purchase paid from it will count in your budget again. Nothing moves at the bank."
        default: "Its history goes too, and \(paidPurchases) purchases paid from it will count in your budget again. Nothing moves at the bank."
        }
    }
}

/// The one goal sheet on screen: a sheet opened from another swaps the content and comes back when it closes.
enum GoalSheet {
    case detail(GoalDetailState)
    case editor(GoalEditorState)
    case paycheck(PaycheckPickerState)
    case money(GoalMoneyState)
    case entry(HistoryRow, goalName: String)
    case completed([GoalRow])
}

/// Budgets › Saving and the goal sheets (Android `GoalsUiState`).
struct GoalsUiState {
    /// Active and reached goals.
    var rows: [GoalRow] = []
    var completed: [GoalRow] = []
    var loaded = false
    var error: String?
    var sheet: GoalSheet?
    var confirmDelete: ConfirmDeleteGoal?
    /// Bumped when a goal reaches its target while the screen is up (success haptic).
    var reachedCount = 0
}

/// Savings goals (Android `GoalsViewModel`): Budgets › Saving, and the same sheets from Overview's Saving card. Money is
/// set aside on paper; scheduled amounts come from the server.
@MainActor @Observable
final class GoalsModel {
    private(set) var state = GoalsUiState()

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let plaid: PlaidLinkController
    /// Budgets loads goals at once; Overview's card comes with `/v1/overview`, so they load when a goal's sheet opens.
    private let loadOnStart: Bool

    private var goals: [SavingsGoal]?
    private var goalsError: String?
    /// Nil while not loaded: no goal is called paused on a guess.
    private var connections: [Connection]?
    private var entries: Loadable<NSArray>?
    private var paging: EntriesPaging?
    private var reached: Set<String>?
    private var ledgerTask: Task<Void, Never>?

    private var detailGoalId: String?
    private var showAllHistory = false
    private var editor: GoalEditorState?
    private var picker: PaycheckPickerState?
    private var entryId: String?
    private var money: GoalMoneyState?
    private var showCompleted = false
    /// The goal sheet was opened from Completed goals: closing it goes back there.
    private var fromCompleted = false
    private var confirmDelete: ConfirmDeleteGoal?

    init(app: AppContainer, loadOnStart: Bool = true) {
        repos = app.repos
        toasts = app.toasts
        plaid = app.plaid
        self.loadOnStart = loadOnStart
        goals = repos.goals.goals.value.value as? [SavingsGoal]
        connections = repos.connections.connections.value.value as? [Connection]
        remap()
    }

    func run() async {
        if loadOnStart { load() }
        async let g: Void = repos.goals.goals.observe { [weak self] in
            self?.goals = $0.value as? [SavingsGoal]
            self?.goalsError = $0.error?.readMessage
            self?.remap()
        }
        async let c: Void = repos.connections.connections.observe { [weak self] in
            self?.connections = $0.value as? [Connection]
            self?.pickOnlyAccount()
            self?.remap()
        }
        _ = await (g, c)
    }

    private func load() {
        Task { [repos] in _ = try? await repos.goals.refresh() }
        if connections == nil { Task { [repos] in _ = try? await repos.connections.refresh() } }
    }

    /// A new goal with no account picked (there was none) takes the account as soon as it's the only one.
    private func pickOnlyAccount() {
        guard var e = editor, e.goalId == nil, e.form.accountId == nil, let only = onlyAccount else { return }
        e.form.setAccount(only)
        editor = e
    }

    private var onlyAccount: String? {
        let options = GoalFormDisplayKt.goalAccountOptions(connections: connections ?? [])
        return options.count == 1 ? options[0].id : nil
    }

    private func remap() {
        let today = repos.clock.today()
        let accounts = connections.map { $0.flatMap(\.accounts) }
        var s = GoalsUiState()
        s.rows = GoalsRowsKt.activeGoalRows(goals: goals ?? [], today: today, accounts: accounts)
        s.completed = GoalsRowsKt.completedGoalRows(goals: goals ?? [], today: today, accounts: accounts)
        s.loaded = goals != nil
        s.error = goals == nil ? goalsError : nil
        s.confirmDelete = confirmDelete
        s.sheet = sheet(today: today, accounts: accounts, completed: s.completed)
        s.reachedCount = state.reachedCount
        if s.loaded {
            let now = Set(s.rows.filter(\.model.done).map(\.id))
            // The first loaded list is the baseline, so opening a screen with reached goals stays quiet.
            if let reached, !now.subtracting(reached).isEmpty { s.reachedCount += 1 }
            reached = now
        }
        state = s
    }

    private func sheet(today: Kotlinx_datetimeLocalDate, accounts: [Account]?, completed: [GoalRow]) -> GoalSheet? {
        if var e = editor {
            if var p = picker {
                p.selected = e.form.paycheck?.payer
                return .paycheck(p)
            }
            let existing = e.goalId.flatMap(goal)
            e.accounts = GoalFormDisplayKt.editorAccountOptions(connections: connections ?? [], currentId: existing?.accountId)
            e.preview = e.form.input.preview(today: today, existing: existing, accountRequired: e.accountRequired)
            return .editor(e)
        }
        if let money { return .money(money) }
        if let g = detailGoalId.flatMap(goal) {
            if let id = entryId, let e = ledger.first(where: { $0.id == id }) { return .entry(e.historyRow(today: today), goalName: g.name) }
            return .detail(g.detailState(
                today: today, accounts: accounts, entries: entries ?? Loadable(value: nil, loading: false, error: nil),
                showAllHistory: showAllHistory, paging: paging ?? EntriesPaging(hasMore: false, loadingMore: false, error: nil)
            ))
        }
        return showCompleted ? .completed(completed) : nil
    }

    private func goal(_ id: String) -> SavingsGoal? { goals?.first { $0.id == id } }
    private var ledger: [SavingsEntry] { (entries?.value as? [SavingsEntry]) ?? [] }

    private func update(_ change: () -> Void) {
        change()
        remap()
    }

    // MARK: The list

    func retry() { load() }
    func openCompleted() { update { showCompleted = true; detailGoalId = nil } }

    func newGoal() { update { detailGoalId = nil; editor = GoalEditorState(goalId: nil, originalName: nil, form: GoalForm(accountId: onlyAccount)) } }

    func open(_ id: String) {
        update {
            fromCompleted = showCompleted
            showCompleted = false
            showAllHistory = false
            detailGoalId = id
            entries = nil
            paging = nil
        }
        // Opened from Overview's Saving card: the sheet needs the full goal list (and accounts) first.
        if !loadOnStart, goals == nil { load() }
        ledgerTask?.cancel()
        let entriesFlow = repos.goals.entries(goalId: id)
        let pagingFlow = repos.goals.entriesPaging(goalId: id)
        ledgerTask = Task { [weak self] in
            async let e: Void = entriesFlow.observe { [weak self] v in self?.update { self?.entries = v } }
            async let p: Void = pagingFlow.observe { [weak self] v in self?.update { self?.paging = v } }
            _ = await (e, p)
        }
        reloadHistory()
    }

    // MARK: Closing

    /// Close (✕): back to the sheet it was opened from, or away.
    func closeSheet() {
        update {
            if picker != nil { closePicker() }
            else if editor != nil { editor = nil }
            else if money != nil { money = nil }
            else if entryId != nil { entryId = nil }
            else if detailGoalId != nil {
                detailGoalId = nil
                ledgerTask?.cancel()
                showCompleted = fromCompleted
                fromCompleted = false
            } else { showCompleted = false }
        }
    }

    /// Swiped down: the whole stack goes (a sheet can't slide away and come back).
    func dismissAll() {
        update {
            picker = nil
            editor = nil
            money = nil
            entryId = nil
            detailGoalId = nil
            showCompleted = false
            fromCompleted = false
            ledgerTask?.cancel()
        }
    }

    // MARK: The goal sheet

    func reloadHistory() { if let id = detailGoalId { Task { [repos] in _ = try? await repos.goals.refreshEntries(goalId: id) } } }
    func showAll() { update { showAllHistory = true } }
    func loadMoreHistory() { if let id = detailGoalId { Task { [repos] in _ = try? await repos.goals.loadMoreEntries(goalId: id) } } }
    func openEntry(_ id: String) { update { entryId = id } }

    func markComplete() { setStatus(.completed) }
    func reopen() { setStatus(.active) }

    private func setStatus(_ status: GoalStatus) {
        guard let id = detailGoalId, let name = goal(id)?.name else { return }
        if status == .completed { dismissAll() }
        write({ [repos] in try await repos.goals.setStatus(id: id, status: status) }) { [weak self] _ in
            guard let self else { return }
            if status == .completed {
                toasts.show("\(name) marked complete.") { self.write { [repos = self.repos] in try await repos.goals.setStatus(id: id, status: .active) } }
            } else {
                toasts.show("\(name) reopened.")
            }
        }
    }

    /// "Pause saving" / "Resume saving" (resuming saves again from today).
    func togglePause() {
        guard let id = detailGoalId, let g = goal(id) else { return }
        let pause = !g.savingPaused
        write({ [repos] in try await repos.goals.setSavingPaused(id: id, paused: pause) }) { [weak self] _ in
            guard let self else { return }
            toasts.show(pause ? "\(g.name) paused" : "Saving resumed for \(g.name)") {
                self.write { [repos = self.repos] in try await repos.goals.setSavingPaused(id: id, paused: !pause) }
            }
        }
    }

    func removeEntry() {
        guard let goalId = detailGoalId, let name = goal(goalId)?.name, let id = entryId, let entry = ledger.first(where: { $0.id == id }) else { return }
        update { entryId = nil }
        write({ [repos] in try await repos.goals.removeEntry(goalId: goalId, entryId: id) }) { [weak self] _ in
            guard let self else { return }
            toasts.show("Removed from \(name).") { self.write { [repos = self.repos] in try await repos.goals.restoreEntry(goalId: goalId, entry: entry) } }
        }
    }

    // MARK: Add money / Take money out

    func openMoney(takeOut: Bool) {
        guard let g = detailGoalId.flatMap(goal) else { return }
        update {
            money = GoalMoneyState(
                goalId: g.id, goalName: g.name, takeOut: takeOut, savedText: Formatters.shared.moneyShort(cents: g.saved),
                savedPlain: GoalFormDisplayKt.plainShort(g.saved)
            )
        }
    }

    func editMoney(amount: String) { update { money?.amountText = amount; money?.error = nil } }
    func editMoney(note: String) { update { money?.note = note } }
    func takeOutAll() { if let all = money?.savedPlain { editMoney(amount: all) } }

    func saveMoney() {
        guard let m = money, !m.saving else { return }
        let problem = GoalsRowsKt.goalMoneyProblem(text: m.amountText, takeOut: m.takeOut, goal: goal(m.goalId))
        guard problem == nil, let cents = GoalsRowsKt.moneyInputCents(text: m.amountText)?.int64Value else {
            update {
                money?.error = switch problem {
                case .tooLarge: GoalForm.tooLarge
                case .moreThanSaved: "You can take out up to \(goal(m.goalId).map { Formatters.shared.moneyShort(cents: $0.saved) } ?? m.savedText)."
                default: "Enter an amount like 50."
                }
            }
            return
        }
        // The goal updates at once (optimistic); the sheet stays until the server answers, so a failure keeps what was typed.
        update { money?.saving = true }
        write({ [repos] in
            m.takeOut ? try await repos.goals.takeOut(goalId: m.goalId, amount: cents, note: m.note)
                : try await repos.goals.addMoney(goalId: m.goalId, amount: cents, note: m.note)
        }, done: { [weak self] value in
            guard let self else { return }
            update { self.money = nil }
            let amount = Formatters.shared.moneyShort(cents: cents)
            let undo: (() -> Void)? = (value as? SavingsEntry).map { entry in
                { self.write { [repos = self.repos] in try await repos.goals.removeEntry(goalId: m.goalId, entryId: entry.id) } }
            }
            toasts.show(m.takeOut ? "Took \(amount) out of \(m.goalName)." : "Added \(amount) to \(m.goalName).", undo: undo)
        }, failed: { [weak self] in self?.update { self?.money?.saving = false } })
    }

    // MARK: New / Edit goal

    func edit() {
        guard let g = detailGoalId.flatMap(goal) else { return }
        update { editor = GoalEditorState(goalId: g.id, originalName: g.name, form: GoalForm(g), accountRequired: g.accountId != nil) }
    }

    func setForm(_ form: GoalForm) { update { editor?.form = form } }

    /// Switching to paychecks with none picked goes straight to the list.
    func setSchedule(_ schedule: GoalSchedule) {
        update {
            editor?.form.schedule = schedule
            editor?.form.errors[.paycheck] = nil
            editor?.form.errors[.day] = nil
        }
        if schedule == .paycheck, editor?.form.paycheck == nil { openPaycheckPicker() }
    }

    func linkAccount() { plaid.link() }

    /// Loads the account's repeating deposits (an account has to be picked first).
    func openPaycheckPicker() {
        guard editor != nil else { return }
        guard let accountId = editor?.form.accountId else {
            update { editor?.form.errors[.account] = "Pick an account first." }
            return
        }
        update { picker = PaycheckPickerState() }
        Task { [repos] in
            let r = try? await repos.goals.paycheckCandidates(accountId: accountId)
            // Closed, or the account changed while loading: drop the answer.
            guard self.picker != nil, self.editor?.form.accountId == accountId else { return }
            self.update {
                if let r, case .ok(let ok) = onEnum(of: r) {
                    self.picker = PaycheckPickerState(loading: false, candidates: (ok.value as? [PaycheckCandidate]) ?? [])
                } else {
                    self.picker = PaycheckPickerState(loading: false, error: Self.error(r).readMessage)
                }
            }
        }
    }

    func pickPaycheck(_ payer: String) {
        guard let c = picker?.candidates.first(where: { $0.payer == payer }) else { return }
        update {
            let every = GoalInput.shared.paycheckEvery(text: editor?.form.everyText ?? "1")?.int32Value ?? 1
            editor?.form.schedule = .paycheck
            editor?.form.paycheck = c.schedule(every: every)
            editor?.form.errors[.paycheck] = nil
            picker = nil
        }
    }

    /// Closed without a payer: back to a day of the month, so the form isn't left on a schedule it can't save.
    private func closePicker() {
        picker = nil
        if editor?.form.schedule == .paycheck, editor?.form.paycheck == nil { editor?.form.schedule = .dayOfMonth }
    }

    func saveGoal() {
        guard var e = editor, !e.form.saving else { return }
        guard let draft = e.form.validate(accountRequired: e.accountRequired) else {
            update { editor = e }
            return
        }
        e.form.saving = true
        update { editor = e }
        Task { [repos] in
            let r = if let id = e.goalId { try? await repos.goals.update(id: id, draft: draft) } else { try? await repos.goals.create(draft: draft) }
            if let r, case .ok = onEnum(of: r) {
                self.update { self.editor = nil }
                self.toasts.show(e.goalId == nil ? "\(draft.name) added to Saving." : "\(draft.name) saved.")
            } else {
                var toast: String?
                self.update { toast = self.editor?.form.failed(Self.error(r)) }
                if let toast { self.toasts.show(toast) }
            }
        }
    }

    // MARK: Delete

    func askDelete() {
        guard let e = editor, let id = e.goalId else { return }
        // From the goal's history (loaded when its sheet opened): purchases that count in budgets again.
        let paid = ledger.count { $0.kind == .paid }
        update { confirmDelete = ConfirmDeleteGoal(goalId: id, name: e.originalName ?? "", paidPurchases: paid) }
    }

    func dismissDelete() { update { confirmDelete = nil } }

    func confirmDeletion() {
        guard let c = confirmDelete else { return }
        update { confirmDelete = nil }
        dismissAll()
        write({ [repos] in try await repos.goals.delete(id: c.goalId) }) { [weak self] _ in self?.toasts.show("\(c.name) deleted.") }
    }

    // MARK: Writes

    /// Runs a save; a failure shows its message (the repository has already rolled back).
    private func write(
        _ call: @escaping @MainActor () async throws -> ApiResult, done: @escaping (Any?) -> Void = { _ in }, failed: @escaping () -> Void = {}
    ) {
        Task {
            let r = try? await call()
            if let r, case .ok(let ok) = onEnum(of: r) {
                done(ok.value)
            } else {
                failed()
                toasts.show(Self.error(r).writeMessage)
            }
        }
    }

    private static func error(_ r: ApiResult?) -> AppError {
        if let r, case .err(let e) = onEnum(of: r) { e.error } else { AppErrorOffline.shared }
    }
}
