import SwiftUI
@preconcurrency import Shared

/// A bill card's sheet: its 12-month chart, and the amount field for a withholding or a bill being paid.
struct BillSheetState {
    let typeId: String
    let name: String
    /// "Now: AT&T"
    let nowLine: String?
    var labelName: String?
    var labelId: String?
    var points: [BillPoint] = []
    var heights: [Float?] = []
    var loading = true
    var error: String?
    /// The bar tapped; the last month at first.
    var selected = 11
    var stats = BillHistoryStats(average: "—", high: "—", low: "—")
    /// Index of the month the payee changed in → the new payee.
    var changes: [Int: String] = [:]
    let withholding: Bool
    /// "November 2026"
    let monthTitle: String
    var amountText: String
    var amountError = false
    var saving = false
    var removing = false
    /// A locked past month: the amount can't be changed here.
    var locked = false
    /// A bill whose labeled transaction has posted: its amount can't be typed over.
    var posted: Bool
    /// A bill amount typed in this month: it can be removed.
    var typed: Bool

    var editable: Bool { !locked && !posted }
    var caption: String? { points.indices.contains(selected) ? points[selected].caption() : nil }
}

/// Budgets › Bills' state (Android `BillsUiState`); the month's cards come from shared `BillMonth.content()`.
struct BillsUiState {
    var content: BillsContent?
    var loading = true
    var error: String?
    var sheet: BillSheetState?
    var labelPickerOpen = false
    var labels: [QsLabel] = []
    /// The "Balance before" field: typed but not saved, else the month's saved balance.
    var balanceText = ""
    var balanceError = false
    /// A past month: it has a lock, locked until tapped open.
    var lockable = false
    var locked = false
}

/// Bills (Android `BillsViewModel`): follows the Budgets month switcher.
@MainActor @Observable
final class BillsModel {
    private(set) var state = BillsUiState()

    private let repo: BillsRepository
    private let labelsRepo: LabelsRepository
    private let clock: AppClock
    private let toasts: ToastCenter
    private var month: Kotlinx_datetimeYearMonth?
    private var source: Loadable<BillMonth>?
    private var sheet: BillSheetState?
    private var picker = false
    private var balanceDraft: String?
    private var balanceError = false
    /// Past months unlocked by hand (they lock again next time Bills opens).
    private var unlocked: [Kotlinx_datetimeYearMonth] = []
    private var monthTask: Task<Void, Never>?

    init(app: AppContainer) {
        repo = app.repos.bills
        labelsRepo = app.repos.labels
        clock = app.repos.clock
        toasts = app.toasts
    }

    /// The month Budgets shows.
    func setMonth(_ m: Kotlinx_datetimeYearMonth) {
        if let month, month.isEqual(m) { return }
        month = m
        sheet = nil
        picker = false
        balanceDraft = nil
        balanceError = false
        monthTask?.cancel()
        watch(m)
        Task { [repo] in _ = try? await repo.refresh(month: m) }
    }

