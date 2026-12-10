import SwiftUI
@preconcurrency import Shared

/// The Overview tab: owns its model for as long as the tab lives.
struct OverviewRoute: View {
    @Environment(AppContainer.self) private var app
    @State private var model: OverviewModel?
    @State private var goals: GoalsModel?
    @State private var path = NavigationPath()

    var body: some View {
        Group {
            if let model, let goals {
                OverviewScreen(model: model, goals: goals).task { await model.run() }.task { await goals.run() }
            } else {
                Color.clear
            }
        }
        .onAppear {
            if model == nil { model = OverviewModel(app: app) }
            if goals == nil { goals = GoalsModel(app: app, loadOnStart: false) }
        }
        .navigationDestination(for: TransactionRoute.self) { TransactionDetailRoute(id: $0.id, fromReview: $0.fromReview) }
        .navigationDestination(for: SplitRoute.self) { SplitRouteView(id: $0.id) }
    }
}

enum OverviewDestination: Hashable { case transaction(String), retirement, addRetirementPerson }

/// m-home.
struct OverviewScreen: View {
    @Bindable var model: OverviewModel
    /// The goal sheets, opened from the Saving card.
    let goals: GoalsModel
    @Environment(AppContainer.self) private var app
    @State private var destination: OverviewDestination?
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        OverviewContent(state: { var s = model.state; s.preparingLink = app.plaid.preparing; return s }(), actions: .init(model, openGoal: goals.open, open: { destination = $0 }))
            .goalSheets(goals)
            .sheet(isPresented: Binding(get: { model.state.monthPickerOpen }, set: { if !$0 { model.closeMonthPicker() } })) {
                MonthPickerSheet(state: model.state, onPick: model.pickMonth, onClose: model.closeMonthPicker)
            }
            .sheet(isPresented: Binding(get: { model.state.graphPickerOpen }, set: { if !$0 { model.closeGraphPicker() } })) {
                GraphPickerSheet(selected: model.state.spendingGraph, onPick: model.pickGraph, onClose: model.closeGraphPicker)
            }
            .sheet(isPresented: Binding(get: { model.state.recent != nil }, set: { if !$0 { model.closeRecent() } })) {
                RecentTransactionsSheet(
                    state: model.state.recent ?? RecentSheetState(),
                    onOpen: { id in
                        model.closeRecent()
                        destination = .transaction(id)
                    },
                    onRetry: model.openRecent,
                    onClose: model.closeRecent
                )
            }
            .navigationDestination(item: $destination) { d in
                switch d {
                case .transaction(let id): TransactionDetailRoute(id: id, fromReview: false)
                case .retirement: RetirementRoute()
                case .addRetirementPerson: AddRetirementPersonRoute(onSaved: { destination = .retirement })
                }
            }
            .onAppear { model.mask() }
            .onDisappear { model.mask() }
            .onChange(of: scenePhase) { _, phase in if phase != .active { model.mask() } }
    }
}

struct OverviewActions {
    var sync: () async -> Void = {}
    var retry: () -> Void = {}
    var openMonthPicker: () -> Void = {}
    var openSpentLink: () -> Void = {}
    var openGraphPicker: () -> Void = {}
    var openBudgets: () -> Void = {}
    var openCategory: (String) -> Void = { _ in }
    var openAccounts: () -> Void = {}
    var toggleBanks: () -> Void = {}
    var manageBanks: () -> Void = {}
    var linkBank: () -> Void = {}
    var joinFamily: () -> Void = {}
    var fix: (String) -> Void = { _ in }
    var openSaving: () -> Void = {}
    var openGoal: (String) -> Void = { _ in }
    var openRetirement: () -> Void = {}
    var addRetirementPerson: () -> Void = {}
    var togglePeek: () -> Void = {}

    init() {}

