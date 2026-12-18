import SwiftUI
@preconcurrency import Shared

/// Retirement, pushed from Overview's card.
struct RetirementRoute: View {
    /// Said once when this opens in the Add person wizard's place (Overview's empty card): a failed link.
    var initialNotice: RetirementLinkOutcome? = nil
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var model: RetirementModel?
    @State private var addingPerson = false
    /// From the Add person wizard: said here once it has closed (a failed link, or a move with Undo).
    @State private var notice: RetirementLinkOutcome?

    var body: some View {
        Group {
            if let model {
                RetirementContent(state: model.state, actions: RetirementActions(model, addPerson: { addingPerson = true }), onBack: { dismiss() })
                    .task { await model.run() }
                    .retirementSheets(model)
                    .navigationDestination(isPresented: $addingPerson) {
                        AddRetirementPersonRoute(onSaved: { saved in
                            notice = saved
                            addingPerson = false
                        })
                    }
                    .onChange(of: addingPerson) { _, open in
                        if !open, let n = notice {
                            notice = nil
                            model.showNotice(n)
                        }
                    }
                    // A bank fixed from a paused Balance sheet: read again (the person is Linked once it synced).
                    .onChange(of: app.plaid.fixedCount) { model.bankFixed() }
                    // A peek ends when this screen stops: background, or navigating on.
                    .onChange(of: scenePhase) { _, phase in if phase != .active { model.maskAll() } }
                    .onDisappear { model.maskAll() }
            } else {
                Color.clear
            }
        }
        .onAppear {
            guard model == nil else { return }
            let m = RetirementModel(app: app)
            model = m
            if let initialNotice { m.showNotice(initialNotice) }
        }
    }
}

/// Answer up front, controls docked: the chart, Together (for two), a card per person, the assumptions, then "Add a
/// person". Stateless; snapshots render this.
struct RetirementContent: View {
    let state: RetirementUiState
    let actions: RetirementActions
    var onBack: () -> Void = {}

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Retirement", onBack: onBack)
            ScrollView {
                RetirementCardsList(state: state, actions: actions)
                    .padding(.horizontal, QsSpacing.gutter)
                    .padding(.top, QsSpacing.s)
                    .padding(.bottom, QsSpacing.l)
            }
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let dock = state.dock {
                RetirementDock(group: dock, expanded: state.returnsExpanded, actions: actions)
                    .qsToastsStayAbove()
                    // VoiceOver reads the answer right after the title.
                    .accessibilityElement(children: .contain)
                    .accessibilitySortPriority(1)
            }
        }
    }
}

struct RetirementCardsList: View {
    let state: RetirementUiState
    let actions: RetirementActions

    var body: some View {
        VStack(spacing: QsSpacing.m) {
            if state.loading {
                SkeletonList()
            } else if let error = state.error {
                ErrorState(message: error, onRetry: actions.retry)
            } else {
                if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
                if state.empty {
                    EmptyState(
                        title: "See what your savings pay each month", message: "Type in each person's balance, contributions and dates. Up to 2 people.",
                        icon: .person, actionLabel: "Add a person", onAction: actions.addPerson
                    )
                } else {
                    if let chart = state.chart { RetirementChartCard(group: chart, showTable: state.showTable, actions: actions) }
                    if let together = state.together { RetirementTogetherCard(group: together) { actions.togglePeek(RetirementPeekTogether.shared) } }
                    ForEach(state.people, id: \.id) { RetirementPersonCardView(group: $0.person, actions: actions) }
                    assumptions
                    addPerson
                }
            }
        }
    }

    private var assumptions: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Changes save as you make them: returns for the household, answers per person. Spend it down ends at $0 after the years you set; keep the principal lives on returns only. Returns are yearly averages; contributions stop when someone stops working; no raises, inflation or Social Security.")
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                .fixedSize(horizontal: false, vertical: true)
            if let reset = state.resetReturnsText { QsTextButton(text: reset, action: actions.resetReturns).fixedSize().padding(.leading, -QsSpacing.m) }
        }
        .padding(.horizontal, QsSpacing.xs)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private var addPerson: some View {
        if state.canAddPerson {
            QsListCard { NavigationRow(title: "Add a person", icon: .plus, showChevron: false, accent: true, action: actions.addPerson) }
        } else {
            // Off with the reason, not hidden.
            QsCard(padding: EdgeInsets(top: 10, leading: QsSpacing.l, bottom: 10, trailing: QsSpacing.l)) {
                HStack(spacing: QsSpacing.m) {
                    QsIconView(.person)
                    VStack(alignment: .leading, spacing: 0) {
                        Text("Add a person").qsStyle(QsType.bodyMedium)
                        Text("A plan covers up to 2 people").qsStyle(QsType.caption)
                    }
                }
                .foregroundStyle(QsColors.muted)
                .accessibilityElement(children: .combine)
            }
        }
    }
}
