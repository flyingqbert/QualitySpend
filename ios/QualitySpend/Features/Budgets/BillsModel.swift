import SwiftUI
@preconcurrency import Shared

/// Which label write is under way: its button shows "Creating…" or "Saving…".
enum LabelSave { case creating, saving }

/// A card's sheet (Android `BillSheetState`). Right after Add (`setup`) it offers a label; later it has the amount, the
/// 12-month chart, Name, Label and Remove.
struct BillSheetState {
    /// The card as it was when the sheet opened; the mapper keeps it up to date.
    var card: BillCard
    /// The month on screen.
    let month: Kotlinx_datetimeYearMonth
    /// Set right after Add: whether the card is new or an old one is back.
    var setup: BillAddResult? = nil
    /// An add opened this sheet: closing it shows its card on the page.
    var byAdd: Bool
    var history: BillHistory? = nil
    var loading = true
    var error: String? = nil
    /// The bar tapped; the last month at first.
    var selected = 11
    var amountText: String
    var amountError = false
    var saving = false
    var removing = false
    /// The card's label is being saved: from here, the label list or "New label".
    var labelSave: LabelSave? = nil
    /// A locked past month: the amount can't be changed here (the chart still shows).
    var locked = false

    init(card: BillCard, month: Kotlinx_datetimeYearMonth, setup: BillAddResult? = nil, byAdd: Bool = false, loading: Bool = true, labelSave: LabelSave? = nil) {
        self.card = card
        self.month = month
        self.setup = setup
        self.byAdd = byAdd || setup != nil
        self.loading = loading
        self.labelSave = labelSave
        amountText = card.amountInputText
    }

    var typeId: String { card.typeId }
    var name: String { card.name }
    var labelName: String? { card.labelName }
    /// "Added to your bills", "On your bills until December 2026" or "Now: AT&T".
    var subtitle: String? {
        if let setup { return BillsText.shared.added(result: setup) }
        return BillsText.shared.until(card: card) ?? BillsDisplayKt.billNowLine(name: card.name, payee: card.payee)
    }
    var withholding: Bool { card.isWithholding }
    /// A bill whose labeled transaction has posted: the card shows its amount, which can't be typed over.
    var posted: Bool { card.fromLabel }
    /// A bill amount typed in this month: it can be removed (the card shows "—" again).
    var typed: Bool { card.manual }
    var actions: BillCardActions { card.actions(locked: locked) }
    var editable: Bool { actions.amount }

    var points: [BillPoint] { history?.points ?? [] }
    var stats: BillHistoryStats { history?.stats() ?? BillHistoryStats(average: "—", high: "—", low: "—") }
    var hasAmounts: Bool { history?.hasAmounts ?? false }
    var caption: String? { points.indices.contains(selected) ? points[selected].caption() : nil }
    var spokenCaption: String? { points.indices.contains(selected) ? BillsDisplayKt.spokenCaption(points, index: Int32(selected), cardName: name) : nil }
    var heights: [Float?] { BillsDisplayKt.barHeights(points).map { ($0 as? NSNumber)?.floatValue } }
    /// Index of the month the payee changed in → the new payee.
    var changes: [Int: String] {
        Dictionary(uniqueKeysWithValues: BillsDisplayKt.payeeChanges(points).map { (Int(truncating: $0.key), $0.value.components(separatedBy: "→ ").last ?? $0.value) })
    }
    /// The months an older card's amounts end at: a line goes after each.
    var dividers: Set<Int> { Set(BillsDisplayKt.cardDividers(points).map { Int(truncating: $0) }) }
    /// "Includes earlier amounts from Cable." and "Continues on TV from December 2026."
    var cardLines: [String] { [BillsDisplayKt.earlierCardsLine(points), history?.continuesLine(cardName: name)].compactMap { $0 } }

    func with(history h: BillHistory) -> BillSheetState {
        var s = self
        s.selected = loading || !h.points.indices.contains(selected) ? max(h.points.count - 1, 0) : selected
        s.history = h
        s.loading = false
        s.error = nil
        return s
    }
}

/// What's wrong with a typed name: the app's own rule, or what the server said ("You already have a card called Gas.").
enum FieldProblem: Equatable {
    case badName
    case server(String)

    var text: String {
        switch self {
        case .badName: "Enter a name, up to 60 characters."
        case .server(let m): m
        }
    }
}

struct BillsAddForm {
    let kind: BillKind
    let month: Kotlinx_datetimeYearMonth
    var name = ""
    var nameError: FieldProblem? = nil
    var amount = ""
    var amountError = false
    var saving = false
    var withholding: Bool { kind == .withholding }
}