    @MainActor init(_ m: OverviewModel, openGoal: @escaping (String) -> Void, open: @escaping (OverviewDestination) -> Void) {
        openRetirement = { open(.retirement) }
        addRetirementPerson = { open(.addRetirementPerson) }
        togglePeek = m.togglePeek
        self.openGoal = openGoal
        openSaving = m.openSaving
        sync = { await m.sync() }
        retry = m.retry
        openMonthPicker = m.openMonthPicker
        openSpentLink = m.openSpentLink
        openGraphPicker = m.openGraphPicker
        openBudgets = m.openBudgets
        openCategory = m.openCategory
        openAccounts = m.openAccounts
        toggleBanks = m.toggleBanks
        manageBanks = m.manageBanks
        linkBank = m.linkBank
        fix = m.fix
        joinFamily = m.joinFamily
    }
}

/// Stateless; snapshots render this.
struct OverviewContent: View {
    let state: OverviewUiState
    let actions: OverviewActions

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                QsTopBar(title: "Overview") {
                    if !state.monthLabel.isEmpty { MonthButton(label: state.monthLabel, title: state.monthTitle, action: actions.openMonthPicker).padding(.trailing, QsSpacing.m) }
                }
                VStack(spacing: QsSpacing.m) { cards }
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.bottom, QsSpacing.xl)
            }
        }
        .refreshable { await actions.sync() }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    @ViewBuilder private var cards: some View {
        if state.loading {
            OverviewSkeleton()
        } else if let error = state.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else if state.noConnections {
            NoBankCard(state: state, onLink: actions.linkBank, onJoinFamily: actions.joinFamily)
        } else {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            // A paused connection is the most urgent thing here: first, with the fix one tap away.
            ForEach(state.reauth, id: \.id) { conn in
                ReauthCard(row: conn, ownerName: state.ownerName, onFix: state.canManageBanks ? { actions.fix(conn.id) } : nil, fixing: state.preparingLink == .fix(conn.id))
            }
            if let summary = state.summary {
                SummaryCard(
                    summary: summary, link: state.spentLink, chart: state.spendingChart, graph: state.spendingGraph,
                    onPickGraph: actions.openGraphPicker, onOpenLink: actions.openSpentLink
                )
            }
            TopCategoriesCard(rows: state.topCategories, onOpenBudgets: actions.openBudgets, onOpenCategory: actions.openCategory)
            if !state.goals.isEmpty { SavingCard(rows: state.goals, total: state.savingTotal, onOpenSaving: actions.openSaving, onOpenGoal: actions.openGoal) }
            if let card = state.retirement { RetirementCard(card: card, onOpen: actions.openRetirement, onAddPerson: actions.addRetirementPerson, onTogglePeek: actions.togglePeek) }
            if !state.connections.isEmpty { SyncCard(state: state, actions: actions) }
        }
    }
}

private struct MonthButton: View {
    let label: String
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Text(label).qsStyle(QsType.label)
                QsIconView(.chevronDown, size: 16)
            }
            .foregroundStyle(QsColors.ink)
            .padding(.horizontal, QsSpacing.m)
            .frame(minHeight: QsSpacing.touchTarget)
            .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
            .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        }
        .buttonStyle(QsPressStyle())
        .accessibilityLabel("Month: \(title). Change month")
    }
}

