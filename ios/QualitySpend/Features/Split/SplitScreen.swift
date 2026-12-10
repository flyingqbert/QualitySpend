import SwiftUI
@preconcurrency import Shared

/// Opens the Split editor for a transaction.
struct SplitRoute: Hashable {
    let id: String
}

/// One editable line. `key` is stable across edits.
struct SplitLine: Equatable {
    let key: Int
    var categoryId: String?
    var amountText: String
    var categoryError = false
    var amountError = false
}

/// Split (Android `SplitViewModel`, m-split): Target $64.19 → Household $38.20 / Kids & school $25.99, a live balance,
/// and the server's SplitMismatch shown by the balance. A new split starts with the current category for the full
/// amount plus an empty line that fills in whatever is left (until you type in it).
@MainActor @Observable
final class SplitModel {
    let id: String
    private(set) var txn: QsTransaction?
    private(set) var categories: [QsCategory] = []
    private(set) var labels: [QsLabel] = []
    private(set) var accounts: [Account] = []
    var lines: [SplitLine] = []
    /// The line that takes the remainder until the person types in it.
    private var autoKey: Int?
    private var nextKey = 0
    var pickerFor: Int?
    private(set) var error: String?
    private(set) var saving = false
    private(set) var done = false
    private(set) var loadError: String?

    private let repos: SharedRepositories
    private let toasts: ToastCenter