struct BillsRenameForm {
    var typeId: String
    let cardName: String
    var text: String
    var error: FieldProblem? = nil
    var saving = false
}

/// A sheet that shows in place of the card's sheet (closing it goes back to the card, if one is open).
enum BillsOver {
    /// The label of the open card.
    case labelPicker
    /// A label typed in for the open card. `fromPicker`: closing it goes back to the label list.
    case newLabel(text: String, fromPicker: Bool)
    case rename(BillsRenameForm)
    /// "Add a bill" or "Add withholding" (which has an amount).
    case add(BillsAddForm)
    case hint(BillsHint)
    /// "How to use Bills", from the Bill cards hint.
    case guide

    var isLabelSheet: Bool {
        switch self {
        case .labelPicker, .newLabel: true
        default: false
        }
    }

    var isAboutCard: Bool {
        if case .rename = self { return true }
        return isLabelSheet
    }

    var isGuide: Bool { if case .guide = self { true } else { false } }
}

/// Where VoiceOver goes next, once (Android `BillsFocus`).
enum BillsFocusRequest: Equatable {
    /// The "Suggested" heading, when it shows: after Show suggestions.
    case suggested
    /// A suggestion that's back because its add failed after its sheet closed; "Add a bill" if it isn't there.
    case suggestion(String)
}

/// Budgets › Bills' state (Android `BillsUiState`).
struct BillsUiState {
    var loading = true
    var error: String?
    var content: BillsContent?
    var suggestions: [BillSuggestion] = []
    /// What each section shows: buttons, tools, empty states (shared `billsSections`).
    var sections = BillsEditingKt.billsSections(month: nil, locked: false, editing: nil)
    /// The `cardKey` of a card just added: the page scrolls to it once.
    var revealCard: String?
    var focus: BillsFocusRequest?
    /// See `BillsLocal.pendingIds`.
    var pendingIds: [String: String] = [:]
    /// Bills' sheet is on screen, or still closing.
    var sheetUp = false
    /// "No bills in October 2026": a past month's empty title; nil for this month and later ones.
    var emptyPastTitle: String?
    var sheet: BillSheetState?
    var over: BillsOver?
    /// The labels for the open card: right after Add, and in its label list.
    var labelChoices: BillLabelChoices?
    /// The walkthrough opens by itself: this person hasn't seen it.
    var guideDue = false
    /// The "Balance before" field: typed but not saved, else the month's saved balance.
    var balanceText = ""
    var balanceError = false
    /// A past month: it has a lock, locked until tapped open.
    var lockable = false
    var locked = false
    /// "November 2026" (the lock's label).
    var monthTitle = ""

    var bills: [BillCardModel] { content?.bills ?? [] }
    var withholding: [BillCardModel] { content?.withholding ?? [] }
    /// The card's place on the page: the same before and after its add is saved.
    func cardKey(_ typeId: String) -> String { pendingIds[typeId] ?? typeId }
    /// Bills' one sheet has something to show.
    var sheetOpen: Bool { sheet != nil || over != nil || guideDue }
    /// The walkthrough is what that sheet shows.
    var showsGuide: Bool { over?.isGuide ?? (sheet == nil && guideDue) }
}

/// What's only on this screen: the open sheets, what's typed, the unlocked months, the sections being edited.
struct BillsLocal {
    var sheet: BillSheetState?
    var over: BillsOver?
    /// Typed but not saved; nil shows the month's saved balance.
    var balanceDraft: String?
    var balanceError = false
    /// Past months unlocked by hand (they lock again next time Bills opens).
    var unlocked: [Kotlinx_datetimeYearMonth] = []
    /// Nil until there's a month.
    var editing: BillsEditing?
    /// The `cardKey` of a card just added, to show when its sheet has closed; cleared once used, on a month change and on leaving.
    var revealCard: String?
    var focus: BillsFocusRequest?
    /// Saved cards added here from a suggestion → the pending id they had, so a card keeps its place on the page.
    var pendingIds: [String: String] = [:]

    func cardKey(_ typeId: String) -> String { pendingIds[typeId] ?? typeId }

    mutating func edit(_ event: BillsEditingEvent) { editing = editing?.on(event: event) }
}

