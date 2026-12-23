import SwiftUI
@preconcurrency import Shared

/// The Upcoming screen's state (Android `UpcomingUiState`): what the list shows is shared `upcomingScreen`; iOS adds only
/// Sync now and the open "Not recurring" group.
struct UpcomingUiState {
    var content = UpcomingScreenModel(loading: true, error: nil, staleError: nil, empty: false, sections: [], dismissed: [])
    var dismissedOpen = false
    var syncing = false

    /// Pure mapper (Android `upcomingUiState`).
    static func map(source: Loadable<UpcomingList>, localToday: Kotlinx_datetimeLocalDate, local: UpcomingUiState) -> UpcomingUiState {
        var s = local
        s.content = UpcomingViewsKt.upcomingScreen(source: source, localToday: localToday)
        return s
    }
}

/// Upcoming, pushed from Overview's card "See all" (Android `UpcomingViewModel`): every series by section, the hidden
/// merchants, and the series sheet. The list is the repository's (the one Overview's card shows); a list made for
/// another day shows absolute dates and no totals until a refetch succeeds. Pull to refresh = Sync now, then a refetch.
@MainActor @Observable
final class UpcomingModel {
    private(set) var state = UpcomingUiState()
    let series: UpcomingSeriesController

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private var source: Loadable<UpcomingList>
    private var local = UpcomingUiState()
    private let observers = Observers()

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        series = UpcomingSeriesController(app: app)
        source = app.repos.upcoming.list.value
        remap()
        // Kept while a purchase is pushed on top, so the list is current on the way back.
        observers.start("list") { [weak self, repos] in
            await repos.upcoming.list.observe { [weak self] in
                self?.source = $0
                self?.remap()
            }
        }
        Task { [repos] in _ = try? await repos.upcoming.refreshIfStale() }
        Task { [repos] in _ = try? await repos.categories.refresh() }
        Task { [repos] in _ = try? await repos.labels.refresh() }
    }

    private func remap() {
        let today = repos.clock.today()
        state = UpcomingUiState.map(source: source, localToday: today, local: local)
        series.list = source.value
        series.today = today
    }

    private func update(_ change: (inout UpcomingUiState) -> Void) {
        change(&local)
        remap()
    }

    // MARK: Actions

    func retry() { Task { [repos] in _ = try? await repos.upcoming.refresh() } }

    /// Foreground, the day changed, or back on screen: refetch a list made for another day, and redraw with today's date.
    func checkDay() {
        remap()
        Task { [repos] in _ = try? await repos.upcoming.refreshIfStale() }
    }

    func toggleDismissed() { update { $0.dismissedOpen.toggle() } }

    /// A notification's series (events.md §2.3, shared `NotificationOpening.series`): its sheet, or a message when it was
    /// charged meanwhile, hidden or gone.
    func openFromNotification(_ id: String) {
        Task { [repos, toasts, series] in
            guard let outcome = try? await NotificationOpening.shared.series(repo: repos.upcoming, id: id) else { return }
            switch onEnum(of: outcome) {
            case .open(let o): series.open(o.seriesId)
            case .gone(let g): toasts.show(g.message)
            }
        }
    }

    func sync() async {
        guard !local.syncing else { return }
        update { $0.syncing = true }
        let r = try? await repos.connections.syncAll()
        _ = try? await repos.upcoming.refresh()
        update { $0.syncing = false }
        toasts.show(TransactionsModel.syncMessage(r))
    }
}
