import SwiftUI
@preconcurrency import Shared

/// One Hide balances group (Android `Hideable`): masked, it was mapped with the mask only and never holds real text.
struct Masked<Value> {
    let value: Value
    let hidden: Bool
    /// Hide balances is on: the group has an Eye.
    let peekable: Bool

    init(hideBalances: Bool, peeking: Bool, _ map: (AmountVisibility) -> Value) {
        let v = HiddenAmounts.shared.visibility(hideBalances: KotlinBoolean(bool: hideBalances), peeking: peeking)
        value = map(v)
        hidden = v.isHidden
        peekable = hideBalances
    }
}

/// One stacked band per person; dollars at each whole year.
struct RetirementChartState {
    let x: [Double]
    let tops: [[Double]]
    let slots: [Int]
    let names: [String]
    let yMax: Double
    let yTicks: [ChartTick]
    let xTicks: [ChartTick]
    let xTicksLarge: [ChartTick]
    let markers: [(x: Double, value: Double, slot: Int, stop: Bool)]
    let readout: String
    let readoutSpoken: String
    let scrubReadouts: [String]
    let scrubSpoken: [String]
    let description: String
    let table: RetirementTable

    init(_ r: Retirement, settings: RetirementSettings, today: Kotlinx_datetimeYearMonth, visibility v: AmountVisibility) {
        let words = RetirementDisplay.shared
        let people = r.people
        let c = r.chart(today: today, settings: settings)
        let series = words.chartSeries(c: c, people: people, visibility: v)
        let axis = words.chartValueAxis(c: c, visibility: v)
        func years(_ gap: Int32) -> [ChartTick] {
            words.chartYearTicks(c: c, minGapYears: gap).map { ChartTick(value: $0.doubleValue, label: "\($0.intValue)") }
        }
        x = c.years.map(\.doubleValue)
        tops = series.topCents.map { $0.map { $0.doubleValue / 100 } }
        slots = people.map { Int($0.position) }
        names = people.map(\.name)
        yMax = Double(axis.max) / 100
        yTicks = axis.ticks.map { ChartTick(value: Double($0.value) / 100, label: $0.label) }
        xTicks = years(10)
        xTicksLarge = years(25)
        markers = series.markers.map { ($0.year, Double($0.value) / 100, Int($0.position), $0.stop) }
        readout = words.chartReadout(c: c, people: people, visibility: v)
        readoutSpoken = words.chartReadoutSpoken(c: c, people: people, visibility: v)
        scrubReadouts = series.scrubReadouts
        scrubSpoken = series.scrubSpoken
        description = words.chartDescription(c: c, people: people, visibility: v)
        table = words.chartTable(c: c, people: people, visibility: v)
    }
}

struct RetirementPersonState: Identifiable {
    let id: String
    let slot: Int
    let card: RetirementPersonCard
    /// Each phase as a share of the longest person's span, so both lanes line up.
    let lane: RetirementLane
    /// Under Balance today when it syncs: "Synced 3 hours ago · 2 accounts" / "Vanguard needs re-auth" (no amounts).
    var caption: RetirementBalanceCaption? = nil
    /// VoiceOver for the Balance today row ("…, synced 3 hours ago from 2 accounts. Open"); masked like the card.
    var balanceDescription: String
}

struct RetirementDockState {
    let income: RetirementIncome
    let roiBeforeBp: Int32
    let roiAfterBp: Int32
    /// "7% · 5%" (the collapsed Returns row at large text).
    let returnsSummary: String
}