/// Pure mapper (Android `billsUiState`): one month of Bills and the open sheets. Months before `today`'s are locked until
/// tapped open.
@MainActor
func billsUiState(
    source: Loadable<BillMonth>?, labels: [QsLabel], local: BillsLocal, month: Kotlinx_datetimeYearMonth?,
    today: Kotlinx_datetimeLocalDate, me: Me?
) -> BillsUiState {
    let m = source?.value
    let past = month.map { MonthSteps.shared.isPast(month: $0, today: today) } ?? false
    let locked = past && !local.unlocked.contains { $0.isEqual(month) }
    let content = m?.content()
    var s = BillsUiState()
    s.loading = m == nil && source?.error == nil
    s.error = m == nil ? source?.error?.readMessage : nil
    s.content = content
    s.suggestions = m?.suggestions ?? []
    s.sections = BillsEditingKt.billsSections(month: m, locked: locked, editing: local.editing)
    s.revealCard = local.revealCard
    s.focus = local.focus
    s.pendingIds = local.pendingIds
    s.emptyPastTitle = past ? month.map { BillsText.shared.emptyPastMonth(month: $0) } : nil
    // The sheet follows the card (a new label shows at once).
    if var sh = local.sheet {
        if let card = m?.cards.first(where: { $0.typeId == sh.typeId }) { sh.card = card }
        sh.locked = locked
        s.sheet = sh
    }
    s.over = local.over
    if let sh = s.sheet, let m, !sh.withholding {
        s.labelChoices = m.labelChoices(typeId: sh.typeId, cardName: sh.name, labels: labels.sorted { $0.name.lowercased() < $1.name.lowercased() })
    }
    if let source {
        s.guideDue = BillsDisplayKt.billsWalkthroughDue(month: source, me: me, sheetOpen: local.sheet != nil || local.over != nil)
    }
    s.balanceText = local.balanceDraft ?? content?.balanceText ?? ""
    s.balanceError = local.balanceError
    s.lockable = past
    s.locked = locked
    s.monthTitle = month.map { Formatters.shared.monthTitle(ym: $0) } ?? ""
    return s
}

/// Bills (Android `BillsViewModel`): follows the Budgets month switcher.
@MainActor @Observable
final class BillsModel {
    private(set) var state = BillsUiState()

    private let repo: BillsRepository
    private let labelsRepo: LabelsRepository
    private let session: SessionRepository
    private let clock: AppClock
    private let toasts: ToastCenter
    private var month: Kotlinx_datetimeYearMonth?
    private var source: Loadable<BillMonth>?
    private var local = BillsLocal()
    private var monthTask: Task<Void, Never>?
    private var sideTask: Task<Void, Never>?
    private var chartTask: Task<Void, Never>?
    /// Suggestions added here, by their pending id: the answer, or the one under way.
    private var adds: [String: Task<ApiResult?, Never>] = [:]
    /// Suggestions being added, so a double tap adds one.
    private var adding: Set<String> = []
    /// The walkthrough was left here: it stays closed before `me` says it's seen (that save starts a moment later).
    private var guideLeft = false
    /// Bills' sheet is on screen, or still closing.
    private var sheetUp = false

    /// How long Bills' Undo messages stay (plan §3.1: 8 seconds on iOS).
    static let undoSeconds: Double = 8

    /// `bills` and `clock`: other ones than the app's (tests).
    init(app: AppContainer, bills: BillsRepository? = nil, clock: AppClock? = nil) {
        repo = bills ?? app.repos.bills
        labelsRepo = app.repos.labels
        session = app.repos.session
        self.clock = clock ?? app.repos.clock
        toasts = app.toasts
        // The walkthrough waits for it.
        if session.me.value.value == nil { Task { [session] in _ = try? await session.refreshMe() } }
    }

    /// The month Budgets shows.
    func setMonth(_ m: Kotlinx_datetimeYearMonth) {
        if let month, month.isEqual(m) { return }
        month = m
        local.sheet = nil
        local.over = nil
        local.balanceDraft = nil
        local.balanceError = false
        local.revealCard = nil
        local.focus = nil
        local.editing = local.editing?.on(event: BillsEditingEventMonthChanged(month: m)) ?? BillsEditing(month: m, sections: [])
        monthTask?.cancel()
        watch(m)
        Task { [repo] in _ = try? await repo.refresh(month: m) }
    }

    /// Budgets went off screen (another tab, or a screen pushed on it).
    func stop() {
        monthTask?.cancel()
        monthTask = nil
        sideTask?.cancel()
        sideTask = nil
        leftBills()
    }

    /// Bills isn't on screen any more: Spending, Saving, another tab or a screen pushed on it.
    func leftBills() {
        local.revealCard = nil
        local.focus = nil
        local.edit(BillsEditingEventLeftBills.shared)
        remap()
    }

