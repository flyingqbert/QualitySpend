import Foundation
@preconcurrency import Shared

struct LabelToggle: Equatable {
    let id: String
    let name: String
    let checked: Bool
}

/// The New category sheet's form (Android `CategoryForm`): name, and a monthly budget or "No budget (track only)".
/// From a transaction it starts as track only, so a name and one tap file it.
struct NewCategoryForm: Equatable {
    var name = ""
    var budgetText = ""
    var noBudget = true
    var nameError: String?
    var budgetError: String?
    var saving = false
    /// The active category the name duplicates: offered as "Use Groceries" where the sheet can (`onUseExisting`).
    var existing: (id: String, name: String)?

    static func == (a: Self, b: Self) -> Bool {
        a.name == b.name && a.budgetText == b.budgetText && a.noBudget == b.noBudget && a.nameError == b.nameError
            && a.budgetError == b.budgetError && a.saving == b.saving && a.existing?.id == b.existing?.id
    }

    /// Sets the field errors; returns what to create when the form is valid.
    mutating func validate() -> (name: String, budget: BudgetInput)? {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        nameError = trimmed.isEmpty ? "Enter a name" : nil
        let parsed: BudgetInput = noBudget ? BudgetInputNoBudget.shared : BudgetInputCompanion.shared.parse(text: budgetText)
        budgetError = parsed is BudgetInputInvalid ? "Enter an amount, like 250" : nil
        return nameError == nil && budgetError == nil ? (trimmed, parsed) : nil
    }

    /// After a failed save: an error about the name goes under it. Returns the message for a toast when it's another one.
    mutating func failed(_ error: AppError, all: [QsCategory]) -> String? {
        saving = false
        guard error is AppErrorDuplicateName || error is AppErrorValidation else { return error.writeMessage }
        nameError = error.writeMessage
        existing = error is AppErrorDuplicateName ? CategoriesRowsKt.activeNameClash(all, name: name, exceptId: nil).map { ($0.id, $0.name) } : nil
        return nil
    }
}

/// Everything the detail screen draws (Android `TransactionDetailUiState`).
struct TransactionDetailUiState {
    var id = ""
    var merchant = ""
    var amount = ""
    /// "Fri, Nov 27 · BCU Visa Signature ••4417"
    var meta = ""
    var pending = false
    var needsReview = false
    /// Inline: the suggested category plus the 5 most used (and the current one), so Labels stays on screen.
    var categoryOptions: [CategoryPickOption] = []
    /// Every category, for "More categories…".
    var allCategoryOptions: [CategoryPickOption] = []
    /// "Suggested from bank data" / "Set by a rule" / "Not categorized yet".
    var categorySource: String?
    /// "Dining out is over by $39.40 this month".
    var overBudgetNote: String?
    var labels: [LabelToggle] = []
    /// ("Household", "$38.20"); empty when not split.
    var splitLines: [(name: String, amount: String)] = []
    var note = ""
    /// "Paid from Couch" and its amount, when paid from a savings goal. `pending`: still saving, so it can't be removed yet.
    var paidFrom: (title: String, goalName: String, amount: String, accessibility: String, pending: Bool)?
    /// Goals that hold money ("Couch", "$1,700 saved"), while this purchase can be paid from one; empty hides the row.
    var goalOptions: [PickOption<String>] = []
    /// "Always categorize Chipotle as Dining out" (nil when split).
    var ruleText: String?
    var alwaysRule = false
    /// Items left in the queue after this one.
    var remainingAfter = 0
    var loading = true
    var error: String?

    var isSplit: Bool { !splitLines.isEmpty }
    var hasMoreCategories: Bool { allCategoryOptions.count > categoryOptions.count }
    var nextLine: String { remainingAfter > 0 ? "Next: \(remainingAfter) more to review" : "This is the last one to review" }

