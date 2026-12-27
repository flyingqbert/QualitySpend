import SwiftUI
@preconcurrency import Shared

/// Screens pushed from Budgets.
enum BudgetsDestination: Hashable {
    case editBudgets
    case manageCategories
    /// A category row: that category's purchases for the shown month.
    case category(id: String, month: Kotlinx_datetimeYearMonth)
}

/// The Budgets tab: owns its model for as long as the tab lives.
struct BudgetsRoute: View {
    @Environment(AppContainer.self) private var app
    @Environment(WelcomeModel.self) private var welcome: WelcomeModel?
    @State private var model: BudgetsModel?
    @State private var bills: BillsModel?
    @State private var goals: GoalsModel?

    var body: some View {
        Group {
            if let model, let bills, let goals {
                BudgetsContentView(
                    state: model.state, actions: .init(model, open: { app.router.budgetsPath.append($0) }),
                    bills: { AnyView(BillsContentView(state: bills.state, actions: .init(bills), scroll: $0)) },
                    saving: AnyView(SavingSection(state: goals.state, model: goals))
                )
                    .task { await model.run() }
                    .task { await goals.run() }
                    .goalSheets(goals)
                    // Overview's "See all budgets" and "All goals" open their side.
                    .onChange(of: app.router.budgetsRequest, initial: true) { consumeRequest(model) }
                    .onAppear { consumeRequest(model) }
                    // Bills follows the month switcher.
                    .onChange(of: model.state.monthTitle, initial: true) { if let m = model.state.month { bills.setMonth(m) } }
                    .onAppear { bills.resume() }
                    .onDisappear { bills.stop() }
                    .onChange(of: model.state.view) { was, _ in if was == .bills { bills.leftBills() } }
                    // Bills' one sheet (its content swaps); the walkthrough opens by itself only over Bills, and only once
                    // Getting started has closed (shared ShellSheetOrder).
                    .sheet(isPresented: Binding(
                        get: { model.state.view == .bills && bills.state.sheetOpen && !(bills.state.showsGuide && welcome?.showing != nil) },
                        set: { if !$0 { bills.dismissAll() } }
                    ), onDismiss: bills.sheetClosed) {
                        BillsSheetHost(state: bills.state, model: bills)
                    }
                    .sheet(isPresented: Binding(get: { model.state.colorsInfoOpen }, set: { if !$0 { model.closeColorsInfo() } })) {
                        ColorsInfoSheet(onClose: model.closeColorsInfo)
                    }
                    .navigationDestination(for: BudgetsDestination.self) { d in
                        switch d {
                        case .editBudgets: BudgetEditRoute(month: model.month)
                        case .manageCategories: ManageCategoriesRoute()
                        case let .category(id, month): CategoryTransactionsRoute(categoryId: id, month: month)
                        }
                    }
                    .navigationDestination(for: TransactionRoute.self) { TransactionDetailRoute(id: $0.id, fromReview: $0.fromReview) }
                    .navigationDestination(for: SplitRoute.self) { SplitRouteView(id: $0.id) }
            } else {
                Color.clear
            }
        }
        .onAppear {
            if model == nil { model = BudgetsModel(app: app) }
            if bills == nil { bills = BillsModel(app: app) }
            if goals == nil { goals = GoalsModel(app: app) }
        }
    }

    private func consumeRequest(_ model: BudgetsModel) {
        guard let r = app.router.budgetsRequest else { return }
        app.router.budgetsRequest = nil
        model.open(r)
    }
}

struct BudgetsActions {
    var sync: () async -> Void = {}
    var retry: () -> Void = {}
    var show: (BudgetsView) -> Void = { _ in }
    var prevMonth: () -> Void = {}
    var nextMonth: () -> Void = {}
    var selectSegment: (String?) -> Void = { _ in }
    var setBudgetedOnly: (Bool) -> Void = { _ in }
    var openColorsInfo: () -> Void = {}
    var reviewUncategorized: () -> Void = {}
    var openCategory: (String) -> Void = { _ in }
    var editBudgets: () -> Void = {}
    var manageCategories: () -> Void = {}