/// "Spent in November": total, the month's budget bar, and the review / recent link.
struct SummaryCard: View {
    let summary: MonthSummaryModel
    let link: SpentCardLink?
    /// Nil: nothing to draw, so no graph and no gear.
    var chart: SpendingChartModel?
    var graph: SpendingGraph = .total
    var onPickGraph: () -> Void = {}
    let onOpenLink: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        QsCard(spacing: QsSpacing.m) {
            HStack {
                Text(OverviewDisplay.shared.spentIn(monthName: summary.monthName)).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted)
                    .accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let days = summary.daysLeft { Text(days).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                if chart != nil {
                    // A full touch target in a line-high box: it reaches into the card's padding instead of growing the row.
                    QsIconButton(icon: .settings, accessibilityLabel: SpendingChartDisplay.shared.SETTINGS_A11Y, action: onPickGraph)
                        .frame(width: 22, height: 20)
                }
            }
            // Android: the caption sits beside the amount and wraps there; large text stacks it below.
            Group {
                if typeSize.isLargeFontScale {
                    VStack(alignment: .leading, spacing: QsSpacing.xs) { total; caption }
                } else {
                    HStack(alignment: .center, spacing: QsSpacing.m) {
                        total.fixedSize()
                        caption.fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
            }
            .accessibilityElement(children: .combine)
            if let chart, graph != SpendingGraph.none {
                // A fresh one per month and graph, so it never shows the last one's scrubbed day.
                SpentGraph(chart: chart, daily: graph == .daily).id("\(summary.monthName) \(graph.id)")
            }
            if summary.hasBudget {
                BudgetProgressBar(
                    progress: summary.progress, over: summary.over,
                    label: OverviewDisplay.shared.budgetBarLabel(monthName: summary.monthName),
                    stateDescription: OverviewDisplay.shared.budgetBarState(percent: summary.percent, leftText: summary.left),
                    height: 10
                )
                ViewThatFits(in: .horizontal) {
                    HStack { budgetLine.frame(maxWidth: .infinity, alignment: .leading); left }
                    VStack(alignment: .leading, spacing: QsSpacing.xs) { budgetLine; left }
                }
                .accessibilityElement(children: .combine)
            }
            if let link {
                QsTextButton(text: link.label, icon: link.opensReview ? .checkCircle : .clock, accessibilityLabel: link.accessibilityLabel, action: onOpenLink)
                    .padding(.leading, -QsSpacing.m)
            }
        }
    }

    private var total: some View { MoneyText(text: summary.totalSpent, style: QsType.heroAmount) }
    private var caption: some View { Text(summary.totalCaption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }

    private var budgetLine: some View {
        (Text(summary.budgetSpent).font(QsType.smallMedium.font).foregroundStyle(QsColors.ink) + Text(" \(summary.budgetOf)").foregroundStyle(QsColors.muted))
            .qsStyle(QsType.small).monospacedDigit()
    }

    @ViewBuilder private var left: some View {
        if summary.over { OverByText(text: summary.left, style: QsType.small) } else {
            Text(summary.left).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit().lineLimit(1)
        }
    }
}

/// Re-auth surfaced first: warning tile, what's wrong, one tap to Plaid (an owner) or who fixes it (a member).
struct ReauthCard: View {
    let row: SyncRowModel
    let ownerName: String
    let onFix: (() -> Void)?
    var fixing = false

    var body: some View {
        QsCard(spacing: QsSpacing.m) {
            HStack(spacing: QsSpacing.m) {
                IconTile(size: 40, background: QsColors.warningSoft, border: nil) {
                    QsIconView(.warning, size: 22).foregroundStyle(QsColors.warning)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(OverviewDisplay.shared.reauthTitle(connectionName: row.title)).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                        .accessibilityAddTraits(.isHeader)
                    Text("Syncing is paused").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
            if let onFix {
                QsPrimaryButton(text: "Fix connection", loading: fixing, loadingText: "Opening Plaid…", accessibilityLabel: OverviewDisplay.shared.fixA11y(connectionName: row.title), action: onFix)
            } else {
                Text("\(ownerName) can reconnect it in Accounts.").qsStyle(QsType.caption).foregroundStyle(QsColors.ink)
            }
        }
    }
}

struct TopCategoriesCard: View {
    let rows: [BudgetRowModel]
    let onOpenBudgets: () -> Void
    let onOpenCategory: (String) -> Void

    var body: some View {
        QsListCard {
            HStack {
                Text("Top categories").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
                    .accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity, alignment: .leading)
                QsTextButton(text: "See all budgets", action: onOpenBudgets)
            }
            .padding(.leading, QsSpacing.l)
            .padding(.trailing, QsSpacing.xs)
            .padding(.top, QsSpacing.xs)
            if rows.isEmpty {
                Text("No spending yet this month.").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(EdgeInsets(top: QsSpacing.xs, leading: QsSpacing.l, bottom: QsSpacing.l, trailing: QsSpacing.l))
            }
            ForEach(Array(rows.enumerated()), id: \.offset) { i, row in
                BudgetProgressRow(
                    model: row, showRollover: false,
                    onTap: row.categoryId.map { id in { onOpenCategory(id) } },
                    tapHint: "Show \(row.categoryName) transactions"
                )
                if i < rows.count - 1 { QsDivider() }
            }
        }
    }
}

/// Savings goals that hold money, after Top categories: tap a row for its sheet; "All goals" is Budgets › Saving.
struct SavingCard: View {
    let rows: [GoalRow]
    let total: String?
    let onOpenSaving: () -> Void
    let onOpenGoal: (String) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        QsListCard {
            if typeSize.isLargeFontScale {
                VStack(alignment: .leading, spacing: 2) {
                    heading
                    allGoals.fixedSize().padding(.leading, -QsSpacing.m)
                }
                .padding(.horizontal, QsSpacing.l).padding(.top, QsSpacing.m)
            } else {
                HStack {
                    heading.frame(maxWidth: .infinity, alignment: .leading)
                    allGoals.fixedSize()
                }
                .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.xs).padding(.top, QsSpacing.xs)
            }
            ForEach(Array(rows.enumerated()), id: \.element.id) { i, row in
                GoalProgressRow(row: row, onOpen: onOpenGoal)
                if i < rows.count - 1 { QsDivider() }
            }
        }
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Saving").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
            if let total {
                Text(total).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit()
                    .contentTransition(.numericText())
                    .animation(.easeOut(duration: 0.4), value: total)
            }
        }
    }

