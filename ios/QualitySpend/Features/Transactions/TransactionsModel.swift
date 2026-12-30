import SwiftUI
@preconcurrency import Shared

/// Which filter sheet is open.
enum FilterSheet: String, Identifiable {
    case category, account, date
    var id: String { rawValue }
}

/// What's open over the list while selecting several.
enum BulkSheet: Equatable {
    case category, labels
    case newCategory(NewCategoryForm = NewCategoryForm())
    case newLabel(text: String = "", saving: Bool = false)
}

/// Everything the selecting sheet draws. The sheet keeps the last one while it slides away (selecting has ended by then).
struct BulkSheetState: Identifiable {
    /// One sheet: its content swaps.
    let id = "bulk"
    let sheet: BulkSheet
    let view: SelectionView
    /// Set category's list: active categories in display order, none checked.
    let categories: [CategoryPickOption]
}

/// What the person has chosen (Android `TxnFilters`); `shared` turns it into the server filter.
struct TxnChoice: Equatable {
    var view: TxnView = .all
    var pending = false
    /// A category id or `QsCategory.companion.UNCATEGORIZED_ID`.
    var categoryId: String?
    var accountId: String?
    var search = ""
    /// A month, a year or a custom range; nil = any time.
    var dates: DateFilter?

    var shared: TxnFilters {
        TxnFilters(view: view, pending: pending, categoryId: categoryId, accountId: accountId, search: search, dates: dates)
    }
    var narrowed: Bool { shared.narrowed }

    static func == (a: TxnChoice, b: TxnChoice) -> Bool {
        a.view == b.view && a.pending == b.pending && a.categoryId == b.categoryId && a.accountId == b.accountId
            && a.search == b.search && ((a.dates as AnyObject?)?.isEqual(b.dates) ?? (b.dates == nil))
    }
}

/// The total bar under a dated list: purchases minus refunds over every match (not just loaded pages).
struct FilterTotal: Equatable {
    var amount: String?
    var count = 0
    var loading = false
    var failed = false
}

/// Everything the Transactions screen draws (Android `TransactionsUiState`).
struct TransactionsUiState {
    var filters = TxnChoice()
    var searchText = ""
    var reviewCount = 0
    var categoryFilterName: String?
    var accountFilterName: String?
    var dateFilterName: String?
    var yearOptions: [Int] = []
    var monthOptions: [Kotlinx_datetimeYearMonth] = []
    var today: Kotlinx_datetimeLocalDate?
    var groups: [TransactionDayRows] = []
    var loading = true
    var loadingMore = false
    var endReached = true
    var error: String?
    var staleError: String?
    var syncing = false
    var total: FilterTotal?
    var sheet: FilterSheet?
    /// "Any category" first (id nil), then categories, then Uncategorized.
    var categoryOptions: [CategoryPickOption] = []
    var accountOptions: [CategoryPickOption] = []
    /// Selecting several (design/multi-select/plan.md); nil = not. The screen draws `selecting`.
    var selection: TransactionSelection?
    /// How many the server says match, for "Select all 214 matching".
    var matching: MatchingCount?
    var selecting: SelectionView?
    var bulkSheet: BulkSheet?
    var bulkCategories: [CategoryPickOption] = []

    var openBulkSheet: BulkSheetState? {
        guard let bulkSheet, let selecting else { return nil }
        return BulkSheetState(sheet: bulkSheet, view: selecting, categories: bulkCategories)
    }
    /// Select shows only over rows.
    var canSelect: Bool { !loading && error == nil && !groups.isEmpty }
    var reviewing: Bool { filters.view == .needsReview }
    var isEmpty: Bool { !loading && error == nil && groups.isEmpty }

