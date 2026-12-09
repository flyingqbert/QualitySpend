import SwiftUI
@preconcurrency import Shared

struct BillsActions {
    var retry: () -> Void = {}
    var open: (String) -> Void = { _ in }
    var editBalance: (String) -> Void = { _ in }
    var saveBalance: () -> Void = {}
    var toggleLock: () -> Void = {}

    init() {}

    @MainActor init(_ m: BillsModel) {
        retry = m.retry
        open = m.open
        editBalance = m.editBalance
        saveBalance = m.saveBalance
        toggleLock = m.toggleLock
    }
}

/// Budgets › Bills: the month's bill cards (two across; one at large text), withholding, and the month's math when
/// it has a balance. Tapping a card opens its 12-month chart. Goes inside the Budgets scroll, under the month switcher.
struct BillsContentView: View {
    let state: BillsUiState
    let actions: BillsActions

    var body: some View {
        if state.loading {
            SkeletonList(rows: 6)
        } else if let error = state.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else if let c = state.content {
            if c.empty {
                EmptyState(
                    title: "No bills this month",
                    message: "Bills show up here from the bill sheet, and from transactions with a bill's label.",
                    icon: .card
                )
            } else {
                VStack(spacing: QsSpacing.m) {
                    if !c.bills.isEmpty {
                        SectionTotal(title: "Bills", total: c.billsTotal)
                        BillCardGrid(cards: c.bills, onOpen: actions.open)
                    }
                    // A past month's lock sits above Withholding (it locks withholding and "Balance before").
                    if state.lockable {
                        QsSecondaryButton(
                            text: state.locked ? "Unlock \(c.monthTitle)" : "Lock \(c.monthTitle)",
                            icon: state.locked ? .lock : .unlock,
                            action: actions.toggleLock
                        )
                        .padding(.top, QsSpacing.xs)
                    }
                    if !c.withholding.isEmpty {
                        SectionTotal(title: "Withholding", total: c.withholdingTotal)
                        BillCardGrid(cards: c.withholding, onOpen: actions.open)
                    }
                    if !state.locked { BalanceBeforeField(state: state, actions: actions) }
                    // The math needs this month's "Balance before".
                    if let before = c.balanceBefore, let left = c.left { MonthMath(content: c, before: before, left: left) }
                }
            }
        }
    }
}

private struct SectionTotal: View {
    let title: String
    let total: String

    var body: some View {
        HStack(alignment: .lastTextBaseline) {
            Text(title).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
            Text(total).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit()
        }
        .padding(.top, QsSpacing.xs)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

private struct BillCardGrid: View {
    let cards: [BillCardModel]
    let onOpen: (String) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let perRow = typeSize.isLargeFontScale ? 1 : 2
        let rows = stride(from: 0, to: cards.count, by: perRow).map { Array(cards[$0..<min($0 + perRow, cards.count)]) }
        VStack(spacing: QsSpacing.s) {
            ForEach(rows.indices, id: \.self) { r in
                HStack(spacing: QsSpacing.s) {
                    ForEach(rows[r], id: \.typeId) { BillCardView(card: $0, onOpen: onOpen) }
                    if rows[r].count < perRow { Color.clear.frame(maxWidth: .infinity) }
                }
            }
        }
    }
}

/// The card's icon, from its name (Electric, Phone, a card…); nil for the rest.
private func billIcon(_ name: String) -> QsIcon? {
    let n = name.lowercased()
    if n.contains("electric") { return .bolt }
    if n.contains("gas") { return .flame }
    if n.contains("internet") { return .wifi }
    if n.contains("phone") { return .phone }
    if n.contains("trash") || n.contains("waste") { return .trash }
    if n.contains("water") || n.contains("sewer") { return .droplet }
    if n.contains("insurance") { return .shield }
    if n.contains("hoa") || n.contains("mortgage") { return .home }
    if n.contains("card") || n.contains("citi") || n.contains("sleepnumber") { return .card }
    if n.contains("loan") { return .bank }
    return nil
}

private struct BillCardView: View {
    let card: BillCardModel
    let onOpen: (String) -> Void