    private var allGoals: some View { QsTextButton(text: "All goals", action: onOpenSaving) }
}

/// Retirement, just above the account card: today's combined balance and the household's monthly income after tax (one
/// tap opens Retirement). Before anyone is added: one line and "Add a person". Hide balances: the Eye trails the balance.
struct RetirementCard: View {
    let card: RetirementCardState
    var onOpen: () -> Void = {}
    var onAddPerson: () -> Void = {}
    var onTogglePeek: () -> Void = {}

    var body: some View {
        switch card {
        case .setUp:
            QsCard(padding: EdgeInsets(top: QsSpacing.l, leading: QsSpacing.l, bottom: QsSpacing.xs, trailing: QsSpacing.l), spacing: QsSpacing.xs) {
                Text("Retirement").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                Text("See what your savings pay each month in retirement.").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                QsTextButton(text: "Add a person", icon: .plus, accessibilityLabel: "Add a person to Retirement", action: onAddPerson)
                    .fixedSize().padding(.leading, -QsSpacing.m)
            }
        case .summary(let group): summary(group)
        }
    }

    private func summary(_ group: Masked<RetirementOverview>) -> some View {
        let o = group.value
        return QsCard {
            HStack(spacing: QsSpacing.s) {
                Text(o.title).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted).frame(maxWidth: .infinity, alignment: .leading)
                QsIconView(.chevronRight).foregroundStyle(QsColors.muted)
            }
            HStack(spacing: 0) {
                MoneyText(text: o.balance, style: QsType.detailTitle).frame(maxWidth: .infinity, alignment: .leading)
                // The Eye's icon lines up under the chevron.
                if group.peekable { PeekButton(hidden: group.hidden, label: peekLabel(group), action: onTogglePeek).padding(.trailing, -14) }
            }
            .padding(.top, 2)
            (Text(o.monthly).font(QsType.labelStrong.font).foregroundStyle(QsColors.ink) + Text(" \(o.rest)").foregroundStyle(QsColors.muted))
                .qsStyle(QsType.small).monospacedDigit()
                .padding(.top, group.peekable ? 0 : QsSpacing.xs)
        }
        // A tap gesture, not a Button: the Eye inside takes its own taps. VoiceOver gets one button, the Eye as an action.
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpen)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(o.description_)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(.default, onOpen)
        .accessibilityActions { if group.peekable { Button(peekLabel(group), action: onTogglePeek) } }
    }

    private func peekLabel(_ group: Masked<RetirementOverview>) -> String { group.hidden ? "Show amounts" : "Hide amounts" }
}