    /// Pure mapper (Android `transactionsUiState`): repository data plus the screen's own choices. `listFilters`: the filters
    /// `paged` is the list of (ticks belong to a list's own filters); nil = the chosen ones.
    static func map(
        paged: PagedState,
        categories: [QsCategory],
        labels: [QsLabel],
        accounts: [Account],
        reviewCount: Int,
        today: Kotlinx_datetimeLocalDate,
        local: TransactionsUiState,
        listFilters: TxnFilters? = nil
    ) -> TransactionsUiState {
        var s = local
        let f = local.filters
        let uncategorized = QsCategory.companion.UNCATEGORIZED_ID
        s.selecting = local.selection?.view(filters: listFilters ?? f.shared, paged: paged, matching: local.matching, labels: labels)
        s.bulkCategories = local.selection == nil ? [] : CategoryOptionsKt
            .categoryOptions(categories: categories, selectedId: nil, suggestedId: nil, includeUncategorized: false).map { CategoryPickOption($0) }
        s.reviewCount = reviewCount
        s.categoryFilterName = f.categoryId.map { id in
            id == uncategorized ? QsCategory.companion.UNCATEGORIZED_NAME : (categories.first { $0.id == id }?.name ?? QsCategory.companion.UNCATEGORIZED_NAME)
        }
        s.accountFilterName = f.accountId.flatMap { id in accounts.first { $0.id == id }?.displayName }
        s.dateFilterName = f.dates?.label
        s.yearOptions = DateFilterCompanion.shared.recentYears(today: today, count: 5).map { Int(truncating: $0) }
        s.monthOptions = DateFilterCompanion.shared.recentMonths(today: today, count: 24)
        s.today = today
        s.groups = TransactionRowsKt.transactionDayRows(items: paged.items, categories: categories, labels: labels, today: today)
        s.loading = !paged.loaded && paged.error == nil
        s.loadingMore = paged.loadingMore
        s.endReached = paged.endReached
        let hasRows = paged.loaded || !paged.items.isEmpty
        s.error = hasRows ? nil : paged.error?.readMessage
        s.staleError = hasRows ? paged.error?.readMessage : nil
        let options = CategoryOptionsKt.categoryOptions(categories: categories, selectedId: f.categoryId, suggestedId: nil, includeUncategorized: false)
        s.categoryOptions = [CategoryPickOption(id: nil, key: "any", name: "Any category", selected: f.categoryId == nil)]
            + options.map { CategoryPickOption($0) }
            + [CategoryPickOption(id: uncategorized, key: uncategorized, name: QsCategory.companion.UNCATEGORIZED_NAME, selected: f.categoryId == uncategorized)]
        // Hidden accounts ("Show in QualitySpend" off) have no transactions to filter to.
        s.accountOptions = [CategoryPickOption(id: nil, key: "any", name: "Any account", selected: f.accountId == nil)]
            + accounts.filter(\.shown).map { CategoryPickOption(id: $0.id, key: $0.id, name: $0.displayName, selected: $0.id == f.accountId) }
        return s
    }
}

/// Transactions (Android `TransactionsViewModel`): search, filter chips, a day-grouped paged list, swipe to mark
/// reviewed. One shared pager per filter; rows come from the shared cache, so a categorize anywhere shows here at once.
///
/// Selecting several (design/multi-select/plan.md): the rules are shared `TransactionSelection`; this holds the state, the
/// pager the ticks were made in, and runs the bulk change.
@MainActor @Observable
final class TransactionsModel {
    private(set) var state = TransactionsUiState()

    private let transactions: TransactionsRepository
    private let categories: CategoriesRepository
    private let labels: LabelsRepository
    private let connections: ConnectionsRepository
    private let clock: AppClock
    private let toasts: ToastCenter

    /// The list on screen: a pager and the filters it was made for.
    private struct Listing {
        let filters: TxnFilters
        let pager: TransactionPager
    }

    private var listing: Listing
    private var pager: TransactionPager { listing.pager }
    /// The list the ticks were made in. Kept while another filter shows, so going back finds it as deep as it was.
    private var held: Listing?
    /// Bulk changes being saved: a refused one's reload must go as deep as the list was.
    private var bulkSaves = 0
    /// The create running for the open New category / New label sheet; one whose sheet was closed isn't it any more.
    private var creating: UUID?
    private var paged = PagedState(items: [], loading: false, loadingMore: false, endReached: false, error: nil, loaded: false)
    private var categoryList: [QsCategory] = []
    private var labelList: [QsLabel] = []
    private var accountList: [Account] = []
    private var reviewCount = 0
    private var pagerTask: Task<Void, Never>?
    private var searchTask: Task<Void, Never>?
    private var totalTask: Task<Void, Never>?

    static let searchDebounce: Duration = .milliseconds(300)
    static let totalDebounce: Duration = .milliseconds(150)
    /// Longest wait for a refused bulk change's rows to be back in the list.
    static let rollback: Duration = .milliseconds(500)
    /// How long a bulk change's message, with its Undo, stays.
    static let undoSeconds: Double = 8