/// Retirement's screen state (Android `RetirementUiState`), already formatted by the shared display code.
struct RetirementUiState {
    var loading = false
    var error: String?
    var staleError: String?
    /// Loaded, nobody yet: the empty card (no chart, no dock).
    var empty = false
    var chart: Masked<RetirementChartState>?
    var people: [(id: String, person: Masked<RetirementPersonState>)] = []
    /// Two people only.
    var together: Masked<RetirementTogether>?
    var dock: Masked<RetirementDockState>?
    var canAddPerson = true
    /// "Reset returns to 7% / 5%", when they aren't.
    var resetReturnsText: String?
    var returnsExpanded = false
    var showTable = false
    var sheet: (any RetirementSheetUi)?
    /// The Balance sheet's linked-accounts model (with `sheet` = Balance): order, notes, accounts.
    var balance: RetirementBalanceSheet?
    var confirmDelete: RetirementDeleteText?

    /// What the screen holds by itself: a slider being dragged, what's open, what's peeking.
    struct Local {
        var roiBeforeBp: Int32?
        var roiAfterBp: Int32?
        var returnsExpanded = false
        var showTable = false
        var sheet: (any RetirementSheet)?
        var confirmDeleteId: String?
        var hideBalances = false
        var peeking: (any RetirementPeek)?
        /// This screen asked for a Plaid Fix (its "Opening Plaid…" shows here).
        var fixing = false

        func isPeeking(_ group: any RetirementPeek) -> Bool { (peeking as? NSObject)?.isEqual(group) ?? false }

        func settings(_ s: RetirementSettings) -> RetirementSettings {
            RetirementSettings(roiBeforeBp: roiBeforeBp ?? s.roiBeforeBp, roiAfterBp: roiAfterBp ?? s.roiAfterBp, taxRateBp: s.taxRateBp)
        }
    }

    static var defaultSettings: RetirementSettings {
        let m = RetirementMath.shared
        return RetirementSettings(roiBeforeBp: m.DEFAULT_ROI_BEFORE_BP, roiAfterBp: m.DEFAULT_ROI_AFTER_BP, taxRateBp: m.DEFAULT_TAX_BP)
    }

    /// Pure mapper (Android `retirementUiState`). `canEdit`: the family's owner (links accounts, fixes banks); `ownerName`
    /// for members' lines; `now` for "synced 3 hours ago".
    static func map(
        _ r: Retirement?, error: String?, today: Kotlinx_datetimeYearMonth, zone: Kotlinx_datetimeTimeZone, local: Local = Local(),
        canEdit: Bool, ownerName: String, now: KotlinInstant
    ) -> RetirementUiState {
        var s = RetirementUiState()
        guard let r else {
            s.loading = error == nil
            s.error = error
            return s
        }
        let words = RetirementDisplay.shared
        let links = RetirementBalanceDisplay.shared
        s.staleError = error
        s.canAddPerson = r.canAddPerson
        s.returnsExpanded = local.returnsExpanded
        s.showTable = local.showTable
        guard !r.people.isEmpty else {
            s.empty = true
            return s
        }
        let settings = local.settings(r.settings)
        let h = r.household(today: today, settings: settings)
        let lanes = RetirementScreenDisplay.shared.lanes(h: h)
        func masked<V>(_ group: any RetirementPeek, _ map: (AmountVisibility) -> V) -> Masked<V> {
            Masked(hideBalances: local.hideBalances, peeking: local.isPeeking(group), map)
        }
        s.chart = masked(RetirementPeekChart.shared) { RetirementChartState(r, settings: settings, today: today, visibility: $0) }
        s.people = r.people.enumerated().map { i, p in
            (p.id, masked(RetirementPeekPerson(personId: p.id)) { v in
                RetirementPersonState(
                    id: p.id, slot: Int(p.position), card: words.personCard(p: p, r: h.people[i], today: today, zone: zone, visibility: v), lane: lanes[i],
                    caption: links.caption(r: r, p: p, now: now, zone: zone),
                    balanceDescription: links.cardDescription(r: r, p: p, now: now, zone: zone, visibility: v)
                )
            })
        }
        if r.people.count > 1 {
            s.together = masked(RetirementPeekTogether.shared) { words.together(people: r.people, h: h, visibility: $0)! }
        }
        s.dock = masked(RetirementPeekDock.shared) { v in
            RetirementDockState(
                income: words.income(h: h, settings: settings, visibility: v)!, roiBeforeBp: settings.roiBeforeBp, roiAfterBp: settings.roiAfterBp,
                returnsSummary: words.returnsSummary(s: settings)
            )
        }
        if RetirementScreenDisplay.shared.returnsChanged(s: r.settings) {
            let d = defaultSettings
            s.resetReturnsText = "Reset returns to \(words.percent(bp: d.roiBeforeBp)) / \(words.percent(bp: d.roiAfterBp))"
        }
        s.sheet = local.sheet.flatMap { sheet -> (any RetirementSheetUi)? in
            let ui = RetirementSheetsKt.retirementSheetUi(
                sheet: sheet, r: r, settings: settings, today: today, zone: zone, hideBalances: KotlinBoolean(bool: local.hideBalances), peeking: local.peeking
            )
            // Person settings: "Balance today"'s suffix ("· synced 3 hours ago"); the amount keeps the card's mask.
            if let settingsUi = ui as? RetirementSheetUiSettings, let open = sheet as? RetirementSheetSettings, let p = r.person(id: open.personId) {
                return links.settingsWithSuffix(settings: settingsUi, p: p, now: now, zone: zone)
            }
            return ui
        }
        s.balance = (local.sheet as? RetirementSheetBalance).flatMap {
            links.sheet(r: r, personId: $0.personId, canEdit: canEdit, ownerName: ownerName, now: now, zone: zone)
        }
        // Reaching Delete isn't a reveal: masked whenever Hide balances is on (it has no Eye).
        s.confirmDelete = local.confirmDeleteId.flatMap {
            RetirementSheetsKt.retirementDeleteText(
                r: r, settings: settings, id: $0, today: today,
                visibility: HiddenAmounts.shared.visibility(hideBalances: KotlinBoolean(bool: local.hideBalances), peeking: false)
            )
        }
        return s
    }
}