    init() {}

    @MainActor init(_ m: BudgetsModel, open: @escaping (BudgetsDestination) -> Void) {
        sync = { await m.sync() }
        retry = m.retry
        show = m.show
        prevMonth = m.prevMonth
        nextMonth = m.nextMonth
        selectSegment = m.selectSegment
        setBudgetedOnly = m.setBudgetedOnly
        openColorsInfo = m.openColorsInfo
        reviewUncategorized = m.reviewUncategorized
        openCategory = { open(.category(id: $0, month: m.month)) }
        editBudgets = { open(.editBudgets) }
        manageCategories = { open(.manageCategories) }
    }
}

/// m-budgets. Stateless; snapshots render this.
struct BudgetsContentView: View {
    let state: BudgetsUiState
    let actions: BudgetsActions
    /// Bills renders here (it follows the month switcher), with the scroll it's in; filled in by the route.
    var bills: ((ScrollViewProxy) -> AnyView)? = nil
    /// Savings goals, likewise.
    var saving: AnyView? = nil

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Budgets") {
                // Edit budgets is about the month's categories: only on Spending.
                if state.view == .spending { QsTextButton(text: "Edit budgets", action: actions.editBudgets).padding(.trailing, QsSpacing.s) }
            }
            QsSegmentedControl(options: BudgetsView.allCases.map(\.title), selected: BudgetsView.allCases.firstIndex(of: state.view) ?? 0) {
                actions.show(BudgetsView.allCases[$0])
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.bottom, QsSpacing.xs)
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(spacing: QsSpacing.m) {
                        switch state.view {
                        case .spending: spending(proxy)
                        case .saving: saving
                        case .bills:
                            MonthSwitcher(state: state, actions: actions, showDaysLeft: false)
                            bills?(proxy)
                        }
                    }
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.top, QsSpacing.s)
                    .padding(.bottom, QsSpacing.xl)
                }
                .refreshable { await actions.sync() }
            }
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    @ViewBuilder private func spending(_ proxy: ScrollViewProxy) -> some View {
        MonthSwitcher(state: state, actions: actions)
        if state.loading {
            SkeletonList(rows: 7)
        } else if let error = state.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else if let c = state.content {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            // Every category budget added up, first under the month (Matt's call); follows the month, hidden without budgets.
            if let total = c.totalBudget { TotalBudgetCard(model: total) }
            if !c.segments.isEmpty {
                SpendingBarCard(
                    segments: state.barSegments, spentText: state.barSpentText,
                    caption: state.barBudgetedOnly ? SpendingBarText.shared.SPENT_IN_BUDGETED : "spent in \(state.monthTitle)",
                    budgetedOnly: state.showsBudgetedSwitch ? Binding(get: { state.budgetedOnly }, set: actions.setBudgetedOnly) : nil,
                    selected: state.selectedSegment,
                    onSelect: { key in
                        let picking = state.selectedSegment != key
                        actions.selectSegment(key)
                        if picking, let id = c.lines.first(where: { $0.segmentKey == key })?.categoryId {
                            withAnimation { proxy.scrollTo(id, anchor: .center) }
                        }
                    },
                    onColorsInfo: actions.openColorsInfo
                )
            }
            if let amount = c.uncategorizedAmount {
                UncategorizedCard(amount: amount, caption: c.uncategorizedCaption, onReview: actions.reviewUncategorized)
            }
            if state.isEmpty {
                EmptyState(
                    title: "No budgets yet", message: "Give a category a monthly amount to track it here.",
                    icon: .budgets, actionLabel: "Edit budgets", onAction: actions.editBudgets
                )
            } else {
                CategoryBudgetsCard(lines: c.lines, selected: state.selectedSegment, onOpen: actions.openCategory)
            }
            QsListCard {
                NavigationRow(title: "Manage categories", icon: .categories, action: actions.manageCategories)
            }
        }
    }
}