    /// Pure mapper (Android `transactionDetailUiState`).
    static func map(
        t: QsTransaction?,
        categories: [QsCategory],
        labels: [QsLabel],
        queueCount: Int,
        accounts: [Account],
        budget: BudgetMonth?,
        usage: [String: KotlinInt],
        goals: [SavingsGoal] = [],
        noteDraft: String?,
        alwaysRule: Bool,
        loadError: String?
    ) -> TransactionDetailUiState {
        var s = TransactionDetailUiState()
        s.loading = t == nil && loadError == nil
        s.error = t == nil ? loadError : nil
        s.alwaysRule = alwaysRule
        guard let t else { return s }
        let names = Dictionary(categories.map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
        let categoryName = t.categoryId.flatMap { names[$0] }
        let all = CategoryOptionsKt.categoryOptions(categories: categories, selectedId: t.categoryId, suggestedId: t.suggestedCategoryId, includeUncategorized: false)
        let inline = CategoryOptionsKt.inlineCategoryOptions(options: all, usage: usage, categories: categories)
        s.id = t.id
        s.merchant = t.merchant
        s.amount = Formatters.shared.money(cents: t.amount)
        let account = accounts.first { $0.id == t.accountId }?.displayName
        s.meta = [Formatters.shared.weekdayDate(d: t.date), account].compactMap { $0 }.joined(separator: " · ")
        s.pending = t.pending
        s.needsReview = t.needsReview
        s.categoryOptions = inline.map { CategoryPickOption($0) }
        s.allCategoryOptions = all.map { CategoryPickOption($0) }
        s.categorySource = switch t.categorySource {
        case .plaid: "Suggested from bank data"
        case .rule: "Set by a rule"
        case .none: "Not categorized yet"
        default: nil
        }
        s.overBudgetNote = budget?.lines.first { $0.categoryId == t.categoryId }?.overBudgetNote()
        s.labels = labels.map { LabelToggle(id: $0.id, name: $0.name, checked: t.labelIds.contains($0.id)) }
        s.splitLines = t.splits.map { (names[$0.categoryId] ?? QsCategory.companion.UNCATEGORIZED_NAME, Formatters.shared.money(cents: $0.amount)) }
        s.note = noteDraft ?? t.note ?? ""
        if let p = t.paidFromGoal {
            s.paidFrom = (p.text, p.goalName, p.amountText, p.accessibilityText, p.isPending)
        } else if t.canPayFromSavings {
            s.goalOptions = goals.filter(\.canPayFrom).map { PickOption(id: $0.id, key: $0.id, name: $0.name, subtitle: $0.pickerSubtitle(purchase: t.amount)) }
        }
        s.ruleText = t.isSplit ? nil : categoryName.map { "Always categorize \(t.merchant) as \($0)" } ?? "Always use the category I pick for \(t.merchant)"
        s.remainingAfter = t.needsReview ? max(queueCount - 1, 0) : 0
        return s
    }
}

/// QsTransaction detail / categorize (Android `TransactionDetailViewModel`). The review flow:
/// - tapping a category files it and stays (it is not marked reviewed);
/// - "Mark reviewed" keeps the current (picked or suggested) category, then auto-advances in place to the next
///   needs-review item, so Back still returns to where you came from;
/// - "Always categorize X as Y" rides along with either; every step is optimistic and offers Undo, which reopens it.
@MainActor @Observable
final class TransactionDetailModel {
    private(set) var state = TransactionDetailUiState()
    /// Nothing left to review: the screen pops.
    private(set) var finished = false
    var categoryPickerOpen = false
    var newCategory: NewCategoryForm?
    /// Non-nil = the New label sheet is open with this text.
    var newLabel: String?
    /// "Pay from a goal" is open.
    var goalPickerOpen = false
    /// Paid from a reached goal with money left: keep it, or take it out.
    private(set) var moneyLeft: (goalId: String, text: MoneyLeftDisplay)?

    private(set) var currentId: String
    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private var txn: QsTransaction?
    private var categoryList: [QsCategory] = []
    private var labelList: [QsLabel] = []
    private var accountList: [Account] = []
    private var goalList: [SavingsGoal] = []
    private var queueCount = 0
    private var budget: BudgetMonth?
    private var usage: [String: KotlinInt] = [:]
    private var noteDraft: String?
    private var alwaysRule = false
    private var loadError: String?
    private var txnTask: Task<Void, Never>?
    private var budgetTask: Task<Void, Never>?
    private var budgetMonth: Kotlinx_datetimeYearMonth?
    private var noteTask: Task<Void, Never>?