    init(app: AppContainer, id: String) {
        self.id = id
        repos = app.repos
        toasts = app.toasts
        categories = (repos.categories.categories.value.value as? [QsCategory]) ?? []
        labels = (repos.labels.labels.value.value as? [QsLabel]) ?? []
        accounts = ((repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts)
    }

    var total: Int64 { txn?.amount ?? 0 }
    var balance: SplitBalance { SplitText.shared.balance(totalCents: total, lineTexts: lines.map(\.amountText)) }
    var wasSplit: Bool { txn?.isSplit ?? false }
    var canSave: Bool {
        !lines.isEmpty && balance.fullyAllocated && lines.allSatisfy { $0.categoryId != nil && SplitText.shared.cents(text: $0.amountText) != nil }
    }
    func name(of categoryId: String?) -> String? { categoryId.flatMap { id in categories.first { $0.id == id }?.name } }

    func run() async {
        load()
        Task { [repos] in _ = try? await repos.categories.refresh() }
        async let t: Void = observeTransaction()
        async let c: Void = repos.categories.categories.observe { [weak self] in self?.categories = ($0.value as? [QsCategory]) ?? [] }
        async let l: Void = repos.labels.labels.observe { [weak self] in self?.labels = ($0.value as? [QsLabel]) ?? [] }
        _ = await (t, c, l)
    }

    func retry() { load() }

    private func observeTransaction() async {
        for await value in repos.transactions.observe(id: id) {
            txn = value
            if let value, lines.isEmpty { start(from: value) }
        }
    }

    private func load() {
        loadError = nil
        Task { [repos, id] in
            if let r = try? await repos.transactions.get(id: id), case .err(let e) = onEnum(of: r), txn == nil { loadError = e.error.readMessage }
        }
    }

    private func start(from t: QsTransaction) {
        if t.isSplit {
            lines = t.splits.enumerated().map { SplitLine(key: $0.offset, categoryId: $0.element.categoryId, amountText: SplitText.shared.plain(cents: $0.element.amount)) }
            autoKey = nil
            nextKey = lines.count
        } else {
            lines = [SplitLine(key: 0, categoryId: t.categoryId, amountText: SplitText.shared.plain(cents: t.amount)), SplitLine(key: 1, categoryId: nil, amountText: "0.00")]
            autoKey = 1
            nextKey = 2
        }
    }

    func pick(_ categoryId: String?) {
        guard let i = pickerFor, lines.indices.contains(i) else { return }
        pickerFor = nil
        lines[i].categoryId = categoryId
        lines[i].categoryError = false
        error = nil
    }

    func editAmount(_ index: Int, _ text: String) {
        guard lines.indices.contains(index) else { return }
        lines[index].amountText = text
        lines[index].amountError = false
        // Typing in the auto line makes it manual.
        if autoKey == lines[index].key { autoKey = nil }
        error = nil
        rebalance()
    }

    private func rebalance() {
        guard let autoKey, let i = lines.firstIndex(where: { $0.key == autoKey }) else {
            autoKey = nil
            return
        }
        lines[i].amountText = SplitText.shared.autoAmount(totalCents: total, otherLineTexts: lines.filter { $0.key != autoKey }.map(\.amountText))
    }

    func addLine() {
        let line = SplitLine(key: nextKey, categoryId: nil, amountText: SplitText.shared.autoAmount(totalCents: total, otherLineTexts: lines.map(\.amountText)))
        lines.append(line)
        autoKey = line.key
        nextKey += 1
        error = nil
    }

    /// Removing one of the last two lines leaves nothing to split: same as Remove split (or just closes a new one).
    func removeLine(_ index: Int) {
        if lines.count > 2 {
            lines.remove(at: index)
            error = nil
            rebalance()
        } else if wasSplit {
            removeSplit()
        } else {
            done = true
        }
    }

    func toggleLabel(_ labelId: String) {
        guard let t = txn else { return }
        let ids = t.labelIds.contains(labelId) ? t.labelIds.filter { $0 != labelId } : t.labelIds + [labelId]
        Task { [repos] in
            if let r = try? await repos.transactions.setLabels(id: t.id, labelIds: ids), case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    func save() {
        guard !saving else { return }
        for i in lines.indices {
            lines[i].categoryError = lines[i].categoryId == nil
            lines[i].amountError = SplitText.shared.cents(text: lines[i].amountText) == nil
        }
        if lines.contains(where: \.categoryError) { error = "Choose a category for every line."; return }
        if lines.contains(where: \.amountError) { error = "Enter an amount like 25.99."; return }
        let typed = lines
        saving = true
        error = nil
        Task { [repos, id] in
            let (r, splits) = await Self.saveSplits(repos.transactions, id: id, typed: typed)
            saving = false
            guard let r else { return }
            switch onEnum(of: r) {
            case .ok:
                let summary = splits.map { "\(repos.categories.nameOf(id: $0.categoryId)) \(Formatters.shared.money(cents: $0.amount))" }.joined(separator: " / ")
                done = true
                toasts.show("Split saved: \(summary).")
            case .err(let e):
                // SplitMismatch is a validation problem: show it by the balance, not just in a toast.
                if e.error is AppErrorSplitMismatch { error = e.error.message } else { toasts.show(e.error.writeMessage) }
            }
        }
    }

    /// Builds and sends the lines off the main actor (Kotlin objects aren't Sendable).
    nonisolated private static func saveSplits(_ repo: TransactionsRepository, id: String, typed: [SplitLine]) async -> (ApiResult?, [Split]) {
        let splits = typed.map { SplitText.shared.line(categoryId: $0.categoryId ?? "", amountText: $0.amountText) }
        return (try? await repo.setSplits(id: id, splits: splits), splits)
    }

    func removeSplit() {
        let previous = txn
        saving = true
        Task { [repos, id, toasts] in
            let r = try? await repos.transactions.setSplits(id: id, splits: [])
            saving = false
            guard let r else { return }
            switch onEnum(of: r) {
            case .ok:
                done = true
                // The screen closes with this toast; Undo restores on its own.
                toasts.show("Split removed.", undo: previous.map { p in { Task { _ = try? await repos.transactions.restore(previous: p) } } })
            case .err(let e):
                toasts.show(e.error.writeMessage)
            }
        }
    }
}

struct SplitRouteView: View {
    let id: String
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: SplitModel?

    var body: some View {
        Group {
            if let model {
                SplitScreen(model: model, onBack: { dismiss() })
                    .task { await model.run() }
                    .onChange(of: model.done) { if model.done { dismiss() } }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = SplitModel(app: app, id: id) } }
        .toolbar(.hidden, for: .navigationBar)
    }
}

/// m-split.
struct SplitScreen: View {
    @Bindable var model: SplitModel
    let onBack: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Split", onBack: onBack, backLabel: "Back to transaction")
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.l) {
                    if let err = model.loadError {
                        ErrorState(message: err, onRetry: model.retry)
                    } else if let t = model.txn, !model.lines.isEmpty {
                        content(t)
                    } else {
                        SkeletonList(rows: 3)
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.xl)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .qsScreenBackground()
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if model.txn != nil && model.loadError == nil {
                QsPrimaryButton(text: "Save split", icon: .check, loading: model.saving, loadingText: "Saving…", action: model.save)
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.vertical, QsSpacing.m)
                    .background(QsColors.surface)
                    .overlay(alignment: .top) { QsDivider() }
                    .qsToastsStayAbove()
            }
        }
        .sheet(isPresented: Binding(get: { model.pickerFor != nil }, set: { if !$0 { model.pickerFor = nil } })) {
            let i = model.pickerFor ?? 0
            let options = CategoryOptionsKt.categoryOptions(categories: model.categories, selectedId: model.lines[safe: i]?.categoryId, suggestedId: nil, includeUncategorized: false)
            PickerSheet(title: "Category for line \(i + 1)", options: options.map { CategoryPickOption($0) }, onClose: { model.pickerFor = nil }) { model.pick($0.id) }
        }
    }

