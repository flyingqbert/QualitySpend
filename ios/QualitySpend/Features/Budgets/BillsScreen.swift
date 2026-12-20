import SwiftUI
@preconcurrency import Shared

struct BillsActions {
    var retry: () -> Void = {}
    var open: (String) -> Void = { _ in }
    var addSuggestion: (String) -> Void = { _ in }
    var hideSuggestion: (String) -> Void = { _ in }
    var hideAllSuggestions: () -> Void = {}
    var showSuggestions: () -> Void = {}
    var openAdd: (BillKind) -> Void = { _ in }
    var openHint: (BillsHint) -> Void = { _ in }
    var editBalance: (String) -> Void = { _ in }
    var saveBalance: () -> Void = {}
    var toggleLock: () -> Void = {}

    init() {}

    @MainActor init(_ m: BillsModel) {
        retry = m.retry
        open = m.open
        addSuggestion = m.addSuggestion
        hideSuggestion = m.hideSuggestion
        hideAllSuggestions = m.hideAllSuggestions
        showSuggestions = m.showSuggestions
        openAdd = m.openAdd
        openHint = m.openHint
        editBalance = m.editBalance
        saveBalance = m.saveBalance
        toggleLock = m.toggleLock
    }
}

/// Where VoiceOver goes after an action took the focused element away.
enum BillsFocus: Hashable {
    case card(String)
    case suggestion(String)
    case addBill
}

/// Budgets › Bills: the month's cards in their fixed places (two across; one at large text), suggested ones under them,
/// withholding, and the month's math once there's a "Balance before". Tapping a card opens its sheet. Goes inside the
/// Budgets scroll, under the month switcher.
struct BillsContentView: View {
    let state: BillsUiState
    let actions: BillsActions
    @AccessibilityFocusState private var focus: BillsFocus?

    var body: some View {
        if state.loading {
            SkeletonList(rows: 6)
        } else if let error = state.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else if let c = state.content {
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                billsSection
                // A past month's lock sits above Withholding (it also locks withholding and "Balance before").
                if state.lockable {
                    QsSecondaryButton(
                        text: state.locked ? "Unlock \(c.monthTitle)" : "Lock \(c.monthTitle)",
                        icon: state.locked ? .lock : .unlock,
                        action: actions.toggleLock
                    )
                }
                withholdingSection(c)
                if !state.locked { BalanceBeforeField(state: state, actions: actions) }
                // The math needs this month's "Balance before".
                if let before = c.balanceBefore, let left = c.left {
                    MonthMath(before: before, bills: c.billsTotal, withholding: c.withholdingTotal, left: left, negative: c.leftNegative)
                }
            }
            // VoiceOver goes to the new card when the sheet that opened by adding it closes.
            .onChange(of: state.sheet?.setup != nil ? state.sheet?.typeId : nil) { was, now in
                if now == nil, let was, !was.hasPrefix("pending-") { moveFocus(.card(was)) }
            }
        }
    }

    private func moveFocus(_ to: BillsFocus) {
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(300))
            focus = to
        }
    }

    @ViewBuilder private var billsSection: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            SectionTotal(
                title: "Bills", total: state.bills.isEmpty ? nil : state.content?.billsTotal,
                infoLabel: "About bill cards", onInfo: { actions.openHint(.cards) }
            )
            if !state.bills.isEmpty {
                BillGrid(items: state.bills, id: \.typeId) { card in
                    BillCardView(card: card, onOpen: actions.open).accessibilityFocused($focus, equals: .card(card.typeId))
                }
            } else if state.suggestions.isEmpty {
                EmptyState(
                    title: state.emptyPastTitle ?? "No bills yet",
                    message: state.emptyPastTitle != nil ? "Nothing was tracked that month." : "Add one to track what you pay each month.",
                    icon: .card,
                    actionLabel: state.canAdd ? "Add a bill" : nil,
                    onAction: { actions.openAdd(.bill) },
                    secondActionLabel: state.canAdd && state.canShowSuggestions ? "Show suggestions" : nil,
                    onSecondAction: actions.showSuggestions
                )
                .accessibilityFocused($focus, equals: .addBill)
            }
        }
        // With no cards (a first visit, or the last one just removed) the suggestions sit right under "Bills".
        if !state.suggestions.isEmpty { suggestions.padding(.top, state.bills.isEmpty ? -QsSpacing.m : 0) }
        if state.canAdd && !(state.bills.isEmpty && state.suggestions.isEmpty) {
            QsSecondaryButton(text: "Add a bill", icon: .plus) { actions.openAdd(.bill) }
                .accessibilityFocused($focus, equals: .addBill)
        }
    }

    @ViewBuilder private var suggestions: some View {
        let heading = SectionHeader(text: "Suggested")
            .accessibilityAction(named: "Skip suggestions") { focus = .addBill }
        let hideAll = QsTextButton(text: "Hide all", accessibilityLabel: "Hide all suggestions") {
            actions.hideAllSuggestions()
            moveFocus(.addBill)
        }
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            ViewThatFits(in: .horizontal) {
                // The words line up with the cards' edges (the targets keep their padding).
                HStack {
                    heading.padding(.leading, -QsSpacing.xs).frame(maxWidth: .infinity, alignment: .leading)
                    hideAll.fixedSize().padding(.trailing, -12)
                }
                // At large text: under the heading, both words in line with the cards' edge (the target keeps its padding).
                VStack(alignment: .leading, spacing: 0) {
                    heading.padding(.leading, -QsSpacing.xs)
                    hideAll.fixedSize().padding(.leading, -12)
                }
                .padding(.top, state.bills.isEmpty ? 0 : QsSpacing.l)
            }
            BillGrid(items: state.suggestions, id: \.key) { s in
                SuggestedBillCard(
                    suggestion: s,
                    onAdd: { actions.addSuggestion(s.key) },
                    onHide: {
                        let i = state.suggestions.firstIndex { $0.key == s.key } ?? 0
                        let next = state.suggestions.indices.contains(i + 1) ? state.suggestions[i + 1] : nil
                        actions.hideSuggestion(s.key)
                        moveFocus(next.map { .suggestion($0.key) } ?? .addBill)
                    }
                )
                .accessibilityFocused($focus, equals: .suggestion(s.key))
            }
        }
    }

    @ViewBuilder private func withholdingSection(_ c: BillsContent) -> some View {
        let none = state.withholding.isEmpty
        // A locked month with nothing set aside has nothing to say here.
        if !(none && !state.canAdd) {
            VStack(alignment: .leading, spacing: QsSpacing.xs) {
                SectionTotal(
                    title: "Withholding", total: none ? nil : c.withholdingTotal,
                    infoLabel: "About withholding", onInfo: { actions.openHint(.withholding) }
                )
                if none {
                    HelperText(text: "Money you set aside, like a mortgage or a minimum balance.")
                } else {
                    BillGrid(items: state.withholding, id: \.typeId) { BillCardView(card: $0, onOpen: actions.open) }
                }
            }
            if state.canAdd {
                QsSecondaryButton(text: "Add withholding", icon: .plus) { actions.openAdd(.withholding) }
            }
        }
    }
}