/// The account card, last. 0 or 1 bank: its rows. 2+ banks: one summary that opens in place to every bank; collapsed,
/// banks needing re-auth stay pinned under it; "Manage banks" last.
struct SyncCard: View {
    let state: OverviewUiState
    let actions: OverviewActions

    var body: some View {
        QsListCard {
            if let banks = state.banks {
                BanksSummaryHeader(summary: banks, expanded: state.banksExpanded, onToggle: actions.toggleBanks)
                if state.banksExpanded {
                    ForEach(state.connections, id: \.id) { conn in
                        QsDivider()
                        SyncRow(row: conn, indented: true)
                    }
                } else if !banks.pinned.isEmpty {
                    let pinned = Set(banks.pinned.map(\.id))
                    ForEach(state.connections.filter { pinned.contains($0.id) }, id: \.id) { conn in
                        QsDivider()
                        SyncRow(row: conn, fixing: state.preparingLink == .fix(conn.id), onFix: state.canManageBanks ? { actions.fix(conn.id) } : nil, pinned: true)
                    }
                    if banks.ownerNoteCount > 0 {
                        QsDivider()
                        Text("\(state.ownerName) can reconnect \(banks.ownerNoteCount > 1 ? "them" : "it") in Accounts.")
                            .qsStyle(QsType.caption).foregroundStyle(QsColors.ink)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                    }
                }
                QsDivider()
                NavigationRow(title: "Manage banks", action: actions.manageBanks)
                    .accessibilityLabel("Manage banks in Accounts")
            } else {
                ForEach(Array(state.connections.enumerated()), id: \.element.id) { i, conn in
                    SyncRow(row: conn, fixing: state.preparingLink == .fix(conn.id), onFix: state.canManageBanks ? { actions.fix(conn.id) } : nil, onOpen: actions.openAccounts)
                    if i < state.connections.count - 1 { QsDivider() }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Bank sync status")
    }
}

/// Nothing linked yet: an owner links a bank; a member hears the owner does.
private struct NoBankCard: View {
    let state: OverviewUiState
    let onLink: () -> Void
    var onJoinFamily: () -> Void = {}

    var body: some View {
        if state.canManageBanks {
            VStack(spacing: QsSpacing.xs) {
                EmptyState(
                    title: "Link your bank",
                    message: "Connect your card once and transactions show up on every device.",
                    icon: .bank, actionLabel: "Link a bank account", onAction: onLink
                )
                if state.canJoinFamily {
                    QsTextButton(text: "Have an invite code?", icon: .qrCode, action: onJoinFamily).frame(minHeight: QsSpacing.touchTarget)
                }
            }
        } else if state.isMember {
            EmptyState(title: "No bank linked yet", message: "\(state.ownerName) links banks for the family. Purchases show here once they do.", icon: .bank)
        } else {
            OverviewSkeleton()
        }
    }
}

/// Loading: the cards' shapes.
private struct OverviewSkeleton: View {
    var body: some View {
        VStack(spacing: QsSpacing.m) {
            ForEach([168, 220, 88] as [CGFloat], id: \.self) { h in
                RoundedRectangle(cornerRadius: QsRadius.card).fill(QsColors.surface)
                    .overlay { RoundedRectangle(cornerRadius: QsRadius.card).strokeBorder(QsColors.hairline) }
                    .frame(height: h)
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Loading overview")
    }
}

/// "Show month": the last 12 months, newest first.
/// The Spent card's graph: what it says (the day under the finger while dragging), the chart, and its key.
private struct SpentGraph: View {
    let chart: SpendingChartModel
    let daily: Bool
    @State private var scrub: Int?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            // Large text wraps some of these: always two lines there, so dragging never moves the chart.
            Text(headline.isEmpty ? " " : headline).qsStyle(QsType.small).monospacedDigit().foregroundStyle(QsColors.ink)
                .lineLimit(typeSize.isLargeFontScale ? 2 : 1, reservesSpace: true)
                .accessibilityHidden(true)
            SpendingChart(
                values: (daily ? chart.daily : chart.totals).map(\.doubleValue),
                days: Int(chart.days),
                dayTicks: chart.dayTicks.map(\.intValue),
                description: daily ? chart.dailyDescription : chart.totalDescription,
                bars: daily,
                compareTo: daily ? [] : chart.previousTotals.map(\.doubleValue),
                scrub: scrub,
                onScrub: { scrub = $0 }
            )
            HStack(spacing: QsSpacing.m) {
                if daily {
                    Text(SpendingChartDisplay.shared.DAILY_KEY).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                } else {
                    LineKeyItem(label: chart.monthLabel)
                    if let previous = chart.previousLabel { LineKeyItem(label: previous, dashed: true) }
                }
            }
            .accessibilityHidden(true)
        }
    }

    private var headline: String {
        if let scrub { return daily ? chart.dailyAt(day: Int32(scrub)) : chart.totalAt(day: Int32(scrub)) }
        return (daily ? chart.dailyHeadline : chart.totalHeadline) ?? ""
    }
}

/// The Spent card's gear: which graph it shows. A tap picks and closes.
struct GraphPickerSheet: View {
    let selected: SpendingGraph
    let onPick: (SpendingGraph) -> Void
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: SpendingChartDisplay.shared.SHEET_TITLE, onClose: onClose) {
                PickerList(
                    options: SpendingGraph.allCases.map { PickOption(id: $0, key: $0.id, name: $0.title, selected: $0 == selected, subtitle: $0.subtitle) },
                    onPick: { onPick($0.id) }
                )
            }
        }
        .background(QsColors.ground)
        .qsSheetChrome()
    }
}