    @ViewBuilder private func content(_ t: QsTransaction) -> some View {
        QsCard {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline, spacing: QsSpacing.m) {
                    Text(t.merchant).qsStyle(QsType.detailTitle).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                    MoneyText(text: Formatters.shared.money(cents: t.amount), style: QsType.detailTitle)
                }
                let account = model.accounts.first { $0.id == t.accountId }?.displayName
                Text([Formatters.shared.weekdayDate(d: t.date), account].compactMap { $0 }.joined(separator: " · ")).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
            }
            .accessibilityElement(children: .combine)
        }
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            FieldLabel(text: "Split across categories").accessibilityAddTraits(.isHeader)
            QsListCard {
                ForEach(Array(model.lines.enumerated()), id: \.element.key) { i, line in
                    SplitLineRow(number: i + 1, line: line, categoryName: model.name(of: line.categoryId),
                                 onPick: { model.pickerFor = i }, onAmount: { model.editAmount(i, $0) }, onRemove: { model.removeLine(i) },
                                 onDone: { if model.canSave { model.save() } })
                    if i < model.lines.count - 1 { QsDivider() }
                }
            }
            BalanceRow(model: model, amount: Formatters.shared.money(cents: t.amount))
            HStack {
                QsTextButton(text: "Add split line", icon: .plus, action: model.addLine)
                Spacer()
                if model.wasSplit { QsTextButton(text: "Remove split", muted: true, action: model.removeSplit) }
            }
        }
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            FieldLabel(text: "Labels").accessibilityAddTraits(.isHeader)
            ChipFlow(spacing: QsSpacing.s) {
                ForEach(model.labels, id: \.id) { l in
                    QsToggleChip(text: l.name, checked: t.labelIds.contains(l.id)) { _ in model.toggleLabel(l.id) }
                }
            }
        }
    }
}