    var body: some View {
        Button { onOpen(card.typeId) } label: {
            QsCard(padding: EdgeInsets(top: 10, leading: QsSpacing.m, bottom: 10, trailing: QsSpacing.m), spacing: 2) {
                HStack(spacing: 5) {
                    if let icon = billIcon(card.name) { QsIconView(icon, size: 14) }
                    Text(card.name).lineLimit(1)
                }
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                Text(card.amount).qsStyle(QsType.bodyMedium).foregroundStyle(card.quiet ? QsColors.muted : QsColors.ink).monospacedDigit()
                HStack {
                    Text(card.payee ?? " ").qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if card.paid { QsIconView(.check, size: 14).foregroundStyle(QsColors.muted) }
                }
            }
            .frame(minHeight: 76)
        }
        .buttonStyle(QsPressStyle())
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(card.accessibilityText)
        .accessibilityHint("Show \(card.name) for the last 12 months")
        .accessibilityAddTraits(.isButton)
    }
}

/// The month's "Balance before": the person's own snapshot of the account. Saves on Done or when the field loses focus.
private struct BalanceBeforeField: View {
    let state: BillsUiState
    let actions: BillsActions
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            QsTextField(
                label: "Balance before",
                text: Binding(get: { state.balanceText }, set: actions.editBalance),
                placeholder: "Enter this month's balance",
                error: state.balanceError ? "Enter an amount, like 835.19" : nil,
                keyboard: .decimalPad,
                onSubmit: actions.saveBalance,
                prefix: "$"
            )
            .focused($focused)
            .onChange(of: focused) { was, now in if was && !now { actions.saveBalance() } }
            Text("Your account balance before this month's bills. The math below uses it.")
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("Done") { focused = false }
            }
        }
    }
}

/// "Balance before − Bills − Withholding = Left" (below $0: warning color with its icon, never color alone).
private struct MonthMath: View {
    let content: BillsContent
    let before: String
    let left: String

    var body: some View {
        QsCard(spacing: QsSpacing.xs) {
            row("Balance before", before)
            row("− Bills", content.billsTotal)
            row("− Withholding", content.withholdingTotal)
            QsDivider()
            HStack(spacing: QsSpacing.xs) {
                Text("Left").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                if content.leftNegative { QsIconView(.warning, size: 14).foregroundStyle(QsColors.warning) }
                Text(left).qsStyle(QsType.bodyMedium).foregroundStyle(content.leftNegative ? QsColors.warning : QsColors.ink).monospacedDigit()
            }
            .accessibilityElement(children: .combine)
        }
    }

    private func row(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).foregroundStyle(QsColors.muted).frame(maxWidth: .infinity, alignment: .leading)
            Text(value).foregroundStyle(QsColors.ink).monospacedDigit()
        }
        .qsStyle(QsType.small)
        .accessibilityElement(children: .combine)
    }
}

// MARK: Sheets

/// A card's last 12 months: bars (dashed: no amount that month), the tapped month's caption, average / high / low, its label.
struct BillSheetView: View {
    let sheet: BillSheetState
    var state = BillsUiState()
    var model: BillsModel? = nil
    @FocusState private var amountFocused: Bool

    var body: some View {
        ScrollView {
            QsSheetContent(title: sheet.name, subtitle: sheet.nowLine, onClose: { model?.closeSheet() }) {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    if sheet.editable { amountEditor }
                    if sheet.posted { PostedNote(labelName: sheet.labelName) }
                    if sheet.loading {
                        SkeletonList(rows: 2)
                    } else if let error = sheet.error {
                        Text(error).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    } else {
                        Text(sheet.caption ?? "").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit()
                            .accessibilityAddTraits(.updatesFrequently)
                        BillBarChart(sheet: sheet, onSelect: { model?.selectBar($0) })
                        HStack(spacing: QsSpacing.s) {
                            Stat(label: "12-mo average", value: sheet.stats.average)
                            Stat(label: "High", value: sheet.stats.high)
                            Stat(label: "Low", value: sheet.stats.low)
                        }
                        // Same height when a label wraps at large text.
                        .fixedSize(horizontal: false, vertical: true)
                    }
                    // Bills fill in from their label's transactions; withholding is set by hand above.
                    if !sheet.withholding {
                        QsListCard {
                            NavigationRow(title: "Label", icon: .tag, trailing: sheet.labelName ?? "None") { model?.openLabelPicker() }
                        }
                        Text("Posted transactions with this label fill in this card, replacing an amount you typed, in months the bill sheet doesn't cover.")
                            .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    }
                }
                .padding(.bottom, QsSpacing.s)
            }
        }
        .qsSheetChrome()
        .onAppear { if sheet.editable && sheet.amountText.isEmpty { amountFocused = true } }
        .sheet(isPresented: Binding(get: { state.labelPickerOpen }, set: { if !$0 { model?.closeLabelPicker() } })) {
            BillLabelPickerSheet(cardName: sheet.name, currentId: sheet.labelId, labels: state.labels, onPick: { model?.pickLabel($0) }, onClose: { model?.closeLabelPicker() })
        }
    }

    @ViewBuilder private var amountEditor: some View {
        QsTextField(
            label: "Amount for \(sheet.monthTitle)",
            text: Binding(get: { sheet.amountText }, set: { model?.editAmount($0) }),
            error: sheet.amountError ? "Enter an amount, like 835.19" : nil,
            keyboard: .decimalPad,
            onSubmit: { model?.saveAmount() },
            prefix: "$"
        )
        .focused($amountFocused)
        QsPrimaryButton(text: "Save", loading: sheet.saving, loadingText: "Saving…") { model?.saveAmount() }
        if sheet.typed {
            QsSecondaryButton(text: "Remove amount", size: .large, loading: sheet.removing, loadingText: "Removing…") { model?.removeAmount() }
                .disabled(sheet.saving)
        }
        Text(
            sheet.withholding ? "Next month starts from this amount until you change it."
                : sheet.labelName.map { "Enter what you're paying. When the \($0) transaction posts, the card switches to its amount." }
                ?? "Enter what you're paying. Pick a label below so the posted transaction replaces it."
        )
        .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
    }
}