    /// Budgets is back on screen on the same month: watch it again (an edit meanwhile may have changed it).
    func resume() {
        if let month, monthTask == nil { watch(month) }
    }

    private func watch(_ m: Kotlinx_datetimeYearMonth) {
        let flow = repo.month(month: m)
        source = flow.value
        remap()
        monthTask = Task { [weak self] in
            await flow.observe { [weak self] value in
                // A value that arrives after the month changed (or after stop) belongs to the old one.
                guard let self, !Task.isCancelled, self.month?.isEqual(m) == true else { return }
                self.keepPlaces()
                self.source = value
                self.remap()
            }
        }
        if sideTask == nil {
            let labels = labelsRepo.labels
            let me = session.me
            sideTask = Task { [weak self] in
                async let l: Void = labels.observe { [weak self] _ in self?.remap() }
                async let p: Void = me.observe { [weak self] _ in self?.remap() }
                _ = await (l, p)
            }
        }
    }

    /// The month can show a saved card before its add returns: the card takes over its pending one's place at once, so
    /// VoiceOver isn't thrown off it.
    private func keepPlaces() {
        for card in source?.value?.cards ?? [] where card.pending {
            if let saved = repo.savedCardId(pendingId: card.typeId) { local.pendingIds[saved] = card.typeId }
        }
    }

    private func remap() {
        state = billsUiState(
            source: source, labels: (labelsRepo.labels.value.value as? [QsLabel]) ?? [], local: local, month: month,
            today: clock.today(), me: session.me.value.value
        )
        if guideLeft { state.guideDue = false }
        state.sheetUp = sheetUp
    }

    // MARK: Sheets and messages

    private func card(_ typeId: String) -> BillCard? { source?.value?.cards.first { $0.typeId == typeId } }

    /// Changes the open card's sheet; with a `typeId`, only while it's that card's.
    private func changeSheet(_ typeId: String? = nil, _ change: (inout BillSheetState) -> Void) {
        guard var s = local.sheet, typeId == nil || s.typeId == typeId else { return }
        change(&s)
        local.sheet = s
        remap()
    }

    /// The open card's sheet goes. If an add opened it and its card is on the page, the page goes to the card.
    private func closeCard() {
        if let s = local.sheet, s.byAdd, onPage(s) { local.revealCard = local.cardKey(s.typeId) }
        local.sheet = nil
    }

    /// In the month now, or about to be: its add is under way.
    private func onPage(_ s: BillSheetState) -> Bool {
        s.card.pending || repo.month(month: s.month).value.value?.cards.contains { $0.typeId == s.typeId } == true
    }

    private func closeSheet(_ typeId: String) {
        guard local.sheet?.typeId == typeId else { return }
        closeCard()
        remap()
    }

    private func setOver(_ o: BillsOver?) {
        local.over = o
        if o != nil { local.focus = nil }
        remap()
    }

    private func say(_ text: String, undo: (() -> Void)? = nil) {
        toasts.show(text, undo: undo, seconds: undo == nil ? nil : Self.undoSeconds)
    }

    /// The result's value, or nil after saying what went wrong. `typeId`: a card whose failed add says it itself.
    private func orSay<T>(_ r: ApiResult?, _ typeId: String? = nil) async -> T? {
        if let r, case .ok(let ok) = onEnum(of: r) { return ok.value as? T }
        let addFailed: Bool
        if let typeId, let add = adds[typeId] { addFailed = Self.error(await add.value) != nil } else { addFailed = false }
        if !addFailed { say(Self.error(r)?.message ?? AppErrorOffline.shared.message) }
        return nil
    }

    /// An Undo: it holds the repository itself, so it works even if this screen's model has gone; a failure is said.
    private static func undo(_ toasts: ToastCenter, _ call: @escaping @MainActor () async -> ApiResult?) {
        Task { @MainActor in
            let r = await call()
            if let r, case .ok = onEnum(of: r) { return }
            toasts.show(error(r)?.message ?? AppErrorOffline.shared.message, undo: nil)
        }
    }

    private static func error(_ r: ApiResult?) -> AppError? {
        guard let r else { return AppErrorOffline.shared }
        if case .err(let e) = onEnum(of: r) { return e.error }
        return nil
    }

    /// The saved card's id: a write that waited for its card's add started with the pending one.
    private func savedId(_ typeId: String) async -> String {
        if let add = adds[typeId], let r = await add.value, case .ok(let ok) = onEnum(of: r), let a = ok.value as? AddedBillCard { return a.typeId }
        return typeId
    }

