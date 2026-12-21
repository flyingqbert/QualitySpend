import SwiftUI
@preconcurrency import Shared

struct BillsActions {
    var retry: () -> Void = {}
    var open: (String) -> Void = { _ in }
    var addSuggestion: (String) -> Void = { _ in }
    var hideSuggestion: (String) -> Void = { _ in }
    var hideAllSuggestions: () -> Void = {}
    var showSuggestions: () -> Void = {}
    var toggleEditing: (BillKind) -> Void = { _ in }
    var cardRevealed: (String) -> Void = { _ in }
    var focusMoved: () -> Void = {}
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
        toggleEditing = m.toggleEditing
        cardRevealed = m.cardRevealed
        focusMoved = m.focusMoved
        openAdd = m.openAdd
        openHint = m.openHint
        editBalance = m.editBalance
        saveBalance = m.saveBalance
        toggleLock = m.toggleLock
    }
}

/// Where VoiceOver goes after an action took the focused element away, or added one.
enum BillsFocus: Hashable {
    /// By `BillsUiState.cardKey`.
    case card(String)
    case suggestion(String)
    /// The "Suggested" heading.
    case suggested
    case addBill
}

/// Budgets › Bills: the month's cards in their fixed places (two across; one at large text), withholding, and the month's
/// math once there's a "Balance before". Tapping a card opens its sheet. A section's Edit button opens its tools
/// (suggestions and add buttons) between its header and its cards; without cards they show by themselves. Goes inside the
/// Budgets scroll, under the month switcher.
struct BillsContentView: View {
    let state: BillsUiState
    let actions: BillsActions
    /// The Budgets scroll: it goes to a card that was just added.
    var scroll: ScrollViewProxy? = nil
    @AccessibilityFocusState private var focus: BillsFocus?
    /// The new card the page is going to, with `below` points kept free under it.
    @State private var target: (key: String, below: CGFloat)?
    @State private var move: Task<Void, Never>?
    @Environment(AppContainer.self) private var app: AppContainer?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// How long a section's tools take to open and close.
    private static let toolsTime = 0.2
    private static let scrollTime = 0.3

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
            .animation(reduceMotion ? nil : .easeInOut(duration: Self.toolsTime), value: [state.sections.bills.tools, state.sections.withholding.tools])
            // Another month's tools show at once.
            .id(state.monthTitle)
            .task(id: Reveal(state)) { await reveal() }
            .task(id: FocusMove(state)) { await moveFocus() }
        }
    }

    // MARK: Showing a card that was just added, and VoiceOver

    /// What the page waits for before it goes to the new card; any change starts the wait again.
    private struct Reveal: Equatable {
        let key: String?
        let sheetUp: Bool
        let billTools: Bool
        let withholdingTools: Bool

        init(_ s: BillsUiState) {
            key = s.revealCard
            sheetUp = s.sheetUp
            billTools = s.sections.bills.tools
            withholdingTools = s.sections.withholding.tools
        }
    }

    /// Once the sheet has closed and the tools have opened (or the page would stop short), clear of the add's message.
    private func reveal() async {
        guard let key = state.revealCard else { return }
        // `sheetUp` going false starts this again; the long wait is only in case the sheet's closing is never reported.
        try? await Task.sleep(for: .seconds(state.sheetUp ? 1.5 : reduceMotion ? 0.05 : Self.toolsTime + 0.05))
        guard !Task.isCancelled else { return }
        move?.cancel()
        move = Task { @MainActor in
            target = (key, QsSpacing.s + (app?.toasts.height ?? 0))
            // For the target to be laid out.
            try? await Task.sleep(for: .milliseconds(50))
            guard !Task.isCancelled else { return }
            withAnimation(reduceMotion ? nil : .easeInOut(duration: Self.scrollTime)) { scroll?.scrollTo(RevealTarget(key: key)) }
            try? await Task.sleep(for: .seconds(reduceMotion ? 0.05 : Self.scrollTime))
            guard !Task.isCancelled else { return }
            target = nil
            focus = .card(key)
        }
        // Used: this ends the task it's called from, not the move.
        actions.cardRevealed(key)
    }

    private struct FocusMove: Equatable {
        let to: BillsFocusRequest?
        let suggestions: [String]

        init(_ s: BillsUiState) {
            to = s.focus
            suggestions = s.focus == nil || !s.sections.bills.suggestions ? [] : s.suggestions.map(\.key)
        }
    }

    private func moveFocus() async {
        let shown = state.sections.bills.suggestions
        // Nothing to go to until the month has its suggestions again.
        guard let to = state.focus, shown || to != .suggested else { return }
        try? await Task.sleep(for: .milliseconds(300))
        guard !Task.isCancelled else { return }
        move?.cancel()
        focus = switch to {
        case .suggested: .suggested
        case .suggestion(let key): shown && state.suggestions.contains { $0.key == key } ? .suggestion(key) : .addBill
        }
        actions.focusMoved()
    }

    private func moveFocus(_ to: BillsFocus) {
        move?.cancel()
        move = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(300))
            if !Task.isCancelled { focus = to }
        }
    }

    // MARK: Sections

    private func cards(_ cards: [BillCardModel]) -> some View {
        BillGrid(items: cards, id: \.typeId, key: { state.cardKey($0.typeId) }) { card in
            let key = state.cardKey(card.typeId)
            BillCardView(card: card, onOpen: actions.open)
                .accessibilityFocused($focus, equals: .card(key))
                .background {
                    // The card and the room under it: scrolling to this shows both.
                    if let target, target.key == key {
                        GeometryReader { g in Color.clear.frame(height: g.size.height + target.below).id(RevealTarget(key: key)) }
                    }
                }
        }
    }

    @ViewBuilder private var billsSection: some View {
        let section = state.sections.bills
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            VStack(alignment: .leading, spacing: 0) {
                SectionTotal(
                    title: "Bills", total: state.bills.isEmpty ? nil : state.content?.billsTotal,
                    infoLabel: "About bill cards", onInfo: { actions.openHint(.cards) },
                    kind: .bill, button: section.button, onToggle: { actions.toggleEditing(.bill) }
                )
                if section.tools {
                    VStack(alignment: .leading, spacing: QsSpacing.m) {
                        if section.suggestions { suggestions }
                        VStack(spacing: 0) {
                            if section.addBill {
                                QsSecondaryButton(text: "Add a bill", icon: .plus) { actions.openAdd(.bill) }
                                    .accessibilityFocused($focus, equals: .addBill)
                            }
                            if section.showSuggestions { QsTextButton(text: "Show suggestions", action: actions.showSuggestions) }
                        }
                        if section.tapACard { HelperText(text: BillsText.shared.TAP_A_CARD) }
                    }
                    .padding(.top, section.suggestions ? 0 : QsSpacing.xs)
                    .padding(.bottom, state.bills.isEmpty ? 0 : QsSpacing.s)
                    .transition(.tools)
                }
            }
            if !state.bills.isEmpty { cards(state.bills) }
            if let empty = section.empty {
                EmptyState(
                    title: state.emptyPastTitle ?? "No bills yet",
                    message: state.emptyPastTitle != nil ? "Nothing was tracked that month." : "Add one to track what you pay each month.",
                    icon: .card,
                    actionLabel: empty.addBill ? "Add a bill" : nil,
                    onAction: { actions.openAdd(.bill) },
                    secondActionLabel: empty.showSuggestions ? "Show suggestions" : nil,
                    onSecondAction: actions.showSuggestions
                )
                .accessibilityFocused($focus, equals: .addBill)
            }
        }
    }

    @ViewBuilder private var suggestions: some View {
        let heading = SectionHeader(text: "Suggested")
            .accessibilityFocused($focus, equals: .suggested)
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
                    hideAll.fixedSize().padding(.trailing, -QsButtonSize.small.horizontalPadding)
                }
                // At large text: under the heading, both words in line with the cards' edge (the target keeps its padding).
                VStack(alignment: .leading, spacing: 0) {
                    heading.padding(.leading, -QsSpacing.xs)
                    hideAll.fixedSize().padding(.leading, -QsButtonSize.small.horizontalPadding)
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
        let section = state.sections.withholding
        if section.shown {
            VStack(alignment: .leading, spacing: QsSpacing.xs) {
                VStack(alignment: .leading, spacing: 0) {
                    SectionTotal(
                        title: "Withholding", total: state.withholding.isEmpty ? nil : c.withholdingTotal,
                        infoLabel: "About withholding", onInfo: { actions.openHint(.withholding) },
                        kind: .withholding, button: section.button, onToggle: { actions.toggleEditing(.withholding) }
                    )
                    if section.tools {
                        VStack(alignment: .leading, spacing: QsSpacing.m) {
                            if section.whatItIs { HelperText(text: "Money you set aside, like a mortgage or a minimum balance.") }
                            if section.add { QsSecondaryButton(text: "Add withholding", icon: .plus) { actions.openAdd(.withholding) } }
                            if section.tapACard { HelperText(text: BillsText.shared.TAP_A_CARD) }
                        }
                        .padding(.top, QsSpacing.xs)
                        .padding(.bottom, state.withholding.isEmpty ? 0 : QsSpacing.s)
                        .transition(.tools)
                    }
                }
                if !state.withholding.isEmpty { cards(state.withholding) }
            }
        }
    }
}