/// A bill whose labeled transaction posted: the amount comes from it and can't be changed here.
private struct PostedNote: View {
    let labelName: String?

    var body: some View {
        HStack(alignment: .top, spacing: QsSpacing.s) {
            QsIconView(.checkCircle, size: 16).foregroundStyle(QsColors.muted).padding(.top, 1)
            Text(labelName.map { "The \($0) transaction has posted, so this card shows its amount. It can't be changed here." }
                 ?? "The transaction has posted, so this card shows its amount. It can't be changed here.")
                .qsStyle(QsType.small).foregroundStyle(QsColors.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, QsSpacing.m)
        .padding(.vertical, 10)
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        .accessibilityElement(children: .combine)
    }
}

private struct BillBarChart: View {
    let sheet: BillSheetState
    let onSelect: (Int) -> Void

    var body: some View {
        VStack(spacing: 0) {
            // Payee changes, above the bar where the new one starts (left half starts over it, right half ends over it).
            if !sheet.changes.isEmpty {
                HStack(spacing: 4) {
                    ForEach(sheet.points.indices, id: \.self) { i in
                        let late = i >= sheet.points.count / 2
                        Color.clear.frame(maxWidth: .infinity, maxHeight: 16)
                            .overlay(alignment: late ? .trailing : .leading) {
                                if let p = sheet.changes[i] {
                                    Text(p).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1).fixedSize()
                                }
                            }
                    }
                }
                .padding(.bottom, 2)
            }
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(sheet.points.indices, id: \.self) { i in
                    let on = i == sheet.selected
                    Button { onSelect(i) } label: {
                        GeometryReader { g in
                            VStack(spacing: 0) {
                                Spacer(minLength: 0)
                                if let h = sheet.heights.indices.contains(i) ? sheet.heights[i] : nil {
                                    UnevenRoundedRectangle(topLeadingRadius: 4, topTrailingRadius: 4)
                                        .fill(on ? QsColors.accent : QsColors.accent.opacity(0.55))
                                        .frame(height: g.size.height * CGFloat(h))
                                } else {
                                    // No amount that month: a dashed stub, unlike a $0 bill.
                                    HStack(spacing: 2) { ForEach(0..<3, id: \.self) { _ in Rectangle().fill(QsColors.hairline) } }.frame(height: 2)
                                }
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(sheet.points[i].amountText.isEmpty ? "No amount" : sheet.points[i].amountText)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .frame(height: 140)
            QsDivider()
            HStack(spacing: 4) {
                ForEach(sheet.points.indices, id: \.self) { i in
                    Text(sheet.points[i].monthInitial).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).frame(maxWidth: .infinity)
                }
            }
            .padding(.top, 4)
            .accessibilityHidden(true)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("\(sheet.name), last 12 months")
    }
}

private struct Stat: View {
    let label: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            Text(value).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit().lineLimit(1).minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, QsSpacing.s)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        // iOS sheets sit on ground (Android's sit on surface), so the tile is surface with a hairline.
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        .accessibilityElement(children: .combine)
    }
}

/// Picking the label tied to a bill card.
struct BillLabelPickerSheet: View {
    let cardName: String
    let currentId: String?
    let labels: [QsLabel]
    let onPick: (String?) -> Void
    let onClose: () -> Void

    var body: some View {
        let options = [PickOption<String?>(id: nil, key: "∅", name: "None", selected: currentId == nil)]
            + labels.sorted { $0.name.lowercased() < $1.name.lowercased() }.map { PickOption<String?>(id: $0.id, key: $0.id, name: $0.name, selected: $0.id == currentId) }
        ScrollView {
            QsSheetContent(title: "Label for \(cardName)", onClose: onClose) {
                PickerList(options: options) { onPick($0.id) }
            }
        }
        .qsSheetChrome()
    }
}