/// ‹ November 2026 › with "2 days left" under it (the current month only).
struct MonthSwitcher: View {
    let state: BudgetsUiState
    let actions: BudgetsActions
    var showDaysLeft = true

    var body: some View {
        HStack(spacing: QsSpacing.s) {
            StepButton(icon: .chevronLeft, label: "Previous month, \(state.prevTitle)", enabled: true, action: actions.prevMonth)
            VStack(spacing: 2) {
                Text(state.monthTitle).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                if showDaysLeft, let days = state.content?.daysLeftText {
                    Text(days).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).monospacedDigit().multilineTextAlignment(.center)
                }
            }
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .combine)
            StepButton(icon: .chevronRight, label: "Next month, \(state.nextTitle)", enabled: state.canGoNext, action: actions.nextMonth)
        }
    }
}

/// The month's spending as one bar, most spent first; tapping a piece finds its category below. With budgets, a switch
/// under it narrows the bar to categories with budgets (shared `SpendingBarText`).
struct SpendingBarCard: View {
    let segments: [SpendSegmentModel]
    let spentText: String
    /// "spent in November 2026", or "spent in budgeted categories" with the switch on.
    let caption: String
    /// "Only categories with budgets"; nil hides the switch (a month without budgets).
    let budgetedOnly: Binding<Bool>?
    let selected: String?
    let onSelect: (String) -> Void
    let onColorsInfo: () -> Void

