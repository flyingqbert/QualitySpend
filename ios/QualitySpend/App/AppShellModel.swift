import Foundation
@preconcurrency import Shared

/// What the tab bar needs across tabs (Android `AppShellViewModel`): the Transactions badge (needs-review count,
/// instant through the optimistic queue) and the Accounts attention badge (connections needing re-auth).
@MainActor @Observable
final class AppShellModel {
    private(set) var needsReviewCount = 0
    private(set) var needsReauthCount = 0

    private let transactions: TransactionsRepository
    private let connections: ConnectionsRepository

    init(transactions: TransactionsRepository, connections: ConnectionsRepository) {
        self.transactions = transactions
        self.connections = connections
        needsReviewCount = Int(transactions.reviewQueue.value.count)
    }

    /// Run from the shell's `.task`: loads the badges and follows them until the shell goes away.
    func run() async {
        refresh()
        async let review: Void = transactions.reviewQueue.observe { [weak self] queue in
            self?.needsReviewCount = Int(queue.count)
        }
        async let reauth: Void = connections.connections.observe { [weak self] loadable in
            let list = (loadable.value as? [Connection]) ?? []
            self?.needsReauthCount = list.filter { $0.status == .needsReauth }.count
        }
        _ = await (review, reauth)
    }

    /// Reload the badges (also after joining or leaving a family swapped the data set).
    func refresh() {
        Task { [transactions] in try? await transactions.refreshReviewQueue() }
        Task { [connections] in _ = try? await connections.refresh() }
    }
}