/// What the page scrolls to: a new card, by its place on the page.
private struct RevealTarget: Hashable { let key: String }

/// A section's tools fade and open downwards from the header, as far as the cards under them have moved.
private struct ToolsOpening: ViewModifier {
    let open: CGFloat

    func body(content: Content) -> some View {
        // Wider than the tools: a target may reach past them.
        content.opacity(open).mask(alignment: .top) { Rectangle().padding(.horizontal, -QsSpacing.gutter).scaleEffect(y: open, anchor: .top) }
    }
}

private extension AnyTransition {
    static var tools: AnyTransition { .modifier(active: ToolsOpening(open: 0), identity: ToolsOpening(open: 1)) }
}

/// A section's title, its ⓘ, its total and its Edit or Done button. The total and the button share a second line when they
/// don't fit on the first. VoiceOver reads the title with the total as one heading; ⓘ and the button are their own stops.
private struct SectionTotal: View {
    let title: String
    let total: String?
    let infoLabel: String
    let onInfo: () -> Void
    let kind: BillKind
    let button: BillsEditButton?
    let onToggle: () -> Void

    var body: some View {
        let heading = HStack(spacing: 0) {
            Text(title).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
                .accessibilityLabel(total.map { "\(title), \($0)" } ?? title)
                .accessibilityAddTraits(.isHeader)
            QsIconButton(icon: .info, accessibilityLabel: infoLabel, tint: QsColors.muted, action: onInfo)
        }
        let amount = total.map { Text($0).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit().fixedSize().accessibilityHidden(true) }
        ViewThatFits(in: .horizontal) {
            HStack {
                heading.frame(maxWidth: .infinity, alignment: .leading)
                HStack(spacing: 0) {
                    amount
                    edit
                }
            }
            VStack(alignment: .leading, spacing: 0) {
                heading
                HStack(spacing: 0) {
                    amount
                    if button != nil { Spacer(minLength: 0) }
                    edit
                }
            }
        }
        .padding(.top, QsSpacing.xs)
    }