    init(app: AppContainer, needsReview: Bool = false) {
        let r = app.repos
        transactions = r.transactions
        categories = r.categories
        labels = r.labels
        connections = r.connections
        clock = r.clock
        toasts = app.toasts
        var local = TransactionsUiState()
        local.filters.view = needsReview ? .needsReview : .all
        state = local
        let filters = local.filters.shared
        listing = Listing(filters: filters, pager: r.transactions.pager(filter: filters.toFilter()))
        categoryList = (r.categories.categories.value.value as? [QsCategory]) ?? []
        labelList = (r.labels.labels.value.value as? [QsLabel]) ?? []
        accountList = ((r.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts)
        reviewCount = Int(r.transactions.reviewQueue.value.count)
        remap()
    }

    /// Run from the screen's `.task`: follows the shared data until the screen goes away.
    func run() async {
        startPager(refresh: true)
        Task { [transactions] in try? await transactions.refreshReviewQueue() }
        Task { [categories] in _ = try? await categories.refresh() }
        Task { [labels] in _ = try? await labels.refresh() }
        async let c: Void = categories.categories.observe { [weak self] in self?.categoryList = ($0.value as? [QsCategory]) ?? []; self?.remap() }
        async let l: Void = labels.labels.observe { [weak self] in self?.labelList = ($0.value as? [QsLabel]) ?? []; self?.remap() }
        async let a: Void = connections.connections.observe { [weak self] in
            self?.accountList = (($0.value as? [Connection]) ?? []).flatMap(\.accounts)
            self?.remap()
        }
        async let q: Void = transactions.reviewQueue.observe { [weak self] in self?.reviewCount = Int($0.count); self?.remap() }
        _ = await (c, l, a, q)
        pagerTask?.cancel()
        totalTask?.cancel()
        (asked, answered) = (nil, nil)
    }

    // MARK: Actions

    func search(_ text: String) {
        state.searchText = text
        searchTask?.cancel()
        searchTask = Task { [weak self] in
            if !text.isEmpty { try? await Task.sleep(for: Self.searchDebounce) }
            guard !Task.isCancelled else { return }
            self?.setFilters { $0.search = text }
        }
    }

    func setView(_ view: TxnView) { setFilters { $0.view = view } }
    func togglePending() { setFilters { $0.pending.toggle() } }
    func openSheet(_ sheet: FilterSheet) { state.sheet = sheet }
    func closeSheet() { state.sheet = nil }

    func pickCategory(_ id: String?) {
        state.sheet = nil
        setFilters { $0.categoryId = id }
    }

    func pickAccount(_ id: String?) {
        state.sheet = nil
        setFilters { $0.accountId = id }
    }

    /// Sets the date filter (nil = any time) and closes the sheet.
    func pickDates(_ dates: DateFilter?) {
        state.sheet = nil
        setFilters { $0.dates = dates }
    }

    /// Another tab's hand-off: that view, category and month, nothing else (and nothing selected).
    func open(_ r: TransactionsRequest) {
        endSelecting()
        searchTask?.cancel()
        state.searchText = ""
        state.sheet = nil
        setFilters {
            $0 = TxnChoice(view: r.view)
            $0.categoryId = r.categoryId
            $0.dates = r.month.map { DateFilterInMonth(month: $0) }
        }
    }

    func clearFilters() {
        searchTask?.cancel()
        state.searchText = ""
        setFilters { $0 = TxnChoice(view: $0.view) }
    }

    func loadMore() {
        Task { [pager] in try? await pager.loadMore() }
    }

    func retry() {
        Task { [pager] in try? await pager.refresh() }
    }

    /// Pull to refresh: sync every bank, then reload the list. Not while selecting: an overshot scroll shouldn't start a sync.
    func sync() async {
        guard !state.syncing, state.selection == nil else { return }
        state.syncing = true
        let result = try? await connections.syncAll()
        try? await pager.refresh()
        state.syncing = false
        toasts.show(Self.syncMessage(result))
    }

    /// Swipe (or the VoiceOver action) on a needs-review row; Undo puts it back.
    func markReviewed(_ id: String, reviewed: Bool = true) {
        let merchant = paged.items.first { $0.id == id }?.merchant
            ?? transactions.reviewQueue.value.items.first { $0.id == id }?.merchant ?? ""
        Self.markReviewed(id, merchant: merchant, reviewed: reviewed, in: transactions, toasts: toasts)
    }

    /// Marks reviewed and says so, with Undo (here and in a category's month).
    static func markReviewed(_ id: String, merchant: String, reviewed: Bool = true, in transactions: TransactionsRepository, toasts: ToastCenter) {
        Task {
            guard let r = try? await transactions.markReviewed(id: id, reviewed: reviewed) else { return }
            switch onEnum(of: r) {
            case .err(let e): toasts.show(e.error.writeMessage)
            case .ok where reviewed:
                toasts.show("\(merchant) marked reviewed.", undo: { markReviewed(id, merchant: merchant, reviewed: false, in: transactions, toasts: toasts) })
            case .ok: break
            }
        }
    }

    /// Sync now's / pull to refresh's message (every screen that syncs): shared `OverviewDisplay.syncResult`, which says
    /// the bank is being checked when nothing is new but the server asked Plaid to refresh.
    static func syncMessage(_ r: ApiResult?) -> String {
        guard let r else { return AppErrorOffline.shared.readMessage }
        switch onEnum(of: r) {
        case .ok(let ok):
            let result = ok.value as? SyncResult
            return OverviewDisplay.shared.syncResult(added: result?.added ?? 0, refreshing: result?.refreshing ?? false)
        case .err(let e):
            return e.error is AppErrorNeedsReauth ? "Fix the bank connection to sync again." : e.error.readMessage
        }
    }

    // MARK: Plumbing

    private func setFilters(_ change: (inout TxnChoice) -> Void) {
        var f = state.filters
        change(&f)
        guard f != state.filters else { return }
        state.filters = f
        let filters = f.shared
        let filter = filters.toFilter()
        // Only a space typed after a search, say: the same list.
        guard filter != pager.filter else { return remap() }
        if let held, held.pager.filter == filter {
            listing = held
        } else {
            listing = Listing(filters: filters, pager: transactions.pager(filter: filter))
        }
        syncDepth()
        startPager(refresh: true)
        remap()
    }

    private func startPager(refresh: Bool) {
        pagerTask?.cancel()
        let p = pager
        paged = p.state.value
        pagerTask = Task { [weak self] in
            if refresh { Task { try? await p.refresh() } }
            await p.state.observe { [weak self] value in
                guard let self, self.pager === p else { return }
                self.paged = value
                self.settle(value)
                self.remap()
                self.refreshTotals()
            }
        }
        refreshTotals()
    }

    // MARK: What the server counts: the total bar (date filter) and "Select all 214 matching"

    /// One question to the server. `count`: selecting needs the number of matches.
    private struct Ask: Equatable {
        let filters: TxnFilters
        let items: [QsTransaction]
        let again: Int
        var count: Bool
    }

    /// The last one put, and the one whose answer is on screen.
    private var asked: Ask?
    private var answered: Ask?
    /// Bumped to ask again though neither filters nor rows changed.
    private var recount = 0

    private func askAgain() {
        recount += 1
        refreshTotals()
    }

    /// Asks when the filters change or the rows do (an edit can move a transaction in or out of the filter), or selecting
    /// needs the count. One answer feeds both: the total bar leaves out what isn't an expense, the bulk change counts every
    /// match.
    private func refreshTotals() {
        let ask = Ask(filters: listing.filters, items: paged.items, again: recount,
                      count: state.selection?.needsCount(filters: listing.filters, paged: paged) ?? false)
        guard ask != asked else { return }
        asked = ask
        totalTask?.cancel()
        let dated = ask.filters.dates != nil
        if !dated {
            state.total = nil
            answered = nil // no bar, so its answer goes too: the same dates picked again must ask again
        }
        totalTask = Task { [weak self] in
            try? await Task.sleep(for: Self.totalDebounce)
            guard !Task.isCancelled else { return }
            await self?.askTotals(ask, dated: dated)
        }
    }

    private func askTotals(_ ask: Ask, dated: Bool) async {
        // Selecting ended: the total still stands.
        var last = answered
        last?.count = false
        if !ask.count, !dated || last == ask { return }
        if dated { state.total = FilterTotal(amount: state.total?.amount, count: state.total?.count ?? 0, loading: true) }
        // Until this one is back nothing is: if it's cancelled, the next ask must not take the bar's old answer for its own.
        answered = nil
        guard let r = try? await transactions.summary(filter: ask.filters.toFilter()), !Task.isCancelled else { return }
        switch onEnum(of: r) {
        case .ok(let ok):
            guard let s = ok.value as? TransactionSummary else { return }
            answered = ask
            if dated { state.total = FilterTotal(amount: Formatters.shared.money(cents: s.total), count: Int(s.count - s.excludedCount)) }
            if ask.count { state.matching = MatchingCount(filters: ask.filters, count: s.count) }
        case .err:
            // The last count stays; without one the button offers the loaded rows.
            if dated { state.total = FilterTotal(failed: true) }
        }
        remap()
    }

    // MARK: Selecting several

    /// Select (no `id`), or a long press on a row, which ticks it.
    func startSelecting(_ id: String? = nil) {
        guard state.selection == nil else { return }
        let filters = listing.filters
        let fresh = TransactionSelection(filters: filters, ids: [], allMatching: false, shownFor: nil, goneSaid: false)
        // With the list as it is now: it had rows, so selecting ends when it empties.
        guard let start = fresh.settled(filters: filters, paged: pager.state.value)?.selection else { return }
        select(id.map { start.toggle(id: $0, filters: filters, loaded: loadedIds).selection } ?? start)
    }

    func toggleRow(_ id: String) {
        guard let r = state.selection?.toggle(id: id, filters: listing.filters, loaded: loadedIds) else { return }
        select(r.selection, message: r.message)
    }

    /// The select-all button, whatever it offers now (all shown, all matching, clear).
    func selectAll() {
        guard let selection = state.selection, let offer = selectionView?.offer else { return }
        select(selection.apply(offer: offer, filters: listing.filters, loaded: loadedIds))
    }

    func cancelSelecting() { endSelecting() }

    func openBulkSheet(_ sheet: BulkSheet) {
        guard let view = selectionView, view.canAct else { return }
        if sheet == .category, let refusal = view.categoryRefusal { return toasts.show(refusal) }
        state.bulkSheet = sheet
    }

    func closeBulkSheet() { state.bulkSheet = nil }

    /// A tap on a category or label: applies at once and ends selecting. `name`: when it was only just created.
    func applyBulk(_ change: BulkChange, name: String? = nil) {
        guard let selection = state.selection else { return }
        guard let target = selectionView?.target else {
            // The list started reloading, or changed, under the open sheet.
            state.bulkSheet = nil
            return toasts.show(BulkDisplay.shared.NOTHING_CHANGED)
        }
        let name = name ?? nameOf(change)
        let from = listing
        bulkSaves += 1
        endSelecting()
        Task {
            defer {
                bulkSaves -= 1
                syncDepth()
                askAgain()
            }
            guard let r = try? await transactions.bulkUpdate(target: target, change: change) else { return }
            switch onEnum(of: r) {
            case .ok(let ok):
                guard let o = ok.value as? BulkOutcome else { return }
                let said = BulkDisplay.shared.resultMessage(change: change, name: name, updated: o.updated, reviewed: o.reviewed, splitsKept: o.splitsKept)
                guard said.canUndo, let undo = o.undo else { return toasts.show(said.text) }
                toasts.show(said.text, undo: { self.undoBulk(undo) }, seconds: Self.undoSeconds, until: { [transactions] in
                    // Kotlin's equals: this very change, not one like it.
                    for await open in transactions.openBulkUndo where open != undo { return }
                })
            case .err(let e):
                if e.error is AppErrorCountChanged { state.matching = nil }
                toasts.show(e.error.writeMessage)
                await bringBack(selection, from: from, gone: e.error is AppErrorNotFound)
            }
        }
    }

    func editNewCategory(_ form: NewCategoryForm) {
        // Not while it's being created: that would allow a second one.
        guard case .newCategory(let now) = state.bulkSheet, !now.saving else { return }
        state.bulkSheet = .newCategory(form)
    }

    /// Creates it, then files the selected ones under it.
    func saveNewCategory() {
        guard case .newCategory(var form) = state.bulkSheet, !form.saving else { return }
        let input = form.validate()
        form.saving = input != nil
        state.bulkSheet = .newCategory(form)
        guard let input else { return }
        let mine = UUID()
        creating = mine
        Task {
            let r = try? await categories.create(name: input.name, monthlyBudget: input.budget.moneyOrNull, rollover: false)
            // Closed meanwhile (and maybe opened again): he backed out of filing them.
            var open: NewCategoryForm?
            if case .newCategory(let now) = state.bulkSheet, now.saving, creating == mine { open = now }
            guard let r else {
                if open != nil { state.bulkSheet = nil }
                return
            }
            switch onEnum(of: r) {
            case .err(let e):
                var failed = open ?? form
                let message = failed.failed(e.error, all: (categories.allCategories.value.value as? [QsCategory]) ?? [])
                // Under the name; any other error closes the sheet, so its message shows. The ticks stay.
                if open != nil { state.bulkSheet = message == nil ? .newCategory(failed) : nil }
                if let message { toasts.show(message) }
            case .ok(let ok):
                if open != nil, let c = ok.value as? QsCategory { applyBulk(BulkChangeSetCategory(categoryId: c.id), name: c.name) }
            }
        }
    }

    func editNewLabel(_ text: String) {
        guard case .newLabel(_, saving: false) = state.bulkSheet else { return }
        state.bulkSheet = .newLabel(text: text)
    }

    /// Creates it, then adds it to the selected ones.
    func saveNewLabel() {
        guard case .newLabel(let text, saving: false) = state.bulkSheet else { return }
        let name = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { return }
        state.bulkSheet = .newLabel(text: text, saving: true)
        let mine = UUID()
        creating = mine
        Task {
            let r = try? await labels.create(name: name)
            var open = false
            if case .newLabel(_, saving: true) = state.bulkSheet { open = creating == mine }
            guard let r else {
                if open { state.bulkSheet = nil }
                return
            }
            switch onEnum(of: r) {
            case .err(let e):
                if open { state.bulkSheet = nil }
                toasts.show(e.error.writeMessage)
            case .ok(let ok):
                if open, let l = ok.value as? QsLabel { applyBulk(BulkChangeAddLabel(labelId: l.id), name: l.name) }
            }
        }
    }

    private var loadedIds: [String] { pager.state.value.items.map(\.id) }

    /// As the list is right now (what's drawn may be a moment behind).
    private var selectionView: SelectionView? {
        state.selection?.view(filters: listing.filters, paged: pager.state.value, matching: state.matching, labels: labelList)
    }

    private func select(_ selection: TransactionSelection, message: String? = nil) {
        state.selection = selection
        if let message { toasts.show(message) }
        // Ticking under another filter moves the selection, and the held list, there.
        if selection.filters == listing.filters, held?.pager !== pager {
            held?.pager.keepDepth = false
            held = listing
        }
        syncDepth()
        remap()
        refreshTotals()
    }

    private func endSelecting() {
        guard state.selection != nil else { return }
        state.selection = nil
        state.bulkSheet = nil
        if held?.pager !== pager { held?.pager.keepDepth = false }
        held = nil
        syncDepth()
        remap()
        refreshTotals()
    }

    /// While selecting, and until a bulk save is over, reloads go as deep as the list was.
    private func syncDepth() {
        let deep = state.selection != nil || bulkSaves > 0
        pager.keepDepth = deep
        held?.pager.keepDepth = deep
    }

    /// Every list change: drops ticks whose rows are gone, and ends selecting when its list has emptied.
    private func settle(_ value: PagedState) {
        guard let selection = state.selection else { return }
        guard let r = selection.settled(filters: listing.filters, paged: value) else { return endSelecting() }
        if r.selection != selection { select(r.selection, message: r.message) }
    }

    /// After a refused save: the ticks as they were, unless he has moved on (another selection, another list).
    private func bringBack(_ selection: TransactionSelection, from: Listing, gone: Bool) async {
        // The rows went back in the cache; wait until this list shows them (never, for ones that are really gone).
        let shown = Task {
            for await p in from.pager.state where p.loading || selection.ids.isSubset(of: p.items.map(\.id)) { return }
        }
        let limit = Task {
            try? await Task.sleep(for: Self.rollback)
            shown.cancel()
        }
        await shown.value
        limit.cancel()
        guard state.selection == nil, pager === from.pager,
              let back = selection.restored(filters: from.filters, paged: from.pager.state.value, rowsGone: gone) else { return }
        select(back)
    }

    private func undoBulk(_ undo: BulkUndo) {
        Task {
            guard let r = try? await transactions.undoBulk(undo: undo) else { return }
            switch onEnum(of: r) {
            case .ok(let ok):
                if let o = ok.value as? BulkUndone { toasts.show(BulkDisplay.shared.undone(restored: o.restored, skipped: o.skipped)) }
            case .err(let e): toasts.show(e.error.writeMessage)
            }
            askAgain()
        }
    }

    private func nameOf(_ change: BulkChange) -> String {
        func label(_ id: String) -> String { labelList.first { $0.id == id }?.name ?? "" }
        return switch onEnum(of: change) {
        case .setCategory(let c): categories.nameOf(id: c.categoryId)
        case .addLabel(let c): label(c.labelId)
        case .removeLabel(let c): label(c.labelId)
        }
    }

    private func remap() {
        state = TransactionsUiState.map(
            paged: paged, categories: categoryList, labels: labelList, accounts: accountList,
            reviewCount: reviewCount, today: clock.today(), local: state, listFilters: listing.filters
        )
    }
}