    // MARK: Actions

    func retry() { if let m = month { Task { [repo] in _ = try? await repo.refresh(month: m) } } }

    func open(_ typeId: String) {
        if let c = card(typeId) { open(card: c) }
    }

    /// Closes the card's sheet and anything in its place.
    func closeSheet() {
        closeCard()
        local.over = nil
        remap()
    }

    /// The sheet is coming up. One that closes before that never does, and has no `sheetClosed`.
    func sheetShown() {
        sheetUp = true
        remap()
    }

    /// The sheet has finished closing.
    func sheetClosed() {
        sheetUp = false
        remap()
    }

    // MARK: Edit mode (design/bills-setup/edit-mode.md §4)

    /// Edit or Done in a section's header. VoiceOver stays on the button, so the change is announced.
    func toggleEditing(_ kind: BillKind) {
        local.edit(BillsEditingEventToggled(kind: kind))
        remap()
        guard let editing = local.editing else { return }
        UIAccessibility.post(notification: .announcement, argument: BillsText.shared.editAnnounced(kind: kind, editing: editing.isEditing(kind: kind)))
    }

    /// The page has gone to `revealCard`.
    func cardRevealed(_ key: String) {
        guard local.revealCard == key else { return }
        local.revealCard = nil
        remap()
    }

    /// VoiceOver was sent to `focus`.
    func focusMoved() {
        local.focus = nil
        remap()
    }

    /// Closes the sheet in place of the card's: back to the card, or to the label list from "New label".
    func dismissOver() {
        if case .newLabel(_, true) = local.over { local.over = .labelPicker } else { local.over = nil }
        remap()
    }

    /// The one sheet was swiped away: the walkthrough is left (and so seen), anything else just closes.
    func dismissAll() {
        if state.showsGuide { closeGuide() } else { closeSheet() }
    }

    func selectBar(_ i: Int) { changeSheet { $0.selected = i } }

    // MARK: Adding

    /// The card shows and its sheet opens at once; a label picked before the server answers waits for it.
    func addSuggestion(_ key: String) {
        // Gone already, or on its way: a second tap.
        guard let m = month, !adding.contains(key), let name = source?.value?.suggestions.first(where: { $0.key == key })?.name else { return }
        adding.insert(key)
        let new = repo.doNewCard(month: m, kind: .bill, name: name, amount: nil, suggestionKey: key)
        let pending = BillCard(
            typeId: new.pendingId, name: name, kind: .bill, amount: nil, payee: nil, paid: false, fromLabel: false,
            labelId: nil, labelName: nil, carried: false, manual: false, endMonth: nil, labelFrom: nil
        )
        // Before the card is listed, so the tools don't go away meanwhile.
        local.edit(BillsEditingEventAddStarted(kind: .bill, month: m))
        openSetup(pending, m, .theNew)
        Task { [labelsRepo] in _ = try? await labelsRepo.refresh() }
        let pendingId = new.pendingId
        adds[pendingId] = Task { [weak self, repo] in
            let r = try? await repo.add(card: new)
            guard let self else { return r }
            self.adding.remove(key)
            if let r, case .ok(let ok) = onEnum(of: r), let a = ok.value as? AddedBillCard {
                self.added(pendingId, a)
            } else {
                self.addFailed(pendingId, key, m)
                self.say(Self.error(r)?.message ?? AppErrorOffline.shared.message)
            }
            return r
        }
    }

    /// The card goes, with its sheet. If the sheet was closed already, VoiceOver was on the card: it goes to the suggestion.
    private func addFailed(_ pendingId: String, _ key: String, _ m: Kotlinx_datetimeYearMonth) {
        let closed = local.sheet?.typeId != pendingId
        if !closed { local.sheet = nil }
        if local.sheet == nil, local.over?.isAboutCard == true { local.over = nil }
        if local.revealCard == pendingId { local.revealCard = nil }
        if closed, month?.isEqual(m) == true, local.sheet == nil, local.over == nil { local.focus = .suggestion(key) }
        remap()
    }

    /// The `pendingId` card is saved: it keeps its place, and its open sheet goes on with the saved one.
    private func added(_ pendingId: String, _ a: AddedBillCard) {
        local.pendingIds[a.typeId] = pendingId
        remap()
        guard let saved = a.month.cards.first(where: { $0.typeId == a.typeId }), let s = local.sheet, s.typeId == pendingId else { return }
        if case .rename(var form) = local.over, form.typeId == pendingId {
            form.typeId = a.typeId
            local.over = .rename(form)
        }
        if s.setup != nil && s.labelSave == nil && saved.labelId != nil {
            // An old import that still has its label has nothing to set up.
            open(card: saved, byAdd: true)
        } else {
            changeSheet(pendingId) { sh in
                sh.card = saved
                if sh.setup != nil { sh.setup = a.result }
            }
            if s.setup == nil { loadChart(a.typeId) }
        }
    }

