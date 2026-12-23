import SwiftUI
@preconcurrency import Shared

/// Upcoming, pushed from Overview's card "See all". The tab bar stays.
struct UpcomingRoute: View {
    /// An Upcoming notification's one series: its sheet opens once (or a message says it's gone).
    var seriesId: String? = nil
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: UpcomingModel?
    /// A charge tapped in the series sheet: its purchase.
    @State private var transaction: String?

    var body: some View {
        Group {
            if let model {
                UpcomingContent(state: model.state, actions: .init(model, onBack: { dismiss() }))
                    .upcomingSeriesSheet(model.series, toasts: app.toasts) { transaction = $0 }
                    .navigationDestination(item: $transaction) { TransactionDetailRoute(id: $0, fromReview: false) }
                    .onAppear { model.checkDay() }
                    .onUpcomingDayCheck(model.checkDay)
            } else {
                Color.clear
            }
        }
        .onAppear {
            guard model == nil else { return }
            let m = UpcomingModel(app: app)
            model = m
            if let seriesId { m.openFromNotification(seriesId) }
        }
    }
}

struct UpcomingActions {
    var back: () -> Void = {}
    var sync: () async -> Void = {}
    var retry: () -> Void = {}
    var toggleDismissed: () -> Void = {}
    var openSeries: (String) -> Void = { _ in }
    var bringBack: (String) -> Void = { _ in }

    init() {}

    @MainActor init(_ m: UpcomingModel, onBack: @escaping () -> Void) {
        back = onBack
        sync = { await m.sync() }
        retry = m.retry
        toggleDismissed = m.toggleDismissed
        openSeries = m.series.open
        bringBack = m.series.bringBack
    }
}

/// Upcoming (plan §3.2): Late, Next 30 days (with its total), Later, Date unknown, then the hidden merchants and a note
/// on where the list comes from. Empty sections are left out. Stateless; snapshots render this.
struct UpcomingContent: View {
    let state: UpcomingUiState
    var actions = UpcomingActions()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(
                title: UpcomingDisplay.shared.TITLE, onBack: actions.back,
                backLabel: String(localized: "upcoming_back", defaultValue: "Back to Overview")
            )
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.s) { content }
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.top, QsSpacing.s)
                    .padding(.bottom, QsSpacing.xl)
                    .animation(reduceMotion ? nil : .easeOut(duration: 0.25), value: rowKeys)
            }
            .refreshable { await actions.sync() }
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    private var rowKeys: [String] {
        state.content.sections.flatMap { $0.rows.map(\.id) } + state.content.dismissed.map { "d" + $0.id } + [state.dismissedOpen ? "open" : ""]
    }

    @ViewBuilder private var content: some View {
        let c = state.content
        if c.loading {
            SkeletonList(rows: 6)
        } else if let error = c.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else {
            if let stale = c.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if c.empty {
                EmptyState(title: UpcomingDisplay.shared.EMPTY_TITLE, message: UpcomingDisplay.shared.EMPTY_BODY, icon: .calendar)
            }
            ForEach(c.sections, id: \.title) { section in
                VStack(alignment: .leading, spacing: QsSpacing.s) {
                    SectionHeader(text: section.title).padding(.top, QsSpacing.s)
                    QsListCard {
                        ForEach(Array(section.rows.enumerated()), id: \.element.id) { i, row in
                            if i > 0 { QsDivider() }
                            UpcomingRow(row: row, onOpen: actions.openSeries)
                        }
                    }
                }
            }
            if !c.dismissed.isEmpty {
                UpcomingDismissedCard(rows: c.dismissed, expanded: state.dismissedOpen, onToggle: actions.toggleDismissed, onBringBack: actions.bringBack)
                    .padding(.top, QsSpacing.s)
            }
            if !c.empty {
                InfoNote(text: UpcomingDisplay.shared.INFO_NOTE, icon: .tag)
                    .padding(.horizontal, QsSpacing.xs).padding(.vertical, QsSpacing.s)
            }
        }
    }
}

/// "Not recurring · 2": opens in place to the hidden merchants, each with "Bring back".
private struct UpcomingDismissedCard: View {
    let rows: [DismissedRowModel]
    let expanded: Bool
    let onToggle: () -> Void
    let onBringBack: (String) -> Void

    var body: some View {
        QsListCard {
            ExpandableRow(
                title: UpcomingDisplay.shared.NOT_RECURRING, trailing: "\(rows.count)", expanded: expanded, onToggle: onToggle,
                accessibilityLabel: rows.count == 1
                    ? String(localized: "upcoming_hidden_a11y_one", defaultValue: "Not recurring, 1 merchant hidden")
                    : String(localized: "upcoming_hidden_a11y_other", defaultValue: "Not recurring, \(rows.count) merchants hidden")
            ) {
                ForEach(rows, id: \.id) { row in
                    QsDivider()
                    HStack {
                        Text(row.merchant).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        QsTextButton(
                            text: UpcomingDisplay.shared.BRING_BACK,
                            accessibilityLabel: String(localized: "upcoming_bring_back_a11y", defaultValue: "Bring back \(row.merchant)"),
                            action: { onBringBack(row.id) }
                        )
                        .fixedSize()
                    }
                    .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.xs)
                    .frame(minHeight: QsSpacing.touchTarget)
                }
            }
        }
    }
}