    var body: some View {
        QsCard(spacing: 6) {
            HStack(alignment: .firstTextBaseline, spacing: QsSpacing.s) {
                ChipFlow(spacing: QsSpacing.s) {
                    Text(spentText).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).monospacedDigit()
                    Text(caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
                // "About the colors": quieter than other icons (a footnote, not an action), a full 48pt target.
                QsIconButton(icon: .info, accessibilityLabel: "About the colors", tint: QsColors.muted.opacity(0.7), action: onColorsInfo)
                    .padding(-12)
            }
            if segments.isEmpty {
                // The switch is on and no budgeted category has spent anything: a line where the bar and its hint were.
                Text(SpendingBarText.shared.BUDGETED_EMPTY)
                    .qsStyle(QsType.body)
                    .foregroundStyle(QsColors.muted)
                    .frame(maxWidth: .infinity, minHeight: QsSpacing.touchTarget, alignment: .leading)
            } else {
                bar
            }
            if let budgetedOnly {
                QsLabeledSwitch(label: SpendingBarText.shared.ONLY_BUDGETED, isOn: budgetedOnly)
            }
        }
    }

    @ViewBuilder private var bar: some View {
        GeometryReader { geo in
            let gaps = CGFloat(max(segments.count - 1, 0)) * 2
            HStack(spacing: 2) {
                ForEach(Array(segments.enumerated()), id: \.element.key) { i, seg in
                    let on = selected == nil || selected == seg.key
                    Button { onSelect(seg.key) } label: {
                        UnevenRoundedRectangle(
                            topLeadingRadius: i == 0 ? 6 : 0, bottomLeadingRadius: i == 0 ? 6 : 0,
                            bottomTrailingRadius: i == segments.count - 1 ? 6 : 0, topTrailingRadius: i == segments.count - 1 ? 6 : 0
                        )
                        .fill(QsColors.category(seg.colorSlot?.intValue))
                        .opacity(on ? 1 : 0.3)
                        .frame(height: 28)
                        .frame(maxHeight: .infinity)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .frame(width: max((geo.size.width - gaps) * CGFloat(seg.weight), 2))
                    .accessibilityLabel(seg.text)
                    .accessibilityHint("Find in list")
                    .accessibilityAddTraits(selected == seg.key ? .isSelected : [])
                }
            }
            .animation(.spring(duration: 0.35), value: segments.map(\.weight))
        }
        .frame(height: QsSpacing.touchTarget)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Spending by category")
        Text(segments.first { $0.key == selected }?.text ?? "Tap a color to find its category")
            .qsStyle(QsType.caption)
            .foregroundStyle(selected != nil ? QsColors.ink : QsColors.muted)
            .monospacedDigit()
    }
}

/// Uncategorized spending: a dashed card that opens Needs review.
struct UncategorizedCard: View {
    let amount: String
    let caption: String
    let onReview: () -> Void

    var body: some View {
        Button(action: onReview) {
            QsCard(padding: EdgeInsets(top: QsSpacing.m, leading: QsSpacing.l, bottom: QsSpacing.m, trailing: QsSpacing.m), dashed: true) {
                HStack(spacing: QsSpacing.m) {
                    VStack(alignment: .leading, spacing: 2) {
                        (Text("Uncategorized").fontWeight(.medium).foregroundStyle(QsColors.ink) + Text(" · \(amount)").foregroundStyle(QsColors.muted))
                            .qsStyle(QsType.body).monospacedDigit()
                        Text(caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    HStack(spacing: 2) {
                        Text("Review").qsStyle(QsType.labelStrong)
                        QsIconView(.chevronRight, size: 16)
                    }
                    .foregroundStyle(QsColors.accent)
                }
                .frame(minHeight: 40)
            }
        }
        .buttonStyle(QsPressStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Uncategorized, \(amount). \(caption)")
        .accessibilityHint("Review \(amount) uncategorized")
        .accessibilityAddTraits(.isButton)
    }
}

/// The categories, most spent first, each with its bar color; a row not in the selected piece fades.
struct CategoryBudgetsCard: View {
    let lines: [BudgetsLine]
    let selected: String?
    let onOpen: (String) -> Void

    var body: some View {
        QsListCard {
            ForEach(Array(lines.enumerated()), id: \.element.categoryId) { i, line in
                VStack(spacing: 0) {
                    if i > 0 { QsDivider() }
                    if let row = line.budget {
                        BudgetProgressRow(model: row, onTap: { onOpen(line.categoryId) }, tapHint: "Show \(row.categoryName) transactions")
                    }
                    if let row = line.trackOnly { TrackOnlyRowView(row: row, onOpen: onOpen) }
                }
                .opacity(selected == nil || selected == line.segmentKey ? 1 : 0.35)
                .animation(.easeInOut(duration: 0.2), value: selected)
                .id(line.categoryId)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Category budgets")
    }
}

/// A category with spending but no budget.
struct TrackOnlyRowView: View {
    let row: TrackOnlyRow
    let onOpen: (String) -> Void

    var body: some View {
        Button { onOpen(row.categoryId) } label: {
            HStack(spacing: QsSpacing.s) {
                CategorySwatch(slot: row.swatchSlot?.intValue)
                VStack(alignment: .leading, spacing: 0) {
                    Text(row.name).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    Text("Track only · no budget").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                MoneyText(text: row.spent)
                QsIconView(.chevronRight, size: 20).foregroundStyle(QsColors.muted)
            }
            .padding(.leading, QsSpacing.l)
            .padding(.trailing, 6)
            .padding(.vertical, 10)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(row.name), track only, no budget, \(row.spent) spent")
        .accessibilityHint("Show \(row.name) transactions")
        .accessibilityAddTraits(.isButton)
    }
}

/// Why the bar's colors stay put: the 12-month look back.
struct ColorsInfoSheet: View {
    let onClose: () -> Void

    var body: some View {
        ScrollView {
            QsSheetContent(title: "About the colors", onClose: onClose) {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    Text("Your 6 biggest categories over the last 12 months each get their own color, so a category keeps the same color in every month you look at.")
                        .qsStyle(QsType.body).foregroundStyle(QsColors.ink)
                    Text("Everything else shares gray (Other). The 12 months move forward with time, so a category can slowly gain or lose a color.")
                        .qsStyle(QsType.body).foregroundStyle(QsColors.muted)
                }
                .padding(.bottom, QsSpacing.s)
            }
        }
        .background(QsColors.ground)
        .qsSheetChrome()
    }
}
