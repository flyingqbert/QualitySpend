import SwiftUI
@preconcurrency import Shared

/// Where Transactions opens a row: the detail, with `fromReview` when it was a needs-review row (Mark reviewed then
/// advances to the next one).
struct TransactionRoute: Hashable {
    let id: String
    let fromReview: Bool
}

/// The Transactions tab: owns its model for as long as the tab lives.
struct TransactionsRoute: View {
    @Environment(AppContainer.self) private var app
    @State private var model: TransactionsModel?

    var body: some View {
        Group {
            if let model {
                TransactionsScreen(model: model)
                    .task { await model.run() }
            } else {
                Color.clear
            }
        }
        .onAppear {
            if model == nil { model = TransactionsModel(app: app) }
            consumeRequest()
        }
        .onChange(of: app.router.transactionsRequest) { consumeRequest() }
        .navigationDestination(for: TransactionRoute.self) { route in
            TransactionDetailRoute(id: route.id, fromReview: route.fromReview)
        }
        .navigationDestination(for: SplitRoute.self) { SplitRouteView(id: $0.id) }
    }
}

extension TransactionsRoute {
    private func consumeRequest() {
        guard let r = app.router.transactionsRequest, let model else { return }
        app.router.transactionsRequest = nil
        model.open(r)
    }
}

/// m-transactions / m-transactions-review.
struct TransactionsScreen: View {
    @Bindable var model: TransactionsModel

    var body: some View {
        TransactionsContent(
            state: model.state,
            search: Binding(get: { model.state.searchText }, set: { model.search($0) }),
            actions: .init(model)
        )
        .sheet(item: Binding(get: { model.state.sheet }, set: { if $0 == nil { model.closeSheet() } })) { sheet in
            FilterSheetContent(sheet: sheet, state: model.state, model: model)
        }
    }
}

/// What the stateless content can ask for.
struct TransactionsActions {
    var setView: (TxnView) -> Void = { _ in }
    var togglePending: () -> Void = {}
    var openSheet: (FilterSheet) -> Void = { _ in }
    var clearFilters: () -> Void = {}
    var markReviewed: (String) -> Void = { _ in }
    var loadMore: () -> Void = {}
    var retry: () -> Void = {}
    var sync: () async -> Void = {}

    @MainActor init(_ m: TransactionsModel) {
        setView = m.setView
        togglePending = m.togglePending
        openSheet = m.openSheet
        clearFilters = m.clearFilters
        markReviewed = { m.markReviewed($0) }
        loadMore = m.loadMore
        retry = m.retry
        sync = m.sync
    }

    init() {}
}

/// Stateless content (snapshots draw this from fake data).
struct TransactionsContent: View {
    let state: TransactionsUiState
    @Binding var search: String
    var actions = TransactionsActions()

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Transactions")
            VStack(spacing: QsSpacing.xs) {
                QsSearchField(text: $search, placeholder: "Search merchant, note or label", label: "Search transactions")
                    .padding(.horizontal, QsSpacing.gutter)
                FilterChips(state: state, actions: actions)
            }
            .padding(.bottom, QsSpacing.xs)
            list
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let total = state.total { FilterTotalBar(total: total).qsToastsStayAbove() }
        }
    }

    @ViewBuilder private var list: some View {
        ScrollView {
            Group {
                if state.loading {
                    SkeletonList(rows: 6)
                } else if let error = state.error {
                    ErrorState(message: error, onRetry: actions.retry)
                } else if state.isEmpty {
                    empty
                } else {
                    TransactionList(state: state, actions: actions)
                }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.top, QsSpacing.s)
            .padding(.bottom, QsSpacing.xl)
        }
        .refreshable { await actions.sync() }
    }

    @ViewBuilder private var empty: some View {
        if state.filters.narrowed {
            EmptyState(title: "No transactions match", message: "Try a different search or clear the filters.", icon: .search,
                       actionLabel: "Clear filters", onAction: actions.clearFilters)
        } else if state.reviewing {
            EmptyState(title: "All caught up", message: "New transactions show up here.", icon: .checkCircle)
        } else {
            EmptyState(title: "No transactions yet", message: "New purchases on your linked card show up here within a few minutes. Pull down to sync now.", icon: .transactions)
        }
    }
}

/// The view switch (All / Needs review), a hairline, then the on/off filters; scrolls sideways.
private struct FilterChips: View {
    let state: TransactionsUiState
    let actions: TransactionsActions

    var body: some View {
        let f = state.filters
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: QsSpacing.s) {
                QsFilterChip(text: "All", selected: f.view == .all) { actions.setView(.all) }
                QsFilterChip(text: state.reviewCount > 0 ? "Needs review (\(state.reviewCount))" : "Needs review", selected: f.view == .needsReview) {
                    actions.setView(.needsReview)
                }
                Rectangle().fill(QsColors.hairline).frame(width: 1, height: 32).accessibilityHidden(true)
                QsFilterChip(text: state.dateFilterName ?? "Date", selected: f.dates != nil, icon: .calendar, dropdown: true) { actions.openSheet(.date) }
                QsFilterChip(text: "Pending", selected: f.pending, icon: .clock, action: actions.togglePending)
                QsFilterChip(text: state.categoryFilterName ?? "Category", selected: f.categoryId != nil, dropdown: true) { actions.openSheet(.category) }
                QsFilterChip(text: state.accountFilterName ?? "Account", selected: f.accountId != nil, dropdown: true) { actions.openSheet(.account) }
            }
            .padding(.horizontal, QsSpacing.gutter)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Filters")
    }
}

