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
                TransactionsScreen(model: model, onOpen: open)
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
    /// Only from the list itself: a second tap while the detail slides in opens nothing more.
    private func open(_ route: TransactionRoute) {
        guard app.router.transactionsPath.isEmpty else { return }
        app.router.transactionsPath.append(route)
    }

    private func consumeRequest() {
        guard let r = app.router.transactionsRequest, let model else { return }
        app.router.transactionsRequest = nil
        model.open(r)
    }
}

/// m-transactions / m-transactions-review.
struct TransactionsScreen: View {
    @Bindable var model: TransactionsModel
    var onOpen: (TransactionRoute) -> Void = { _ in }

    var body: some View {
        TransactionsContent(
            state: model.state,
            search: Binding(get: { model.state.searchText }, set: { model.search($0) }),
            actions: .init(model, open: onOpen)
        )
        .qsSheet(item: Binding(get: { model.state.openBulkSheet }, set: { if $0 == nil { model.closeBulkSheet() } })) {
            BulkSheetContent(state: $0, actions: .init(model)).keyboardDone()
        }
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
    var open: (TransactionRoute) -> Void = { _ in }
    /// Select (nil), or a long press on a row.
    var startSelecting: (String?) -> Void = { _ in }
    var toggleRow: (String) -> Void = { _ in }
    var selectAll: () -> Void = {}
    var cancelSelecting: () -> Void = {}
    var openBulkSheet: (BulkSheet) -> Void = { _ in }

    @MainActor init(_ m: TransactionsModel, open: @escaping (TransactionRoute) -> Void) {
        self.open = open
        startSelecting = m.startSelecting
        toggleRow = m.toggleRow
        selectAll = m.selectAll
        cancelSelecting = m.cancelSelecting
        openBulkSheet = m.openBulkSheet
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

/// Stateless content (snapshots draw this from fake data). Nothing above or in the list may move when selecting starts, so a
/// long-pressed row stays under the finger: select-all takes the search box's place, or, at large text, Select's row.
struct TransactionsContent: View {
    let state: TransactionsUiState
    @Binding var search: String
    var actions = TransactionsActions()
    @Environment(\.dynamicTypeSize) private var typeSize
    /// VoiceOver goes to the title when selecting starts, and back to where it was started (a row, or Select) after.
    @AccessibilityFocusState private var focus: String?
    @State private var startRow: String?
    private static let selectFocus = "select"

    var body: some View {
        let selecting = state.selecting
        let large = typeSize.isLargeFontScale
        VStack(spacing: 0) {
            QsTopBar(
                title: selecting?.title ?? "Transactions", stacksActions: true,
                titleAction: selecting == nil ? nil : (BulkDisplay.shared.CANCEL, actions.cancelSelecting), focus: $focus
            ) {
                if large { largeSelectRow } else if selecting == nil, state.canSelect { selectButton }
            }
            VStack(spacing: QsSpacing.xs) {
                let hidden = selecting != nil && !large
                QsSearchField(text: $search, placeholder: "Search merchant, note or label", label: "Search transactions")
                    .opacity(hidden ? 0 : 1)
                    .allowsHitTesting(!hidden)
                    .accessibilityHidden(hidden)
                    .overlay {
                        if let selecting, !large {
                            SelectAllRow(offer: selecting.offer, caption: selecting.tooMany ?? selecting.caption ?? selecting.searchCaption, onTap: actions.selectAll)
                        }
                    }
                    .padding(.horizontal, QsSpacing.gutter)
                FilterChips(state: state, actions: actions)
            }
            .padding(.bottom, QsSpacing.xs)
            list
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
        // One pinned bar: what to do with the ticked rows, or, with a date filter, what the list adds up to.
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let selecting {
                SelectionBar(enabled: selecting.canAct, onOpen: actions.openBulkSheet).qsToastsStayAbove()
            } else if let total = state.total {
                FilterTotalBar(total: total).qsToastsStayAbove()
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityAction(.escape) { if state.selecting != nil { actions.cancelSelecting() } }
        .onChange(of: selecting?.title) { old, new in
            if old != nil, let new { announce(new) }
        }
        .onChange(of: selecting != nil) { _, now in
            // After the change is on screen.
            Task { focus = now ? qsTopBarTitleFocus : startRow ?? Self.selectFocus }
        }
    }

    private func start(_ id: String?) {
        startRow = id
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        actions.startSelecting(id)
    }

    /// "3 selected", after what VoiceOver is saying about the row.
    private func announce(_ title: String) {
        var text = AttributedString(title)
        text.accessibilitySpeechAnnouncementPriority = .low
        AccessibilityNotification.Announcement(text).post()
    }

    private var selectButton: some View {
        QsTextButton(text: BulkDisplay.shared.SELECT) { start(nil) }.fixedSize().accessibilityFocused($focus, equals: Self.selectFocus)
    }

    /// Large text: Select under the title, and select-all in exactly its place. The row stays while there's nothing to
    /// select, so the filters don't jump as a list loads.
    private var largeSelectRow: some View {
        let selecting = state.selecting
        let shown = selecting == nil && state.canSelect
        return selectButton
            .opacity(shown ? 1 : 0)
            .allowsHitTesting(shown)
            .accessibilityHidden(!shown)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, QsSpacing.gutter - QsButtonSize.small.horizontalPadding)
            .overlay {
                if let selecting {
                    // Why the buttons are off takes the whole row: beside a button it would be off screen. No
                    // "Search: costco": the search box is right below.
                    SelectAllRow(offer: selecting.tooMany.map { SelectAllOfferNote(text: $0) } ?? selecting.offer, caption: selecting.caption, onTap: actions.selectAll)
                        .padding(.horizontal, QsSpacing.gutter)
                }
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
                    TransactionList(state: state, actions: actions, selection: RowSelection(
                        ticked: state.selecting?.ticked,
                        onToggle: { id in
                            UISelectionFeedbackGenerator().selectionChanged()
                            actions.toggleRow(id)
                        },
                        onStart: { id in
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                            start(id)
                        },
                        onOpen: actions.open, focus: $focus
                    ))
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

/// "Select all 13 shown" (or what `offer` says) with a muted `caption` at the end, in a place whose size is fixed: at large
/// text the button and caption scroll sideways, and a note shrinks until all of it shows.
private struct SelectAllRow: View {
    let offer: SelectAllOffer?
    let caption: String?
    let onTap: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if let note = offer as? SelectAllOfferNote {
                small(note.text).minimumScaleFactor(0.4).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            } else if typeSize.isLargeFontScale {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: QsSpacing.s) {
                        button
                        if let caption { small(caption).lineLimit(1).fixedSize() }
                    }
                }
                .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
            } else {
                HStack(spacing: QsSpacing.s) {
                    button
                    if let caption {
                        small(caption).lineLimit(2).minimumScaleFactor(0.7).multilineTextAlignment(.trailing)
                            .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }

    @ViewBuilder private var button: some View {
        // Its text on the gutter.
        if let offer { QsTextButton(text: offer.text, action: onTap).fixedSize().padding(.leading, -QsButtonSize.small.horizontalPadding) }
    }

    private func small(_ text: String) -> some View { Text(text).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
}

/// What to do with the ticked rows, in the total bar's place. Stacked at large text.
private struct SelectionBar: View {
    let enabled: Bool
    let onOpen: (BulkSheet) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 0) {
            QsDivider()
            Group {
                if typeSize.isLargeFontScale {
                    VStack(spacing: QsSpacing.s) { buttons }
                } else {
                    HStack(spacing: QsSpacing.s) { buttons }
                }
            }
            .disabled(!enabled)
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.vertical, QsSpacing.m)
        }
        .background(QsColors.surface)
        .modifier(FadeIn())
    }

    @ViewBuilder private var buttons: some View {
        QsPrimaryButton(text: BulkDisplay.shared.SET_CATEGORY) { onOpen(.category) }
        QsSecondaryButton(text: BulkDisplay.shared.LABELS, icon: .tag, size: .large) { onOpen(.labels) }
    }
}

/// Fades in once, when it first shows; there at once with Reduce Motion. Takes its place in the layout right away.
private struct FadeIn: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.qsStaticVisuals) private var staticVisuals
    @State private var shown = false

    func body(content: Content) -> some View {
        content
            .opacity(shown || reduceMotion || staticVisuals ? 1 : 0)
            .onAppear { withAnimation(.easeOut(duration: qsFadeTime)) { shown = true } }
    }
}

/// Selecting several rows. `ticked` nil = not selecting yet (a long press starts it).
struct RowSelection {
    let ticked: Set<String>?
    let onToggle: (String) -> Void
    let onStart: (String) -> Void
    let onOpen: (TransactionRoute) -> Void
    /// VoiceOver comes back to the row (its id) selecting was started on.
    let focus: AccessibilityFocusState<String?>.Binding
}

/// What to do with these rows. While selecting it says what a tap does now, in the same space, so no row moves.
private struct ReviewIntro: View {
    let selecting: Bool

    var body: some View {
        HelperText(text: "New or uncategorized. Open one to confirm its category (the next one opens after it), swipe left to mark it reviewed, or tap Select to file several at once.")
            .opacity(selecting ? 0 : 1)
            .accessibilityHidden(selecting)
            .overlay(alignment: .topLeading) { if selecting { HelperText(text: BulkDisplay.shared.TAP_TO_SELECT) } }
    }
}

/// The whole list: what's stale, the review intro, then the days.
private struct TransactionList: View {
    let state: TransactionsUiState
    let actions: TransactionsActions
    let selection: RowSelection

    var body: some View {
        LazyVStack(alignment: .leading, spacing: QsSpacing.l) {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if state.reviewing { ReviewIntro(selecting: selection.ticked != nil) }
            TransactionDays(
                groups: state.groups, endReached: state.endReached, loadingMore: state.loadingMore,
                selection: selection, onMarkReviewed: actions.markReviewed, onLoadMore: actions.loadMore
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
    /// Nil: several can't be selected here (a category's month).
    var selection: RowSelection? = nil
    let onMarkReviewed: (String) -> Void
    let onLoadMore: () -> Void

    var body: some View {
        ForEach(groups, id: \.header) { group in
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                SectionHeader(text: group.header)
                QsListCard {
                    ForEach(Array(group.rows.enumerated()), id: \.element.id) { i, row in
                        SwipeableRow(row: row, reviewQueue: reviewQueue, selection: selection, onMarkReviewed: { onMarkReviewed(row.id) })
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
/// With `selection` a long press starts selecting with it (VoiceOver: "Select"); while selecting it's a checkbox, and
/// nothing opens or swipes.
struct SwipeableRow: View {
    let row: TransactionRowModel
    var reviewQueue = true
    var selection: RowSelection? = nil
    let onMarkReviewed: () -> Void
    @State private var offset: CGFloat = 0
    /// When the last swipe ended: the finger lifting after it isn't a tap.
    @State private var swipeEnded: Date?
    private static let threshold: CGFloat = 120

    var body: some View {
        let selecting = selection?.ticked != nil
        if row.needsReview {
            main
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
                            swipeEnded = .now
                            if done {
                                UINotificationFeedbackGenerator().notificationOccurred(.success)
                                onMarkReviewed()
                            }
                        },
                    including: selecting ? .subviews : .all
                )
                .accessibilityActions { if !selecting { Button("Mark reviewed", action: onMarkReviewed) } }
        } else {
            main
        }
    }

    private var route: TransactionRoute { TransactionRoute(id: row.id, fromReview: reviewQueue && row.needsReview) }
    private var hint: String { row.needsReview ? "Categorize" : "Open details" }

    @ViewBuilder private var main: some View {
        if let selection {
            // A button, not a link: a link also opens when a long press ends.
            let ticked = selection.ticked?.contains(row.id)
            QsHoldButton(
                action: {
                    // The button may see the finger lift before the swipe does, or after it.
                    if offset != 0 || swipeEnded.map({ Date.now.timeIntervalSince($0) < 0.15 }) == true {
                        withAnimation(.easeOut(duration: 0.2)) { offset = 0 }
                        return
                    }
                    if ticked == nil { selection.onOpen(route) } else { selection.onToggle(row.id) }
                },
                onHold: ticked == nil ? { selection.onStart(row.id) } : nil,
                canHold: { offset == 0 }
            ) {
                TransactionRow(model: row, showsChevron: true, selected: ticked)
            }
            .accessibilityHint(ticked == nil ? hint : "")
            .accessibilityAddTraits(ticked == nil ? [] : ticked == true ? [.isToggle, .isSelected] : .isToggle)
            .accessibilityValue(ticked.map { $0 ? "Checked" : "Not checked" } ?? "")
            .accessibilityActions {
                if ticked == nil { Button(BulkDisplay.shared.SELECT) { selection.onStart(row.id) } }
            }
            .accessibilityFocused(selection.focus, equals: row.id)
        } else {
            NavigationLink(value: route) { TransactionRow(model: row, showsChevron: true) }
                .buttonStyle(QsPressStyle())
                .accessibilityHint(hint)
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