    private func openSetup(_ card: BillCard, _ m: Kotlinx_datetimeYearMonth, _ result: BillAddResult) {
        local.sheet = BillSheetState(card: card, month: m, setup: result, loading: false)
        local.over = nil
        local.focus = nil
        remap()
    }

    func openAdd(_ kind: BillKind) {
        guard let m = month else { return }
        setOver(.add(BillsAddForm(kind: kind, month: m)))
    }

    private func changeAdd(_ change: (inout BillsAddForm) -> Void) {
        guard case .add(var f) = local.over else { return }
        change(&f)
        setOver(.add(f))
    }

    func editAddName(_ text: String) { changeAdd { $0.name = text; $0.nameError = nil } }
    func editAddAmount(_ text: String) { changeAdd { $0.amount = text; $0.amountError = false } }

    func saveAdd() {
        guard case .add(let form) = local.over, !form.saving else { return }
        let name = BillsDisplayKt.billNameInput(text: form.name)
        let amount = form.withholding ? BillsDisplayKt.billAmountInput(text: form.amount) : nil
        let amountError = form.withholding && amount == nil
        if name == nil || amountError {
            changeAdd { $0.nameError = name == nil ? .badName : nil; $0.amountError = amountError }
            return
        }
        local.edit(BillsEditingEventAddStarted(kind: form.kind, month: form.month))
        changeAdd { $0.saving = true }
        Task { [repo] in
            let r = try? await repo.add(card: repo.doNewCard(month: form.month, kind: form.kind, name: name!, amount: amount, suggestionKey: nil))
            // Closed, or another month, meanwhile: the card is just there.
            var stillOpen = false
            if case .add(let f) = local.over { stillOpen = f.saving && f.kind == form.kind && f.month.isEqual(form.month) }
            if let r, case .ok(let ok) = onEnum(of: r), let a = ok.value as? AddedBillCard {
                guard stillOpen else { return }
                let saved = a.month.cards.first { $0.typeId == a.typeId }
                // Withholding has nothing to set up: its form closes with the card on the page.
                if form.withholding, let saved { local.revealCard = saved.typeId }
                setOver(nil)
                if !form.withholding, let saved {
                    if saved.labelId != nil { open(card: saved, byAdd: true) } else { openSetup(saved, form.month, a.result) }
                    _ = try? await labelsRepo.refresh()
                }
            } else {
                let problem = stillOpen ? Self.error(r).flatMap(Self.nameProblem) : nil
                if stillOpen { changeAdd { $0.saving = false; $0.nameError = problem } }
                if problem == nil { say(Self.error(r)?.message ?? AppErrorOffline.shared.message) }
            }
        }
    }

    /// The server's words about a typed name, to show under the field; nil when the error isn't about it.
    private static func nameProblem(_ e: AppError) -> FieldProblem? {
        switch onEnum(of: e) {
        case .duplicateName(let d): .server(d.message)
        case .validation(let v): v.field == "name" ? .server(v.message) : nil
        default: nil
        }
    }

    // MARK: Suggestions

    func hideSuggestion(_ key: String) { hide(key) }
    func hideAllSuggestions() { hide(nil) }

    private func hide(_ key: String?) {
        guard let m = month, (source?.value?.suggestions ?? []).contains(where: { key == nil || $0.key == key }) else { return }
        Task { [repo] in
            let r = try? await repo.hideSuggestions(month: m, key: key)
            if let hidden: HiddenBillSuggestions = await orSay(r) {
                say(BillsText.shared.suggestionsHidden(hidden: hidden)) { [weak self, repo, toasts] in
                    self?.hideUndone(m)
                    Self.undo(toasts) { try? await repo.restoreSuggestions(hidden: hidden) }
                }
            }
        }
    }

    /// So Undo shows its result, also after Done. `m`: the month they were hidden in.
    private func hideUndone(_ m: Kotlinx_datetimeYearMonth) {
        local.edit(BillsEditingEventHideUndone(month: m))
        remap()
    }

