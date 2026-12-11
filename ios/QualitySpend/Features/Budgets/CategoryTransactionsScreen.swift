import SwiftUI
@preconcurrency import Shared

/// One category's month, pushed from its Budgets row or, with `fromOverview`, from Overview's Top categories.
struct CategoryTransactionsRoute: View {
    let categoryId: String
    let month: Kotlinx_datetimeYearMonth
    var fromOverview = false
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: CategoryTransactionsModel?

    var body: some View {
        Group {
            if let model {
                CategoryTransactionsContent(state: model.state, actions: .init(model, onBack: { dismiss() }), fromOverview: fromOverview)
                    .sheet(isPresented: Binding(get: { model.state.graphPickerOpen }, set: { if !$0 { model.closeGraphPicker() } })) {
                        GraphPickerSheet(selected: model.state.graph, onPick: model.pickGraph, onClose: model.closeGraphPicker)
                    }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = CategoryTransactionsModel(app: app, categoryId: categoryId, month: month) } }
    }
}

struct CategoryTransactionsActions {
    var back: () -> Void = {}
    var sync: () async -> Void = {}
    var retry: () -> Void = {}
    var openGraphPicker: () -> Void = {}
    var markReviewed: (String) -> Void = { _ in }
    var loadMore: () -> Void = {}

    init() {}

    @MainActor init(_ m: CategoryTransactionsModel, onBack: @escaping () -> Void) {
        back = onBack
        sync = { await m.sync() }
        retry = m.retry
        openGraphPicker = m.openGraphPicker
        markReviewed = m.markReviewed
        loadMore = m.loadMore
    }
}

/// Its budget and graph, then the purchases that add up to it. Stateless; snapshots render this.
struct CategoryTransactionsContent: View {
    let state: CategoryTransactionsUiState
    var actions = CategoryTransactionsActions()
    /// Back returns to Overview, and says so.
    var fromOverview = false

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(
                title: state.categoryName, onBack: actions.back,
                backLabel: fromOverview
                    ? String(localized: "budgets_category_back_overview", defaultValue: "Back to Overview")
                    : String(localized: "budgets_category_back", defaultValue: "Back to budgets")
            )
            ScrollView {
                Group {
                    if let error = state.error {
                        ErrorState(message: error, onRetry: actions.retry)
                    } else if state.loading {
                        SkeletonList(rows: 6)
                    } else {
                        loaded
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.s)
                .padding(.bottom, QsSpacing.xl)
            }
            .refreshable { await actions.sync() }
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    private var loaded: some View {
        LazyVStack(alignment: .leading, spacing: QsSpacing.l) {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if let summary = state.summary {
                CategoryMonthCard(summary: summary, chart: state.chart, graph: state.graph, onPickGraph: actions.openGraphPicker)
            }
            if state.groups.isEmpty { EmptyState(title: state.emptyTitle, message: state.emptyBody, icon: .transactions) }
            // Opened to look, not from the queue: Mark reviewed on the purchase comes back here.
            TransactionDays(
                groups: state.groups, endReached: state.endReached, loadingMore: state.loadingMore, reviewQueue: false,
                onMarkReviewed: actions.markReviewed, onLoadMore: actions.loadMore
            )
        }
        .animation(.easeOut(duration: 0.2), value: state.groups.map(\.rows.count))
    }
}

/// Overview's Spent card for one category: the amount, the same graph and gear, then how the budget stands.
private struct CategoryMonthCard: View {
    let summary: CategoryMonthSummary
    let chart: SpendingChartModel?
    let graph: SpendingGraph
    let onPickGraph: () -> Void

    var body: some View {
        QsCard(spacing: QsSpacing.m) {
            HStack {
                Text(summary.heading).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted)
                    .accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let days = summary.daysLeft { Text(days).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                if chart != nil { GraphGear(action: onPickGraph) }
            }
            // Large text: the caption drops under the amount instead of wrapping beside it.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: QsSpacing.m) { spent; caption.lineLimit(1) }
                VStack(alignment: .leading, spacing: QsSpacing.xs) { spent; caption }
            }
            .accessibilityElement(children: .combine)
            if let chart { SpentGraph(chart: chart, graph: graph).id(graph.id) }
            if summary.hasBudget {
                BudgetProgressBar(progress: summary.progress, over: summary.over, label: summary.barLabel, stateDescription: summary.barState, height: 10)
                ViewThatFits(in: .horizontal) {
                    HStack { percent.frame(maxWidth: .infinity, alignment: .leading); status }
                    VStack(alignment: .leading, spacing: QsSpacing.xs) { percent; status }
                }
                .accessibilityElement(children: .combine)
                if let carryIn = summary.carryIn { Text(carryIn).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).monospacedDigit() }
            }
        }
    }

    private var spent: some View { MoneyText(text: summary.spent, style: QsType.heroAmount) }
    private var caption: some View { Text(summary.caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
    private var percent: some View { Text(summary.percentText).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit() }

    @ViewBuilder private var status: some View {
        if summary.over { OverByText(text: summary.status, style: QsType.small) } else {
            Text(summary.status).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit()
        }
    }
}