    /// Budgets went off screen (another tab, or a screen pushed on it).
    func stop() {
        monthTask?.cancel()
        monthTask = nil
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
            await flow.observe { [weak self] in
                self?.source = $0
                self?.remap()
            }
        }
    }

    private var isPast: Bool {
        guard let month else { return false }
        return MonthSteps.shared.isPast(month: month, today: clock.today())
    }

    private var isLocked: Bool { isPast && !unlocked.contains { $0.isEqual(month) } }

    private func remap() {
        var s = BillsUiState()
        let m = source?.value
        let err = source?.error?.readMessage
        s.loading = m == nil && err == nil
        s.error = m == nil ? err : nil
        s.content = m?.content()
        s.lockable = isPast
        s.locked = isLocked
        s.balanceText = balanceDraft ?? s.content?.balanceText ?? ""
        s.balanceError = balanceError
        s.labels = (labelsRepo.labels.value.value as? [QsLabel]) ?? []
        // The sheet follows its card (a new label shows at once).
        if var sh = sheet {
            if let card = m?.cards.first(where: { $0.typeId == sh.typeId }) {
                sh.labelName = card.labelName
                sh.labelId = card.labelId
                sh.posted = card.fromLabel
                sh.typed = card.manual
            }
            sh.locked = s.locked
            s.sheet = sh
        }
        s.labelPickerOpen = picker && s.sheet != nil
        state = s
    }

    // MARK: Actions

    func retry() { if let m = month { Task { [repo] in _ = try? await repo.refresh(month: m) } } }

    func open(_ typeId: String) {
        guard let m = month, let card = source?.value?.cards.first(where: { $0.typeId == typeId }) else { return }
        sheet = BillSheetState(
            typeId: typeId, name: card.name, nowLine: BillsDisplayKt.billNowLine(name: card.name, payee: card.payee),
            labelName: card.labelName, labelId: card.labelId, withholding: card.isWithholding, monthTitle: Formatters.shared.monthTitle(ym: m),
            amountText: card.amountInputText, posted: card.fromLabel, typed: card.manual
        )
        remap()
        Task { [repo] in
            let r = try? await repo.history(typeId: typeId, month: m)
            guard var s = self.sheet, s.typeId == typeId else { return }
            s.loading = false
            if let r, case .ok(let ok) = onEnum(of: r), let h = ok.value as? BillHistory {
                s.points = h.points
                s.heights = BillsDisplayKt.barHeights(h.points).map { ($0 as? NSNumber)?.floatValue }
                s.stats = h.stats()
                s.changes = Dictionary(uniqueKeysWithValues: BillsDisplayKt.payeeChanges(h.points).map { (Int(truncating: $0.key), $0.value.components(separatedBy: "→ ").last ?? $0.value) })
                s.selected = max(h.points.count - 1, 0)
            } else if let r, case .err(let e) = onEnum(of: r) {
                s.error = e.error.readMessage
            } else {
                s.error = AppErrorOffline.shared.readMessage
            }
            self.sheet = s
            self.remap()
        }
    }

    func closeSheet() {
        sheet = nil
        picker = false
        remap()
    }

    func selectBar(_ i: Int) {
        sheet?.selected = i
        remap()
    }

    func editAmount(_ text: String) {
        sheet?.amountText = text
        sheet?.amountError = false
        remap()
    }

    /// Saves the open card's amount for this month (withholding carries to the next month; a bill holds until it posts).
    func saveAmount() {
        guard let m = month, let s = state.sheet, s.editable, !s.saving else { return }
        guard let amount = BillsDisplayKt.billAmountInputCents(text: s.amountText)?.int64Value else {
            sheet?.amountError = true
            remap()
            return
        }
        sheet?.saving = true
        remap()
        Task { [repo] in
            let r = try? await repo.setAmount(typeId: s.typeId, month: m, amount: amount)
            if let r, case .ok = onEnum(of: r) { self.closeSheet(); return }
            self.sheet?.saving = false
            self.remap()
            self.toasts.show(Self.writeFailed(r))
        }
    }

    /// Removes this month's typed bill amount; the card shows "—" again.
    func removeAmount() {
        guard let m = month, let s = state.sheet, s.editable, s.typed else { return }
        sheet?.removing = true
        remap()
        Task { [repo] in
            let r = try? await repo.removeAmount(typeId: s.typeId, month: m)
            if let r, case .ok = onEnum(of: r) { self.closeSheet(); return }
            self.sheet?.removing = false
            self.remap()
            self.toasts.show(Self.writeFailed(r))
        }
    }

    func editBalance(_ text: String) {
        balanceDraft = text
        balanceError = false
        remap()
    }

    /// Saves "Balance before" (blank clears it); unchanged text saves nothing.
    func saveBalance() {
        guard let m = month, let draft = balanceDraft, let saved = source?.value else { return }
        switch onEnum(of: saved.balanceInput(draft: draft)) {
        case .invalid:
            balanceError = true
            remap()
        case .unchanged:
            balanceDraft = nil
            remap()
        case .save(let save):
            Task { [repo] in
                let r = try? await repo.setBalanceBefore(month: m, balance: save.amount)
                if let r, case .ok = onEnum(of: r) {
                    self.balanceDraft = nil
                    self.remap()
                } else {
                    self.toasts.show(Self.writeFailed(r))
                }
            }
        }
    }

    func toggleLock() {
        guard let m = month else { return }
        if unlocked.contains(where: { $0.isEqual(m) }) { unlocked.removeAll { $0.isEqual(m) } } else { unlocked.append(m) }
        balanceDraft = nil
        balanceError = false
        remap()
    }

    func openLabelPicker() {
        picker = true
        remap()
        Task { [labelsRepo] in
            _ = try? await labelsRepo.refresh()
            self.remap()
        }
    }

    func closeLabelPicker() {
        picker = false
        remap()
    }

    /// nil: no label.
    func pickLabel(_ id: String?) {
        guard let typeId = sheet?.typeId, let month else { return }
        picker = false
        remap()
        Task { [repo, month] in
            let r = try? await repo.setLabel(typeId: typeId, labelId: id, month: month)
            if let r, case .err(let e) = onEnum(of: r) { self.toasts.show(e.error.message) }
            _ = try? await repo.refresh(month: month)
        }
    }

    private static func writeFailed(_ r: ApiResult?) -> String {
        guard let r else { return AppErrorOffline.shared.message }
        if case .err(let e) = onEnum(of: r) { return e.error.message }
        return AppErrorOffline.shared.message
    }
}