/// A section's title, its ⓘ and its total, which goes under the title when they don't fit on one line. VoiceOver reads the
/// title with the total as one heading; ⓘ is its own stop.
private struct SectionTotal: View {
    let title: String
    let total: String?
    let infoLabel: String
    let onInfo: () -> Void

    var body: some View {
        let heading = HStack(spacing: 0) {
            Text(title).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
                .accessibilityLabel(total.map { "\(title), \($0)" } ?? title)
                .accessibilityAddTraits(.isHeader)
            QsIconButton(icon: .info, accessibilityLabel: infoLabel, tint: QsColors.muted, action: onInfo)
        }
        let amount = total.map { Text($0).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit().accessibilityHidden(true) }
        ViewThatFits(in: .horizontal) {
            HStack {
                heading.frame(maxWidth: .infinity, alignment: .leading)
                amount
            }
            VStack(alignment: .leading, spacing: 0) {
                heading
                amount
            }
        }
        .padding(.top, QsSpacing.xs)
    }
}

/// Cards two across (one at large text).
struct BillGrid<Item, Cell: View>: View {
    let items: [Item]
    let id: KeyPath<Item, String>
    @ViewBuilder let cell: (Item) -> Cell
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let perRow = typeSize.isLargeFontScale ? 1 : 2
        let rows = stride(from: 0, to: items.count, by: perRow).map { Array(items[$0..<min($0 + perRow, items.count)]) }
        VStack(spacing: QsSpacing.s) {
            ForEach(rows.indices, id: \.self) { r in
                // Cards in a row are as tall as the tallest.
                HStack(alignment: .top, spacing: QsSpacing.s) {
                    ForEach(rows[r], id: id) { cell($0).frame(maxWidth: .infinity, maxHeight: .infinity) }
                    if rows[r].count < perRow { Color.clear.frame(maxWidth: .infinity, maxHeight: 1) }
                }
                .fixedSize(horizontal: false, vertical: true)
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
    if n.contains("cable") || n.split(whereSeparator: { " /-".contains($0) }).contains("tv") { return .tv }
    if n.contains("card") || n.contains("citi") || n.contains("sleepnumber") { return .card }
    if n.contains("loan") { return .bank }
    return nil
}

extension BillIcon {
    var qsIcon: QsIcon {
        switch self {
        case .bolt: .bolt
        case .droplet: .droplet
        case .flame: .flame
        case .wifi: .wifi
        case .tv: .tv
        case .phone: .phone
        case .trash: .trash
        case .shield: .shield
        }
    }
}

private struct CardName: View {
    let name: String
    let icon: QsIcon?

    var body: some View {
        HStack(spacing: 5) {
            if let icon { QsIconView(icon, size: 14) }
            Text(name).lineLimit(1)
        }
        .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
    }
}

/// A bill or withholding card: one VoiceOver stop. `onOpen` nil: a picture of one (the walkthrough).
struct BillCardView: View {
    let card: BillCardModel
    var onOpen: ((String) -> Void)? = nil

    var body: some View {
        if let onOpen {
            Button { onOpen(card.typeId) } label: { face }
                .buttonStyle(QsPressStyle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(card.accessibilityText)
                .accessibilityHint("Show \(card.name) for the last 12 months")
                .accessibilityAddTraits(.isButton)
        } else {
            face.accessibilityElement(children: .ignore).accessibilityLabel(card.accessibilityText)
        }
    }

    private var face: some View {
        QsCard(padding: EdgeInsets(top: 10, leading: QsSpacing.m, bottom: 10, trailing: QsSpacing.m)) {
            VStack(alignment: .leading, spacing: 2) {
                CardName(name: card.name, icon: billIcon(card.name))
                Text(card.amount).qsStyle(QsType.bodyMedium).foregroundStyle(card.quiet ? QsColors.muted : QsColors.ink).monospacedDigit()
                HStack {
                    Text(card.payee ?? " ").qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if card.paid { QsIconView(.checkCircle, size: 18).foregroundStyle(QsColors.ink) }
                }
                .frame(minHeight: 18)
            }
            // As tall as the row (the grid sets it), at least 76.
            .frame(maxWidth: .infinity, minHeight: 56, maxHeight: .infinity, alignment: .topLeading)
        }
    }
}

/// A suggested bill, dashed: Add, and × to hide it. Tall enough that the two 48pt targets never overlap. One VoiceOver
/// stop: a double tap adds, and "Hide suggestion" is its action.
struct SuggestedBillCard: View {
    let suggestion: BillSuggestion
    var onAdd: () -> Void = {}
    var onHide: () -> Void = {}

    var body: some View {
        QsCard(padding: EdgeInsets(top: 0, leading: 0, bottom: QsSpacing.s, trailing: 0), dashed: true) {
            HStack(spacing: 0) {
                CardName(name: suggestion.name, icon: suggestion.icon?.qsIcon).frame(maxWidth: .infinity, alignment: .leading)
                QsIconButton(icon: .close, accessibilityLabel: "Hide suggestion", tint: QsColors.muted, action: onHide)
            }
            .padding(.leading, QsSpacing.m)
            QsSecondaryButton(text: "Add", icon: .plus, muted: true, size: .small, action: onAdd)
                .fixedSize()
                .frame(maxWidth: .infinity)
        }
        .frame(minHeight: 104)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(BillsText.shared.suggestionSpoken(name: suggestion.name))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(.default, onAdd)
        .accessibilityAction(named: "Hide suggestion", onHide)
    }
}

/// The month's "Balance before": the person's own snapshot of the account. Saves on Done or when the field loses focus.
private struct BalanceBeforeField: View {
    let state: BillsUiState
    let actions: BillsActions
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            HStack(spacing: 0) {
                // The field says its own label.
                FieldLabel(text: "Balance before").accessibilityHidden(true)
                QsIconButton(icon: .info, accessibilityLabel: "About balance before", tint: QsColors.muted) { actions.openHint(.balance) }
            }
            QsTextField(
                label: "Balance before",
                text: Binding(get: { state.balanceText }, set: actions.editBalance),
                placeholder: "Enter this month's balance",
                error: state.balanceError ? "Enter an amount, like 835.19" : nil,
                keyboard: .decimalPad,
                onSubmit: actions.saveBalance,
                showLabel: false,
                prefix: "$"
            )
            .focused($focused)
            .onChange(of: focused) { was, now in if was && !now { actions.saveBalance() } }
            Text("Your account balance before this month's bills. The math below uses it.")
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
        // Done ends the editing, which saves (above). Bills' sheet has its own: this one doesn't reach it.
        .keyboardDone()
    }
}

/// "Balance before − Bills − Withholding = Left" (below $0: warning color with its icon, never color alone).
struct MonthMath: View {
    let before: String
    let bills: String
    let withholding: String
    let left: String
    var negative = false

    var body: some View {
        QsCard(spacing: QsSpacing.xs) {
            row("Balance before", before)
            row("− Bills", bills)
            row("− Withholding", withholding)
            QsDivider()
            HStack(spacing: QsSpacing.xs) {
                Text("Left").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                if negative { QsIconView(.warning, size: 14).foregroundStyle(QsColors.warning) }
                Text(left).qsStyle(QsType.bodyMedium).foregroundStyle(negative ? QsColors.warning : QsColors.ink).monospacedDigit()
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