    /// "Show suggestions" (the empty state, the tools, or the Bill cards hint, which it closes).
    func showSuggestions() {
        guard let m = month else { return }
        local.edit(BillsEditingEventSuggestionsShown(month: m))
        local.focus = .suggested
        setOver(nil)
        Task { [repo] in
            let done: Any? = await orSay(try? await repo.restoreSuggestions(hidden: nil))
            if done == nil, local.focus == .suggested { focusMoved() }
        }
    }

    // MARK: The open card

    /// `byAdd`: an old import that was just added again, and still has its label.
    private func open(card: BillCard, byAdd: Bool = false) {
        guard let m = month else { return }
        local.sheet = BillSheetState(card: card, month: m, byAdd: byAdd)
        local.over = nil
        local.focus = nil
        remap()
        // Just added, no answer yet: its chart loads once it's saved.
        if !card.pending { loadChart(card.typeId) }
    }

    /// The open card's 12 months; again after its name or label changed, as both decide what the chart shows.
    private func loadChart(_ typeId: String) {
        guard let m = month else { return }
        chartTask?.cancel()
        chartTask = Task { [repo] in
            let r = try? await repo.history(typeId: typeId, month: m)
            guard !Task.isCancelled, let sheet = local.sheet, sheet.month.isEqual(m) else { return }
            changeSheet(typeId) { s in
                if let r, case .ok(let ok) = onEnum(of: r), let h = ok.value as? BillHistory {
                    s = s.with(history: h)
                } else {
                    s.loading = false
                    s.error = (Self.error(r) ?? AppErrorOffline.shared).readMessage
                }
            }
        }
    }

    func openLabelPicker() {
        setOver(.labelPicker)
        Task { [labelsRepo] in _ = try? await labelsRepo.refresh() }
    }

    /// nil: no label.
    func pickLabel(_ id: String?) {
        saveLabel(.saving) { [repo] typeId, m in try? await repo.setLabel(typeId: typeId, labelId: id, month: m) }
    }

    /// Makes the label and ties the open card to it.
    func createLabel(_ name: String) {
        saveLabel(.creating) { [repo] typeId, m in try? await repo.createLabel(typeId: typeId, name: name, month: m) }
    }

    func openNewLabel() {
        guard let s = local.sheet, s.labelSave == nil else { return }
        let fromPicker: Bool = if case .labelPicker = local.over { true } else { false }
        setOver(.newLabel(text: BillsDisplayKt.suggestedLabelName(cardName: state.sheet?.name ?? s.name), fromPicker: fromPicker))
    }

    func editNewLabel(_ text: String) {
        guard case .newLabel(_, let fromPicker) = local.over else { return }
        setOver(.newLabel(text: text, fromPicker: fromPicker))
    }

    func saveNewLabel() {
        guard case .newLabel(let text, _) = local.over else { return }
        let name = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !name.isEmpty { createLabel(name) }
    }

    /// Saves the open card's label. Right after Add that closes its sheet; from the label list it goes back to the card. A
    /// failure leaves everything open to try again (the list has refetched, if the label was taken meanwhile).
    private func saveLabel(_ how: LabelSave, _ call: @escaping (String, Kotlinx_datetimeYearMonth) async -> ApiResult?) {
        guard let m = month, let s = local.sheet, s.labelSave == nil else { return }
        changeSheet { $0.labelSave = how }
        Task {
            let r = await call(s.typeId, m)
            let saved: BillCard? = await orSay(r, s.typeId)
            let id = await savedId(s.typeId)
            guard let saved else {
                changeSheet(id) { $0.labelSave = nil }
                return
            }
            if let open = local.sheet, open.typeId == id {
                // As it's open now: the card may have been opened again meanwhile, maybe in another month.
                let done = open.setup != nil
                if done { closeCard() } else { local.sheet?.labelSave = nil }
                if local.over?.isLabelSheet == true { local.over = nil }
                remap()
                if !done { loadChart(id) }
            }
            if let text = BillsText.shared.labelSaved(card: saved, justAdded: s.setup != nil, created: how == .creating) { say(text) }
        }
    }

    func openRename() {
        guard let s = state.sheet else { return }
        setOver(.rename(BillsRenameForm(typeId: s.typeId, cardName: s.name, text: s.name)))
    }

    private func changeRename(_ change: (inout BillsRenameForm) -> Void) {
        guard case .rename(var f) = local.over else { return }
        change(&f)
        setOver(.rename(f))
    }

    func editRename(_ text: String) { changeRename { $0.text = text; $0.error = nil } }