    init(app: AppContainer, id: String) {
        repos = app.repos
        toasts = app.toasts
        currentId = id
        categoryList = (repos.categories.categories.value.value as? [QsCategory]) ?? []
        labelList = (repos.labels.labels.value.value as? [QsLabel]) ?? []
        accountList = ((repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts)
        queueCount = Int(repos.transactions.reviewQueue.value.count)
        txn = repos.transactions.reviewQueue.value.items.first { $0.id == id }
        remap()
    }

    func run() async {
        observeCurrent()
        load()
        Task { [repos] in _ = try? await repos.categories.refresh() }
        Task { [repos] in _ = try? await repos.labels.refresh() }
        // Recent transactions rank the inline categories by how often they're used.
        let recent = repos.transactions.pager(filter: TransactionFilter(month: nil, from: nil, to: nil, categoryId: nil, accountId: nil, labelId: nil, needsReview: nil, pending: nil, search: nil, overviewOnly: false, pageSize: 100))
        Task { try? await recent.refresh() }
        async let u: Void = recent.state.observe { [weak self] in
            self?.usage = CategoryOptionsKt.categoryUsage(transactions: $0.items)
            self?.remap()
        }
        async let c: Void = repos.categories.categories.observe { [weak self] in self?.categoryList = ($0.value as? [QsCategory]) ?? []; self?.remap() }
        async let l: Void = repos.labels.labels.observe { [weak self] in self?.labelList = ($0.value as? [QsLabel]) ?? []; self?.remap() }
        async let a: Void = repos.connections.connections.observe { [weak self] in
            self?.accountList = (($0.value as? [Connection]) ?? []).flatMap(\.accounts)
            self?.remap()
        }
        async let q: Void = repos.transactions.reviewQueue.observe { [weak self] in self?.queueCount = Int($0.count); self?.remap() }
        // "Pay from savings" lists the goals; load them once if no other screen has.
        if repos.goals.goals.value.value == nil { Task { [repos] in _ = try? await repos.goals.refresh() } }
        async let g: Void = repos.goals.goals.observe { [weak self] in self?.goalList = ($0.value as? [SavingsGoal]) ?? []; self?.remap() }
        _ = await (u, c, l, a, q, g)
        txnTask?.cancel()
        budgetTask?.cancel()
        saveNote()
    }

    // MARK: Paid from savings: open purchase, tap the row, tap a goal

    func payFromGoal(_ goalId: String) {
        goalPickerOpen = false
        if let t = txn { pay(t.id, goalId: goalId, isUndo: false) }
    }

    /// Optimistic. A reached goal with money left asks Keep / Take out first; one still saving keeps it (an Undo never asks).
    private func pay(_ id: String, goalId: String, isUndo: Bool) {
        Task { [repos, toasts] in
            let r = try? await repos.goals.payFromGoal(transactionId: id, goalId: goalId)
            guard let r, case .ok(let ok) = onEnum(of: r), let p = ok.value as? GoalPayment else {
                toasts.show(Self.writeError(r))
                return
            }
            let left = p.moneyLeftDisplay()
            if p.asksKeepOrTakeOut, !isUndo {
                moneyLeft = (goalId, left)
            } else if p.moneyLeft {
                toasts.show("\(p.transaction.paidFromGoal?.text ?? ""). \(left.stillInText).", undo: { self.unpay(id, offerUndo: false) })
            } else {
                paidToast(p.transaction)
            }
        }
    }

    private func paidToast(_ t: QsTransaction) {
        toasts.show("\(t.paidFromGoal?.text ?? "Paid"). Left out of budgets.", undo: { self.unpay(t.id, offerUndo: false) })
    }

    /// "Keep $150 in Couch" closes the sheet; "Take $150 out" marks the goal paid (its money is no longer set aside).
    func keepOrRelease(release: Bool) {
        guard let left = moneyLeft else { return }
        moneyLeft = nil
        let t = txn
        guard release else {
            if let t { paidToast(t) }
            return
        }
        Task { [repos, toasts] in
            let r = try? await repos.goals.setStatus(id: left.goalId, status: .paid)
            if Self.isOk(r) { if let t { paidToast(t) } } else { toasts.show(Self.writeError(r)) }
        }
    }

    func removePaidFrom() { if let t = txn { unpay(t.id, offerUndo: true) } }

    /// Back in budgets (`offerUndo`: pay it from the same goal again).
    private func unpay(_ id: String, offerUndo: Bool) {
        let goalId = txn?.id == id ? txn?.paidFromGoal?.goalId : nil
        Task { [repos, toasts] in
            let r = try? await repos.goals.removePaidFromGoal(transactionId: id)
            guard Self.isOk(r) else {
                toasts.show(Self.writeError(r))
                return
            }
            if offerUndo, let goalId { toasts.show("Back in your budget.", undo: { self.pay(id, goalId: goalId, isUndo: true) }) }
        }
    }

    private static func writeError(_ r: ApiResult?) -> String {
        if let r, case .err(let e) = onEnum(of: r) { e.error.writeMessage } else { AppErrorOffline.shared.writeMessage }
    }

    // MARK: Categorize / review

    func pickCategory(_ categoryId: String?) {
        categoryPickerOpen = false
        newCategory = nil
        guard let t = txn else { return }
        saveNote()
        let rule = alwaysRule && categoryId != nil
        guard categoryId != t.categoryId else { return }
        // Files it and stays on this item; only Mark reviewed reviews it and advances the queue.
        Task { [repos] in
            guard let r = try? await repos.transactions.categorize(id: t.id, categoryId: categoryId, markReviewed: false) else { return }
            var ruleOk = false
            if rule, case .ok = onEnum(of: r), let categoryId {
                ruleOk = Self.isOk(try? await repos.rules.alwaysCategorize(merchant: t.merchant, categoryId: categoryId))
            }
            alwaysRule = false
            remap()
            switch onEnum(of: r) {
            case .err(let e): toasts.show(e.error.writeMessage)
            case .ok:
                let name = repos.categories.nameOf(id: categoryId)
                toasts.show("\(t.merchant) filed under \(name).\(ruleOk ? " Rule added." : "")", undo: { self.undo(t) })
            }
        }
    }

    /// On a needs-review item the box only rides along with the next pick or Mark reviewed. On a reviewed item with a
    /// category there's no next step, so ticking it saves the rule at once and clears again.
    func setAlwaysRule(_ on: Bool) {
        guard let t = txn else { return }
        guard on, !t.needsReview, let categoryId = t.categoryId, !t.isSplit else {
            alwaysRule = on
            remap()
            return
        }
        guard !alwaysRule else { return }
        alwaysRule = true
        remap()
        Task { [repos] in
            let r = try? await repos.rules.alwaysCategorize(merchant: t.merchant, categoryId: categoryId)
            alwaysRule = false
            remap()
            if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) } else if r != nil {
                toasts.show("Rule added: \(t.merchant) is always \(repos.categories.nameOf(id: categoryId)).")
            }
        }
    }

