import SwiftUI
@preconcurrency import Shared

/// Year in review, pushed from Overview's calendar button.
struct YearInReviewRoute: View {
    let year: Int
    /// A month's card: Overview on that month.
    let onOpenMonth: (Kotlinx_datetimeYearMonth) -> Void
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: YearInReviewModel?

    var body: some View {
        Group {
            if let model {
                YearInReviewContent(state: model.state, actions: .init(model, onBack: { dismiss() }, onOpenMonth: onOpenMonth))
                    .onChange(of: model.state.switcher.title) { _, year in AccessibilityNotification.Announcement(year).post() }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = YearInReviewModel(app: app, year: year) } }
    }
}

struct YearInReviewActions {
    var back: () -> Void = {}
    var openMonth: (Kotlinx_datetimeYearMonth) -> Void = { _ in }
    var previousYear: () -> Void = {}
    var nextYear: () -> Void = {}
    var retry: () -> Void = {}
    var sync: () async -> Void = {}

    init() {}

    @MainActor init(_ m: YearInReviewModel, onBack: @escaping () -> Void, onOpenMonth: @escaping (Kotlinx_datetimeYearMonth) -> Void) {
        back = onBack
        openMonth = onOpenMonth
        previousYear = m.previousYear
        nextYear = m.nextYear
        retry = m.retry
        sync = { await m.sync() }
    }
}

/// A calendar year: its total, then a card per month. Stateless; snapshots render this.
struct YearInReviewContent: View {
    let state: YearInReviewUiState
    var actions = YearInReviewActions()

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: YearReviewDisplay.shared.TITLE, onBack: actions.back, backLabel: YearReviewDisplay.shared.BACK_LABEL)
            ScrollView {
                VStack(spacing: QsSpacing.m) {
                    switcher
                    if let error = state.error {
                        ErrorState(message: error, onRetry: actions.retry)
                    } else if let review = state.review {
                        if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
                        total(review)
                        MonthAmountGrid(months: review.months, onOpen: actions.openMonth)
                    } else {
                        skeleton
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

    /// Budgets' month switcher, for years.
    private var switcher: some View {
        let s = state.switcher
        return HStack(spacing: QsSpacing.s) {
            StepButton(icon: .chevronLeft, label: s.previousLabel, enabled: s.previousYear != nil, action: actions.previousYear)
            Text(s.title).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity)
                .accessibilityAddTraits(.isHeader)
            StepButton(icon: .chevronRight, label: s.nextLabel, enabled: s.nextYear != nil, action: actions.nextYear)
        }
    }

    private func total(_ review: YearReviewModel) -> some View {
        QsCard(spacing: QsSpacing.xs) {
            Text(review.heading).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted)
            MoneyText(text: review.total, style: QsType.heroAmount)
            if let empty = review.emptyText { Text(empty).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
        }
        .accessibilityElement(children: .combine)
    }

    /// A year's first load, shaped like the total and the grid. One VoiceOver stop.
    private var skeleton: some View {
        VStack(spacing: QsSpacing.m) {
            QsCard(spacing: QsSpacing.m) {
                Capsule().fill(QsColors.hairline).frame(width: 120, height: 12)
                RoundedRectangle(cornerRadius: QsRadius.control).fill(QsColors.hairline).frame(width: 176, height: 32)
            }
            MonthAmountGridSkeleton()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(YearReviewDisplay.shared.LOADING_LABEL)
    }
}