    /// Always as wide as the wider word, so the total doesn't move; the word ends where the cards do (the target reaches past).
    @ViewBuilder private var edit: some View {
        if let button {
            ZStack(alignment: .trailing) {
                ForEach([BillsEditButton.edit, .done], id: \.self) { QsTextButton(text: BillsText.shared.edit(button: $0)) {}.hidden() }
                QsTextButton(text: BillsText.shared.edit(button: button), accessibilityLabel: BillsText.shared.editSpoken(kind: kind, button: button), action: onToggle)
            }
            .fixedSize()
            .padding(.trailing, -QsButtonSize.small.horizontalPadding)
        }
    }
}

/// Cards two across (one at large text).
struct BillGrid<Item, Cell: View>: View {
    let items: [Item]
    let id: KeyPath<Item, String>
    /// The cell's identity, when it isn't `id`.
    var key: ((Item) -> String)? = nil
    @ViewBuilder let cell: (Item) -> Cell
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let perRow = typeSize.isLargeFontScale ? 1 : 2
        let rows = stride(from: 0, to: items.count, by: perRow).map { Array(items[$0..<min($0 + perRow, items.count)]) }
        VStack(spacing: QsSpacing.s) {
            ForEach(rows.indices, id: \.self) { r in
                // Cards in a row are as tall as the tallest.
                HStack(alignment: .top, spacing: QsSpacing.s) {
                    ForEach(rows[r].map { (key: key?($0) ?? $0[keyPath: id], item: $0) }, id: \.key) { cell($0.item).frame(maxWidth: .infinity, maxHeight: .infinity) }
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