    func markReviewed() {
        guard let t = txn, t.needsReview else { return }
        saveNote()
        let rule = alwaysRule && t.categoryId != nil
        // With "Always", the rule files this merchant's other purchases: don't open one of those next.
        let next = repos.transactions.nextToReview(afterId: t.id) { KotlinBoolean(bool: rule && $0.filedByMerchantRule(merchant: t.merchant)) }
        if let next { advance(to: next.id) }
        Task { [repos] in
            guard let r = try? await repos.transactions.markReviewed(id: t.id, reviewed: true) else { return }
            var ok = false
            if case .ok = onEnum(of: r) { ok = true }
            if !ok { reopen(t.id) }
            var ruleOk = false
            if ok, rule, let categoryId = t.categoryId {
                ruleOk = Self.isOk(try? await repos.rules.alwaysCategorize(merchant: t.merchant, categoryId: categoryId))
            }
            switch onEnum(of: r) {
            case .err(let e): toasts.show(e.error.writeMessage)
            case .ok:
                let text = "\(t.merchant) marked reviewed.\(ruleOk ? " Rule added." : "")"
                if next == nil {
                    // The screen closes; Undo would reopen a screen that's gone, so it isn't offered.
                    finished = true
                    toasts.show(text)
                } else {
                    toasts.show(text, undo: { self.undo(t) })
                }
            }
        }
    }

    /// Puts it back exactly (category, source/suggestion, review flag) and reopens it.
    private func undo(_ previous: QsTransaction) {
        Task { [repos] in
            if let r = try? await repos.transactions.restore(previous: previous), case .err(let e) = onEnum(of: r) {
                toasts.show(e.error.writeMessage)
            }
            reopen(previous.id)
        }
    }

    private func advance(to id: String) {
        noteTask?.cancel()
        noteDraft = nil
        alwaysRule = false
        newCategory = nil
        newLabel = nil
        categoryPickerOpen = false
        currentId = id
        txn = nil
        observeCurrent()
    }

    private func reopen(_ id: String) {
        finished = false
        noteDraft = nil
        alwaysRule = false
        currentId = id
        observeCurrent()
    }