    func saveRename() {
        guard let m = month, case .rename(let form) = local.over, !form.saving else { return }
        guard let name = BillsDisplayKt.billNameInput(text: form.text) else { changeRename { $0.error = .badName }; return }
        if name == form.cardName { setOver(nil); return }
        changeRename { $0.saving = true }
        Task { [repo] in
            let r = try? await repo.rename(typeId: form.typeId, name: name, month: m)
            let id = await savedId(form.typeId)
            let failure = Self.error(r)
            let problem = failure.flatMap(Self.nameProblem)
            if failure == nil || problem == nil { let _: BillCard? = await orSay(r, form.typeId) }
            if case .rename(let o) = local.over, o.typeId == id {
                if failure == nil { setOver(nil) } else { changeRename { $0.saving = false; $0.error = problem } }
            }
            if failure == nil, local.sheet?.typeId == id { loadChart(id) }
        }
    }

    /// Takes the open card off the screen from this month on, with Undo.
    func removeCard() {
        guard let m = month, let s = state.sheet, s.actions.remove else { return }
        local.sheet = nil
        local.over = nil
        remap()
        Task { [repo] in
            let r = try? await repo.remove(typeId: s.typeId, month: m)
            guard let removal: BillRemoval = await orSay(r, s.typeId) else { return }
            say(BillsText.shared.removed(removal: removal), undo: removal.canUndo ? { [repo, toasts] in
                Self.undo(toasts) { try? await repo.undoRemove(removal: removal) }
            } : nil)
        }
    }

    // MARK: Hints and the walkthrough

    func openHint(_ about: BillsHint) { setOver(.hint(about)) }
    func openGuide() { setOver(.guide) }

    /// Opened by itself it's now seen, however it was left. From the hint it was seen before, so there's nothing to save.
    func closeGuide() {
        local.over = nil
        let due = session.me.value.value?.seenGuides?.contains(Me.companion.GUIDE_BILLS) == false
        if due { guideLeft = true }
        remap()
        if due {
            Task { [repo] in _ = try? await repo.markWalkthroughSeen() }
        }
    }

    // MARK: Amounts

    func editAmount(_ text: String) { changeSheet { $0.amountText = text; $0.amountError = false } }

    /// Saves the open card's amount for this month (withholding carries to the next month; a bill holds until it posts).
    func saveAmount() {
        guard let m = month, let s = state.sheet, s.editable, !s.saving else { return }
        // $0 is allowed (nothing held back this month); negative or too large isn't.
        guard let amount = BillsDisplayKt.billAmountInputCents(text: s.amountText)?.int64Value else {
            changeSheet { $0.amountError = true }
            return
        }
        changeSheet { $0.saving = true }
        Task { [repo] in
            let r = try? await repo.setAmount(typeId: s.typeId, month: m, amount: amount)
            let saved: BillMonth? = await orSay(r)
            if saved != nil { closeSheet(s.typeId) } else { changeSheet(s.typeId) { $0.saving = false } }
        }
    }

    /// Removes this month's typed bill amount and closes the sheet; the card shows "—" again.
    func removeAmount() {
        guard let m = month, let s = state.sheet, s.editable, s.typed else { return }
        changeSheet { $0.removing = true }
        Task { [repo] in
            let r = try? await repo.removeAmount(typeId: s.typeId, month: m)
            let saved: BillMonth? = await orSay(r)
            if saved != nil { closeSheet(s.typeId) } else { changeSheet(s.typeId) { $0.removing = false } }
        }
    }

    func editBalance(_ text: String) {
        local.balanceDraft = text
        local.balanceError = false
        remap()
    }

    /// Saves "Balance before" (blank clears it); unchanged text saves nothing.
    func saveBalance() {
        guard let m = month, let draft = local.balanceDraft, let saved = source?.value else { return }
        switch onEnum(of: saved.balanceInput(draft: draft)) {
        case .invalid:
            local.balanceError = true
            remap()
        case .unchanged:
            local.balanceDraft = nil
            remap()
        case .save(let save):
            Task { [repo] in
                let r = try? await repo.setBalanceBefore(month: m, balance: save.amount)
                let done: BillMonth? = await orSay(r)
                // Not what was typed since, here or in another month.
                if done != nil, month?.isEqual(m) == true, local.balanceDraft == draft {
                    local.balanceDraft = nil
                    remap()
                }
            }
        }
    }

    func toggleLock() {
        guard let m = month else { return }
        if local.unlocked.contains(where: { $0.isEqual(m) }) {
            local.unlocked.removeAll { $0.isEqual(m) }
            local.edit(BillsEditingEventLocked.shared)
        } else {
            local.unlocked.append(m)
        }
        local.balanceDraft = nil
        local.balanceError = false
        remap()
    }
}
