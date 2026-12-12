import Combine
import SwiftUI
@preconcurrency import Shared

/// The series sheet and its writes, for whichever screen hosts it (Overview's card, the Upcoming screen); Android
/// `UpcomingSeriesController`. Open a series, load its newest charges, "Not recurring" (closes the sheet; the toast
/// offers Undo), Undo and "Bring back". The repository updates optimistically and rolls back; a failed write shows
/// `AppError.message` here. What the sheet shows comes from shared `upcomingSheet`.
@MainActor @Observable
final class UpcomingSeriesController {
    /// The host's list and the device's date (the host observes the repository and sets them).
    var list: UpcomingList?
    var today: Kotlinx_datetimeLocalDate

    private var openId: String?
    private var charges: Loadable<NSArray> = Loadable(value: nil, loading: true, error: nil)
    /// Bumped when labels or categories load, so charge rows pick up their names.
    private var namesVersion = 0
    private var chargesTask: Task<Void, Never>?

    private let repos: SharedRepositories
    private let toasts: ToastCenter
    /// The app's: the writes (and the toast's Undo) outlive this screen.
    private let writes: UpcomingWrites

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        writes = app.upcomingWrites
        today = repos.clock.today()
        list = repos.upcoming.list.value.value
    }

    /// The open sheet; nil when closed, or when its series left the list (hidden, or gone after a refetch).
    var sheet: UpcomingSheetView? {
        guard let openId else { return nil }
        _ = namesVersion
        let categories = repos.categories
        let labels = repos.labels
        return UpcomingViewsKt.upcomingSheet(
            list: list, id: openId, localToday: today, charges: charges,
            categoryName: { categories.nameOf(id: $0) }, labelName: { labels.nameOf(id: $0) }
        )
    }

    func open(_ id: String) {
        openId = id
        charges = Loadable(value: nil, loading: true, error: nil)
        loadCharges(id)
        Task { [repos, weak self] in
            _ = try? await repos.labels.refresh()
            self?.namesVersion += 1
        }
    }

    func close() {
        chargesTask?.cancel()
        openId = nil
    }

    func retryCharges() {
        if let openId { loadCharges(openId) }
    }

    private func loadCharges(_ id: String) {
        chargesTask?.cancel()
        charges = Loadable(value: charges.value, loading: true, error: nil)
        chargesTask = Task { [repos, weak self] in
            guard let r = try? await repos.upcoming.charges(id: id), !Task.isCancelled, let self, self.openId == id else { return }
            switch onEnum(of: r) {
            case .ok(let ok): self.charges = Loadable(value: ok.value as? NSArray, loading: false, error: nil)
            case .err(let e): self.charges = Loadable(value: self.charges.value, loading: false, error: e.error)
            }
        }
    }

    /// "Not recurring": the sheet closes, the row leaves the list, and the toast offers Undo at once.
    func notRecurring(_ id: String) {
        guard let merchant = repos.upcoming.list.value.value?.item(id: id)?.merchant else { return }
        close()
        // Undo holds the repository, not this controller: it still works after the screen that showed it is gone.
        let (repos, toasts, writes) = (repos, toasts, writes)
        toasts.show(UpcomingDisplay.shared.dismissedMessage(merchant: merchant), undo: { writes.restore(id, repos: repos, toasts: toasts) })
        writes.run {
            if let r = try? await repos.upcoming.dismiss(id: id), case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }

    /// The toast's Undo: the row comes back where it was.
    func undo(_ id: String) { writes.restore(id, repos: repos, toasts: toasts) }

    /// "Bring back" a merchant hidden earlier.
    func bringBack(_ id: String) {
        guard let merchant = repos.upcoming.list.value.value?.dismissed.first(where: { $0.id == id })?.merchant else { return }
        writes.run { [repos, toasts] in
            guard let r = try? await repos.upcoming.restore(id: id) else { return toasts.show(AppErrorOffline.shared.writeMessage) }
            switch onEnum(of: r) {
            case .ok: toasts.show(UpcomingDisplay.shared.restoredMessage(merchant: merchant))
            case .err(let e): toasts.show(e.error.writeMessage)
            }
        }
    }

}

/// Upcoming's writes for the whole app (one per `AppContainer`). Not recurring, Undo and Bring back reach the server one
/// at a time, in the order they were tapped: an Undo tapped while its dismiss is in flight waits for it, so the restore
/// can't arrive first (and be undone by it). Owned by the app, so a toast's Undo runs after its screen has closed.
@MainActor
final class UpcomingWrites {
    private var last: Task<Void, Never>?

    func run(_ work: @escaping @MainActor () async -> Void) {
        let previous = last
        last = Task { @MainActor in
            await previous?.value
            await work()
        }
    }

    /// Undo / restore: a failure says `AppError.message` (the repository has already rolled back).
    func restore(_ id: String, repos: SharedRepositories, toasts: ToastCenter) {
        run {
            if let r = try? await repos.upcoming.restore(id: id), case .err(let e) = onEnum(of: r) { toasts.show(e.error.writeMessage) }
        }
    }
}

/// Upcoming's date check (plan §2.6 on iOS): the app comes to the foreground, or the calendar day changes while it's
/// open. The host refetches a list made for another day and redraws with the new date.
struct UpcomingDayCheck: ViewModifier {
    let perform: () -> Void
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            .onChange(of: scenePhase) { _, phase in if phase == .active { perform() } }
            .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged).receive(on: RunLoop.main)) { _ in perform() }
    }
}

extension View {
    func onUpcomingDayCheck(_ perform: @escaping () -> Void) -> some View { modifier(UpcomingDayCheck(perform: perform)) }
}