    // MARK: Labels

    func toggleLabel(_ id: String) {
        guard let t = txn else { return }
        let ids = t.labelIds.contains(id) ? t.labelIds.filter { $0 != id } : t.labelIds + [id]
        Task { [repos] in
            if let r = try? await repos.transactions.setLabels(id: t.id, labelIds: ids), case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    func saveNewLabel() {
        let name = (newLabel ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, let t = txn else { return }
        newLabel = nil
        Task { [repos] in
            guard let r = try? await repos.labels.create(name: name) else { return }
            switch onEnum(of: r) {
            case .err(let e): toasts.show(e.error.writeMessage)
            case .ok(let ok):
                guard let label = ok.value as? QsLabel else { return }
                let ids = t.labelIds.contains(label.id) ? t.labelIds : t.labelIds + [label.id]
                if let s = try? await repos.transactions.setLabels(id: t.id, labelIds: ids), case .err(let e) = onEnum(of: s) { toasts.show(e.error.writeMessage) }
            }
        }
    }

    // MARK: Note (saved 800 ms after typing stops, on Return, and before moving on)

    func noteChanged(_ text: String) {
        noteDraft = text
        remap()
        noteTask?.cancel()
        noteTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(800))
            guard !Task.isCancelled else { return }
            self?.saveNote()
        }
    }

    func saveNote() {
        guard let t = txn, let draft = noteDraft else { return }
        noteTask?.cancel()
        guard draft.trimmingCharacters(in: .whitespacesAndNewlines) != (t.note ?? "") else { return }
        Task { [repos] in
            if let r = try? await repos.transactions.setNote(id: t.id, note: draft), case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    // MARK: New category (sheet; no navigation)

    func openNewCategory() {
        categoryPickerOpen = false
        newCategory = NewCategoryForm()
    }

    func saveNewCategory() {
        guard var form = newCategory, !form.saving else { return }
        guard let input = form.validate() else {
            newCategory = form
            return
        }
        form.saving = true
        newCategory = form
        Task { [repos] in
            guard let r = try? await repos.categories.create(name: input.name, monthlyBudget: input.budget.moneyOrNull, rollover: false) else {
                newCategory?.saving = false
                return
            }
            switch onEnum(of: r) {
            case .err(let e):
                let all = (repos.categories.allCategories.value.value as? [QsCategory]) ?? []
                var failed = newCategory ?? form
                if let message = failed.failed(e.error, all: all) { toasts.show(message) }
                if newCategory != nil { newCategory = failed }
            case .ok(let ok):
                newCategory = nil
                if let c = ok.value as? QsCategory { pickCategory(c.id) }
            }
        }
    }

    func retry() { load() }

    // MARK: Plumbing

    private func load() {
        loadError = nil
        remap()
        let id = currentId
        Task { [repos] in
            guard let r = try? await repos.transactions.get(id: id) else { return }
            if case .err(let e) = onEnum(of: r), txn == nil, id == currentId {
                loadError = e.error.readMessage
                remap()
            }
        }
    }

    private func observeCurrent() {
        txnTask?.cancel()
        let id = currentId
        txnTask = Task { [weak self, repos] in
            for await value in repos.transactions.observe(id: id) {
                guard let self, !Task.isCancelled else { return }
                self.txn = value
                self.observeBudget(for: value)
                self.remap()
            }
        }
        remap()
    }

    private func observeBudget(for t: QsTransaction?) {
        guard let t else { return }
        let month = Kotlinx_datetimeYearMonth(year: t.date.year, month: Int32(t.date.month.ordinal + 1))
        guard budgetMonth?.isEqual(month) != true else { return }
        budgetMonth = month
        budgetTask?.cancel()
        let flow = repos.budgets.month(month: month)
        budgetTask = Task { [weak self] in
            await flow.observe { [weak self] in
                self?.budget = $0.value
                self?.remap()
            }
        }
    }

    private func remap() {
        state = TransactionDetailUiState.map(
            t: txn, categories: categoryList, labels: labelList, queueCount: queueCount, accounts: accountList,
            budget: budget, usage: usage, goals: goalList, noteDraft: noteDraft, alwaysRule: alwaysRule, loadError: loadError
        )
    }

    private static func isOk(_ r: ApiResult?) -> Bool {
        guard let r else { return false }
        if case .ok = onEnum(of: r) { return true }
        return false
    }
}
