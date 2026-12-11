import Foundation
@preconcurrency import Shared

/// Year in review (Android `YearInReviewUiState`).
struct YearInReviewUiState {
    /// Stays while a year loads or fails, so the arrows always lead somewhere.
    var switcher: YearSwitcherModel
    /// Nil until the year has loaded.
    var review: YearReviewModel?
    var error: String?
    var staleError: String?
    var syncing = false

    var loading: Bool { review == nil && error == nil }

    /// Pure mapper (Android `yearInReviewUiState`). `firstYear`: the first year with spending, from whichever year
    /// loaded last; nil until one has.
    static func map(year: Int32, source: Loadable<SpendingYear>, firstYear: KotlinInt?, today: Kotlinx_datetimeLocalDate, syncing: Bool = false) -> Self {
        let display = YearReviewDisplay.shared
        let error = source.error?.readMessage
        return Self(
            switcher: display.switcher(year: year, firstYear: source.value.map { KotlinInt(value: $0.firstYear) } ?? firstYear, today: today),
            review: source.value.map { display.model(y: $0, today: today) },
            error: source.value == nil ? error : nil,
            staleError: source.value != nil ? error : nil,
            syncing: syncing
        )
    }
}

/// Year in review (Android `YearInReviewViewModel`): what each month of one calendar year spent. Opens on Overview's
/// year; the arrows move between years. Watches its year as long as the screen exists, so an edit made on another tab
/// reloads it instead of dropping it.
@MainActor @Observable
final class YearInReviewModel {
    private(set) var state: YearInReviewUiState

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let observers = Observers()
    private var year: Int32
    private var source: Loadable<SpendingYear>
    /// Carried over while the next year loads.
    private var firstYear: KotlinInt?

    init(app: AppContainer, year: Int) {
        repos = app.repos
        toasts = app.toasts
        self.year = Int32(year)
        let source = app.repos.overview.spendingYear(year: Int32(year)).value
        self.source = source
        state = YearInReviewUiState.map(year: Int32(year), source: source, firstYear: nil, today: app.repos.clock.today())
        show(Int32(year))
    }

    private func show(_ y: Int32) {
        year = y
        let flow = repos.overview.spendingYear(year: y)
        apply(flow.value)
        observers.start("year") { [weak self] in await flow.observe { [weak self] in self?.apply($0) } }
        refresh()
    }

    private func apply(_ s: Loadable<SpendingYear>) {
        source = s
        if let first = s.value?.firstYear { firstYear = KotlinInt(value: first) }
        remap()
    }

    private func remap() {
        state = YearInReviewUiState.map(year: year, source: source, firstYear: firstYear, today: repos.clock.today(), syncing: state.syncing)
    }

    private func refresh() { Task { [repos, year] in _ = try? await repos.overview.refreshSpendingYear(year: year) } }

    // MARK: Actions

    func previousYear() { if let y = state.switcher.previousYear { show(y.int32Value) } }
    func nextYear() { if let y = state.switcher.nextYear { show(y.int32Value) } }
    func retry() { refresh() }

    func sync() async {
        guard !state.syncing else { return }
        state.syncing = true
        let r = try? await repos.connections.syncAll()
        _ = try? await repos.overview.refreshSpendingYear(year: year)
        state.syncing = false
        toasts.show(TransactionsModel.syncMessage(r))
    }
}