private struct SplitLineRow: View {
    let number: Int
    let line: SplitLine
    let categoryName: String?
    let onPick: () -> Void
    let onAmount: (String) -> Void
    let onRemove: () -> Void
    let onDone: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isLargeFontScale ? AnyLayout(VStackLayout(alignment: .leading, spacing: QsSpacing.m)) : AnyLayout(HStackLayout(alignment: .top, spacing: QsSpacing.s))
        layout {
            VStack(alignment: .leading, spacing: 6) {
                FieldLabel(text: "Category \(number)")
                Button(action: onPick) {
                    HStack {
                        Text(categoryName ?? "Choose category").qsStyle(QsType.body).foregroundStyle(categoryName == nil ? QsColors.muted : QsColors.ink)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        QsIconView(.chevronDown, size: 18).foregroundStyle(QsColors.muted)
                    }
                    .padding(.horizontal, QsSpacing.m)
                    .frame(minHeight: QsSpacing.touchTarget)
                    .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
                    .overlay {
                        RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(line.categoryError ? QsColors.ink : QsColors.hairline, lineWidth: line.categoryError ? 2 : 1)
                    }
                }
                .buttonStyle(QsPressStyle())
                .accessibilityLabel("Category \(number)")
                .accessibilityValue(categoryName ?? "Choose category")
                if line.categoryError { FieldError(text: "Choose a category") }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            HStack(alignment: .bottom, spacing: QsSpacing.s) {
                QsTextField(label: "Amount", text: Binding(get: { line.amountText }, set: { onAmount($0) }), placeholder: "0.00",
                            error: line.amountError ? "Enter an amount like 25.99." : nil, keyboard: .decimalPad, onSubmit: onDone)
                    .frame(minWidth: 104, maxWidth: typeSize.isLargeFontScale ? .infinity : 120)
                QsIconButton(icon: .trash, accessibilityLabel: "Remove line \(number), \(categoryName ?? "Choose category")", tint: QsColors.muted, action: onRemove)
            }
        }
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, QsSpacing.s)
        .padding(.vertical, QsSpacing.m)
    }
}

/// "Fully allocated" (success) / "$0.99 left to assign" / "$1.00 over · lines add up to …", with "$64.19 of $64.19".
/// Icon + words, never color alone; orange is reserved, so "over" is ink with a warning icon.
private struct BalanceRow: View {
    let model: SplitModel
    let amount: String

    var body: some View {
        let b = model.balance
        let missing = model.lines.firstIndex { $0.categoryId == nil }
        let missingCategory = missing != nil && b.fullyAllocated
        let over = b.remaining < 0
        let allocated = SplitText.shared.allocatedText(b: b)
        let (icon, color): (QsIcon, Color) = missingCategory ? (.clock, QsColors.ink) : b.fullyAllocated ? (.checkCircle, QsColors.success) : over ? (.warning, QsColors.ink) : (.clock, QsColors.muted)
        let text = missingCategory ? "Choose a category for line \((missing ?? 0) + 1)" : over ? "\(b.text) · lines add up to \(allocated)" : b.text
        let extra = (missingCategory || over) ? nil : model.error
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            let status = HStack(spacing: 6) {
                QsIconView(icon, size: 18)
                Text(text).qsStyle(QsType.labelStrong)
            }
            .foregroundStyle(color)
            let sum = (Text(allocated).font(QsType.smallMedium.font).foregroundStyle(QsColors.ink) + Text(" of \(amount)").foregroundStyle(QsColors.muted))
                .qsStyle(QsType.small)
            // Stacks at large type so neither side wraps mid-amount.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: QsSpacing.s) {
                    status.fixedSize().frame(maxWidth: .infinity, alignment: .leading)
                    sum.fixedSize()
                }
                VStack(alignment: .leading, spacing: QsSpacing.xs) {
                    status
                    sum
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            if let extra {
                HStack(spacing: 6) {
                    QsIconView(.warning, size: 16)
                    Text(extra).qsStyle(QsType.captionMedium)
                }
                .foregroundStyle(QsColors.ink)
            }
        }
        .padding(.horizontal, QsSpacing.m)
        .padding(.vertical, 10)
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline, lineWidth: 1) }
        .accessibilityElement(children: .combine)
    }
}

extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}