/// The whole list: what's stale, the review intro, then the days.
private struct TransactionList: View {
    let state: TransactionsUiState
    let actions: TransactionsActions

    var body: some View {
        LazyVStack(alignment: .leading, spacing: QsSpacing.l) {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if state.reviewing {
                HelperText(text: "New or uncategorized. Open one to confirm its category (the next one opens after it), or swipe left to mark it reviewed.")
            }
            TransactionDays(
                groups: state.groups, endReached: state.endReached, loadingMore: state.loadingMore,
                onMarkReviewed: actions.markReviewed, onLoadMore: actions.loadMore
            )
        }
        .animation(.easeOut(duration: 0.2), value: state.groups.map(\.rows.count))
    }
}

/// Day groups of rows inside a lazy stack (Transactions and a category's month); asks for the next page when the end
/// comes into view.
struct TransactionDays: View {
    let groups: [TransactionDayRows]
    let endReached: Bool
    let loadingMore: Bool
    /// Needs-review rows open as part of the queue (Mark reviewed then advances to the next one).
    var reviewQueue = true
    let onMarkReviewed: (String) -> Void
    let onLoadMore: () -> Void

    var body: some View {
        ForEach(groups, id: \.header) { group in
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                SectionHeader(text: group.header)
                QsListCard {
                    ForEach(Array(group.rows.enumerated()), id: \.element.id) { i, row in
                        SwipeableRow(row: row, reviewQueue: reviewQueue, onMarkReviewed: { onMarkReviewed(row.id) })
                        if i < group.rows.count - 1 { QsDivider() }
                    }
                }
            }
            .onAppear {
                if group.header == groups.last?.header, !endReached, !loadingMore { onLoadMore() }
            }
        }
        if loadingMore {
            ProgressView().tint(QsColors.accent).frame(maxWidth: .infinity).padding(QsSpacing.s).accessibilityLabel("Loading more")
        }
    }
}

/// A row that opens its detail; needs-review rows also swipe left to mark reviewed (and offer it as a VoiceOver action).
struct SwipeableRow: View {
    let row: TransactionRowModel
    var reviewQueue = true
    let onMarkReviewed: () -> Void
    @State private var offset: CGFloat = 0
    private static let threshold: CGFloat = 120

    var body: some View {
        let link = NavigationLink(value: TransactionRoute(id: row.id, fromReview: reviewQueue && row.needsReview)) {
            TransactionRow(model: row, onTap: nil, showsChevron: true)
        }
        .buttonStyle(QsPressStyle())
        .accessibilityHint(row.needsReview ? "Categorize" : "Open details")

        if row.needsReview {
            link
                .background(QsColors.surface)
                .offset(x: offset)
                .background(alignment: .trailing) {
                    HStack(spacing: QsSpacing.s) {
                        QsIconView(.check)
                        Text("Mark reviewed").qsStyle(QsType.labelStrong)
                    }
                    .foregroundStyle(QsColors.onAccent)
                    .padding(.horizontal, 20)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
                    .background(QsColors.accent)
                    .opacity(offset < 0 ? 1 : 0)
                }
                .clipped()
                .simultaneousGesture(
                    DragGesture(minimumDistance: 20)
                        .onChanged { g in
                            guard abs(g.translation.width) > abs(g.translation.height) else { return }
                            offset = min(0, g.translation.width)
                        }
                        .onEnded { g in
                            let done = g.translation.width < -Self.threshold
                            withAnimation(.easeOut(duration: 0.2)) { offset = 0 }
                            if done {
                                UINotificationFeedbackGenerator().notificationOccurred(.success)
                                onMarkReviewed()
                            }
                        }
                )
                .accessibilityAction(named: "Mark reviewed", onMarkReviewed)
        } else {
            link
        }
    }
}

/// With a date filter: what the filtered expenses add up to (the server totals every match, not only loaded pages).
private struct FilterTotalBar: View {
    let total: FilterTotal

    var body: some View {
        VStack(spacing: 0) {
            QsDivider()
            Group {
                if total.failed {
                    Text("Couldn’t add these up. Pull down to try again.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    HStack(spacing: QsSpacing.m) {
                        Text(total.amount != nil ? (total.count == 1 ? "1 expense" : "\(total.count) expenses") : "")
                            .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text("Total").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                        // Keep the last total (muted) while a new one loads, so the bar doesn't jump.
                        MoneyText(text: total.amount ?? "—", style: QsType.bodyStrong, muted: total.amount == nil || total.loading)
                    }
                    .frame(minHeight: 28)
                }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.vertical, QsSpacing.m)
            .background(QsColors.surface)
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue(total.loading && total.amount == nil ? "Adding up" : "")
    }
}