/// Retirement (Android `RetirementViewModel`): the chart, person cards and the dock. Slider drags recompute on device and
/// save on release (no Undo). Tap-save editors share one Undo for the whole settings visit. Hide balances: one group
/// peeks at a time. The Balance sheet links accounts (owner only; optimistic in the repository, a toast with Undo for a
/// move or a balance typed in again) and fixes a paused bank through the app's Plaid flow.
@MainActor @Observable
final class RetirementModel {
    private(set) var state = RetirementUiState()

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let prefs: AppPreferences
    private let plaid: PlaidLinkController
    private let zone = Kotlinx_datetimeTimeZone.companion.currentSystemDefault()
    private var source: Loadable<Retirement>
    private var local = RetirementUiState.Local()
    /// The person as they were when the first tap-save editor opened (Undo restores that).
    private var visit: (personId: String, before: RetirementPersonDraft)?
    /// Person saves still on their way (a visit's Undo waits for them).
    private var pendingSaves: [UUID: Task<Void, Never>] = [:]
    private var peekTimer: Task<Void, Never>?

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        prefs = app.prefs
        plaid = app.plaid
        source = app.repos.retirement.retirement.value
        local.hideBalances = app.prefs.hideBalances
        remap()
    }

    func run() async {
        retry()
        // Owner-only controls (ticks, Fix) stay off until `me` says who this is.
        if repos.session.me.value.value == nil { Task { [repos] in _ = try? await repos.session.refreshMe() } }
        let me = Task { await repos.session.me.observe { [weak self] _ in self?.remap() } }
        await repos.retirement.retirement.observe { [weak self] in
            self?.source = $0
            self?.remap()
        }
        me.cancel()
    }

    func retry() { Task { [repos] in _ = try? await repos.retirement.refresh() } }

    private var today: Kotlinx_datetimeYearMonth { repos.clock.currentMonth() }
    private var settings: RetirementSettings? { source.value?.settings }

    private func remap() {
        state = RetirementUiState.map(
            source.value, error: source.error?.readMessage, today: today, zone: zone, local: local,
            canEdit: canEdit, ownerName: repos.session.me.value.value?.familyOwnerName ?? Self.ownerFallback, now: repos.clock.now()
        )
    }

    /// Only the family's owner links accounts and fixes banks (all off while `me` loads).
    private var canEdit: Bool { repos.session.me.value.value.map { FamilyCapabilities.companion.of(me: $0).canManageBanks } ?? false }

    /// A member's sheet names the owner; `me` always carries it, this is only a fallback.
    private static let ownerFallback = "the family's owner"

    private func update(_ change: (inout RetirementUiState.Local) -> Void) {
        change(&local)
        remap()
    }

    // MARK: Returns, tax, table

    func dragReturn(before bp: Int32) { update { $0.roiBeforeBp = bp } }
    func dragReturn(after bp: Int32) { update { $0.roiAfterBp = bp } }
    func toggleReturns() { update { $0.returnsExpanded.toggle() } }
    func toggleTable() { update { $0.showTable.toggle() } }

    func releaseReturns() {
        let drag = (local.roiBeforeBp, local.roiAfterBp)
        guard drag.0 != nil || drag.1 != nil, let current = settings else { return }
        let wanted = local.settings(current)
        // VoiceOver hears what the new returns pay (masked: only the slider's own value).
        if let dock = state.dock, !dock.hidden { UIAccessibility.post(notification: .announcement, argument: dock.value.income.liveDescription) }
        Task {
            _ = await write { [repos] in try await repos.retirement.updateSettings(settings: wanted) }
            // Drop the drag once the repository holds it (or rolled back), unless a newer drag replaced it.
            if (local.roiBeforeBp, local.roiAfterBp) == drag { update { $0.roiBeforeBp = nil; $0.roiAfterBp = nil } }
        }
    }

    func resetReturns() {
        let d = RetirementUiState.defaultSettings
        saveSettings { RetirementSettings(roiBeforeBp: d.roiBeforeBp, roiAfterBp: d.roiAfterBp, taxRateBp: $0.taxRateBp) }
    }

    func openTax() { show(RetirementSheetTax.shared) }

    func pickTax(_ bp: Int32) {
        saveSettings { RetirementSettings(roiBeforeBp: $0.roiBeforeBp, roiAfterBp: $0.roiAfterBp, taxRateBp: bp) }
        show(nil)
    }

    func typeTax() {
        show(RetirementSheetTaxOther(text: RetirementInput.shared.percentText(bp: (settings ?? RetirementUiState.defaultSettings).taxRateBp), error: nil))
    }

    func editTax(_ text: String) { show(RetirementSheetTaxOther(text: text, error: nil)) }

    func saveTax() {
        guard let sheet = local.sheet as? RetirementSheetTaxOther else { return }
        let max = RetirementMath.shared.TAX_MAX_BP
        guard let bp = RetirementInput.shared.parsePercent(text: sheet.text, maxBp: max, blankIsZero: false) else {
            return show(RetirementSheetTaxOther(text: sheet.text, error: RetirementInput.shared.percentProblem(maxBp: max)))
        }
        pickTax(bp.int32Value)
    }

    private func saveSettings(_ change: (RetirementSettings) -> RetirementSettings) {
        guard let current = settings else { return }
        let wanted = change(current)
        Task { _ = await write { [repos] in try await repos.retirement.updateSettings(settings: wanted) } }
    }

    // MARK: Sheets

    private func show(_ sheet: (any RetirementSheet)?) { update { $0.sheet = sheet } }
    private func person(_ id: String) -> RetirementPerson? { repos.retirement.person(id: id) }
    /// The person whose answer is being edited.
    private var editing: RetirementPerson? { local.sheet?.editorOf.flatMap(person) }

    /// The card's balance row: the editor in one tap.
    func openBalance(_ id: String) { openBalance(id, fromSettings: false) }

    private func openBalance(_ id: String, fromSettings: Bool) {
        guard let p = person(id) else { return }
        show(RetirementSheetBalance(personId: id, text: RetirementInput.shared.amountText(m: p.balance), fromSettings: fromSettings, error: nil))
    }

    func openSettings(_ id: String) { show(RetirementSheetSettings(personId: id)) }

    func openField(_ id: String, _ field: RetirementField) {
        guard let p = person(id) else { return }
        let sheet: any RetirementSheet = switch field {
        case .balance: RetirementSheetBalance(personId: id, text: RetirementInput.shared.amountText(m: p.balance), fromSettings: true, error: nil)
        case .name: RetirementSheetName(personId: id, text: p.name, error: nil)
        case .birth: RetirementSheetBirth(personId: id)
        case .pay: RetirementSheetPay(personId: id, form: RetirementPayForm.companion.from(d: p.toDraft()))
        case .stop: RetirementSheetStop(personId: id, year: nil)
        case .withdrawalAge: RetirementSheetWithdrawalAge(personId: id)
        case .years: RetirementSheetYears(personId: id)
        }
        // One visit per settings sheet: a second tap-save editor joins the first.
        if sheet.tapSaves, visit?.personId != id { visit = (id, p.toDraft()) }
        show(sheet)
    }

    /// Close (✕): an editor goes back to the person's settings; settings (or anything else) closes and ends the visit.
    func closeSheet() { if local.sheet?.editorOf != nil { backToSettings() } else { dismissAll() } }

    /// Swiped down: the sheet goes (it can't slide away and come back), and the visit ends.
    func dismissAll() {
        show(nil)
        endVisit()
    }

    private func backToSettings() {
        if let id = local.sheet?.editorOf { openSettings(id) } else { dismissAll() }
    }

    /// One Undo for everything a tap-save visit changed, after its saves finish (a failed one rolled back by then).
    private func endVisit() {
        guard let visit else { return }
        self.visit = nil
        let saves = Array(pendingSaves.values)
        Task {
            for s in saves { await s.value }
            guard let p = person(visit.personId) else { return }
            let now = p.toDraft()
            guard !now.withTapFieldsOf(other: visit.before).isEqual(now) else { return }
            toasts.show(RetirementDisplay.shared.visitMessage(name: p.name, before: visit.before, now: now)) { [weak self] in
                // Only the tap-save fields: a name, pay or balance saved in the same visit stays.
                self?.save(visit.personId) { $0.withTapFieldsOf(other: visit.before) }
            }
        }
    }

    // MARK: Linked accounts

    /// A Balance sheet checkbox: ticking links the account to that person (moving it from the other one), unticking
    /// unlinks. Optimistic in the repository (the total and the sheet's state change at once); a move or a balance typed
    /// in again says so with Undo; a failure rolls back, refetches and says why.
    func toggleAccount(_ accountId: String, _ checked: Bool) {
        guard canEdit, let personId = (local.sheet as? RetirementSheetBalance)?.personId else { return }
        Task {
            let r = try? await (checked
                ? repos.retirement.link(personId: personId, accountId: accountId)
                : repos.retirement.unlink(personId: personId, accountId: accountId))
            syncBalanceText(personId)
            guard let r, case .ok(let ok) = onEnum(of: r), let change = ok.value as? RetirementLinkChange else {
                return fail(r)
            }
            guard let after = repos.retirement.retirement.value.value else { return }
            if let outcome = RetirementBalanceDisplay.shared.linkOutcome(after: after, personId: personId, accountId: accountId, linked: checked, change: change) {
                showNotice(outcome)
            }
        }
    }

    /// A link outcome as a toast, with Undo when it has one (also the Add person wizard's notice, shown here after it closes).
    func showNotice(_ outcome: RetirementLinkOutcome) {
        toasts.show(outcome.text, undo: outcome.undo.map { undo in { [weak self] in self?.relink(undo) } })
    }

    /// Undo: count the account for that person again (never an older typed balance, plan Q7).
    private func relink(_ undo: RetirementUndo) {
        // The person was deleted since: nothing to link back to (a write would only 404).
        guard canEdit, person(undo.personId) != nil else { return }
        Task {
            let r = try? await repos.retirement.link(personId: undo.personId, accountId: undo.accountId)
            syncBalanceText(undo.personId)
            if let r, case .ok = onEnum(of: r) { return }
            fail(r)
        }
    }

    /// Paused for re-auth: "Fix Vanguard" opens Plaid's update mode (the app's flow, as on Accounts).
    func fix(_ itemId: String) {
        guard canEdit else { return }
        update { $0.fixing = true }
        plaid.fix(itemId)
    }

    /// This screen's Fix is creating a link token ("Opening Plaid…").
    var fixPreparing: Bool {
        guard local.fixing, case .fix? = plaid.preparing else { return false }
        return true
    }

    /// A bank was fixed: the next read shows the person Linked again once it synced.
    func bankFixed() {
        update { $0.fixing = false }
        retry()
    }

    /// The open Balance sheet's field shows the balance as it is now (prefilled after a link change).
    private func syncBalanceText(_ personId: String) {
        guard let s = local.sheet as? RetirementSheetBalance, s.personId == personId, let p = person(personId) else { return }
        show(RetirementSheetBalance(personId: personId, text: RetirementInput.shared.amountText(m: p.balance), fromSettings: s.fromSettings, error: nil))
    }

    private func fail(_ r: ApiResult?) {
        let error: AppError = if let r, case .err(let e) = onEnum(of: r) { e.error } else { AppErrorOffline.shared }
        toasts.show(error.writeMessage)
    }

    // MARK: Typed editors (Save)

    func editBalance(_ text: String) {
        guard let s = local.sheet as? RetirementSheetBalance else { return }
        show(RetirementSheetBalance(personId: s.personId, text: text, fromSettings: s.fromSettings, error: nil))
    }

    func saveBalance() {
        guard let s = local.sheet as? RetirementSheetBalance else { return }
        guard let cents = RetirementInput.shared.parseAmountCents(text: s.text) else {
            return show(RetirementSheetBalance(personId: s.personId, text: s.text, fromSettings: s.fromSettings, error: RetirementInput.shared.AMOUNT_PROBLEM))
        }
        if s.fromSettings { backToSettings() } else { show(nil) }
        Task { _ = await write { [repos] in try await repos.retirement.setBalance(id: s.personId, balance: cents.int64Value) } }
    }

    func editName(_ text: String) {
        guard let s = local.sheet as? RetirementSheetName else { return }
        show(RetirementSheetName(personId: s.personId, text: text, error: nil))
    }

    func saveName() {
        guard let s = local.sheet as? RetirementSheetName, let p = person(s.personId) else { return }
        if let problem = RetirementMath.shared.problem(d: p.toDraft().withName(name: s.text), today: today) {
            return show(RetirementSheetName(personId: s.personId, text: s.text, error: problem))
        }
        backToSettings()
        save(s.personId) { $0.withName(name: s.text) }
    }

    func editPay(_ form: RetirementPayForm) {
        guard let s = local.sheet as? RetirementSheetPay else { return }
        show(RetirementSheetPay(personId: s.personId, form: form))
    }

    func savePay() {
        guard let s = local.sheet as? RetirementSheetPay else { return }
        let checked = s.form.validate()
        guard let pay = checked.second else {
            if let form = checked.first { editPay(form) }
            return
        }
        backToSettings()
        save(s.personId) { pay.applyTo(d: $0) }
    }

    // MARK: Tap-save editors

    func pickBirth(_ month: Kotlinx_datetimeYearMonth) {
        guard let p = editing else { return }
        save(p.id) { $0.withBirth(month: month) }
        // Withdrawals now land before the stop month: stay for the one-tap fix; otherwise back to settings.
        let moved = p.toDraft().withBirth(month: month).asPerson(position: p.position, balanceUpdatedAt: p.balanceUpdatedAt)
        if RetirementInput.shared.withdrawalFixAge(p: moved, today: today) == nil { backToSettings() }
    }

    func fixWithdrawalAge() {
        guard let p = editing else { return }
        if let age = RetirementInput.shared.withdrawalFixAge(p: p, today: today) { save(p.id) { $0.withWithdrawalAge(age: age.int32Value) } }
        backToSettings()
    }

    func pickStop(_ month: Kotlinx_datetimeYearMonth) {
        guard let p = editing else { return }
        save(p.id) { $0.withStop(month: month) }
        backToSettings()
    }

    /// Withdrawals a year later, and the grid on the year the new latest month is in.
    func workLonger() {
        guard let p = editing, RetirementScreenDisplay.shared.canWorkLonger(p: p) else { return }
        let age = p.withdrawalAge + 1
        save(p.id) { $0.withWithdrawalAge(age: age) }
        show(RetirementSheetStop(personId: p.id, year: KotlinInt(int: RetirementMath.shared.turns(birth: p.birthMonth, age: age).year)))
    }

    func stepWithdrawalAge(_ delta: Int32) {
        guard let p = editing else { return }
        save(p.id) { $0.withWithdrawalAge(age: $0.withdrawalAge + delta) }
    }

    func setYears(_ years: Int32) {
        guard let p = editing else { return }
        save(p.id) { $0.withYears(years: years) }
    }

    // MARK: Delete

    func askDelete() { if let s = local.sheet as? RetirementSheetSettings { update { $0.confirmDeleteId = s.personId } } }
    func dismissDelete() { update { $0.confirmDeleteId = nil } }

    func confirmDeletion() {
        guard let id = local.confirmDeleteId else { return }
        visit = nil
        update { $0.confirmDeleteId = nil; $0.sheet = nil }
        Task { _ = await write { [repos] in try await repos.retirement.deletePerson(id: id) } }
    }

    // MARK: Hide balances

    func togglePeek(_ group: any RetirementPeek) {
        peekTimer?.cancel()
        update { $0.peeking = $0.isPeeking(group) ? nil : group }
        guard local.peeking != nil else { return }
        peekTimer = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(HiddenAmounts.shared.PEEK_MILLIS))
            guard !Task.isCancelled else { return }
            self?.maskAll()
        }
    }

    /// Background, leaving the screen: everything masks again.
    func maskAll() {
        peekTimer?.cancel()
        if local.peeking != nil { update { $0.peeking = nil } }
    }

    // MARK: Writes

    /// A one-tap change: optimistic in the repository; a failure rolls back and says so.
    private func save(_ id: String, _ change: (RetirementPersonDraft) -> RetirementPersonDraft) {
        // Deleted since (an old Undo): nothing to change.
        guard let before = person(id)?.toDraft() else { return }
        let draft = change(before)
        guard !draft.isEqual(before) else { return }
        let key = UUID()
        pendingSaves[key] = Task {
            _ = await write { [repos] in try await repos.retirement.updatePerson(id: id, draft: draft) }
            pendingSaves[key] = nil
        }
    }

    private func write(_ call: @MainActor () async throws -> ApiResult) async -> Bool {
        let r = try? await call()
        if let r, case .ok = onEnum(of: r) { return true }
        let error: AppError = if let r, case .err(let e) = onEnum(of: r) { e.error } else { AppErrorOffline.shared }
        toasts.show(error.writeMessage)
        return false
    }
}