private struct MonthPickerSheet: View {
    let state: OverviewUiState
    let onPick: (Kotlinx_datetimeYearMonth) -> Void
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: "Show month", onClose: onClose) {
                PickerList(
                    options: state.monthOptions.map { m in
                        PickOption(id: m.title, key: m.title, name: m.title, selected: state.month.map { m.month.isEqual($0) } ?? false)
                    },
                    onPick: { o in if let m = state.monthOptions.first(where: { $0.title == o.id }) { onPick(m.month) } }
                )
            }
        }
        .background(QsColors.ground)
        .qsSheetChrome()
    }
}

/// Recent transactions: today and the 2 days before.
private struct RecentTransactionsSheet: View {
    let state: RecentSheetState
    let onOpen: (String) -> Void
    let onRetry: () -> Void
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: "Recent transactions", subtitle: "Today and the 2 days before", onClose: onClose) {
                if state.loading {
                    SkeletonList(rows: 4)
                } else if let error = state.error {
                    ErrorState(message: error, onRetry: onRetry)
                } else if state.days.isEmpty {
                    EmptyState(title: "Nothing recent", message: "No purchases in the last 2 days. Pull down on Overview to sync.", icon: .clock)
                } else {
                    VStack(alignment: .leading, spacing: QsSpacing.l) {
                        ForEach(state.days, id: \.header) { day in
                            VStack(alignment: .leading, spacing: QsSpacing.s) {
                                SectionHeader(text: day.header)
                                QsListCard {
                                    ForEach(Array(day.rows.enumerated()), id: \.element.id) { i, row in
                                        TransactionRow(model: row, onTap: { onOpen(row.id) })
                                        if i < day.rows.count - 1 { QsDivider() }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        .background(QsColors.ground)
        .qsSheetChrome()
    }
}
