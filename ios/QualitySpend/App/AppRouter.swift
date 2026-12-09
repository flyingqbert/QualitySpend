import Foundation
@preconcurrency import Shared

/// Where another screen sends Transactions (Overview's "3 need review" and its category rows).
struct TransactionsRequest: Equatable {
    let id = UUID()
    var view: TxnView = .all
    var categoryId: String?
    var month: Kotlinx_datetimeYearMonth?

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// The selected tab, and hand-offs between tabs.
@MainActor @Observable
final class AppRouter {
    var tab: AppTab = .overview
    /// Read and cleared by the Transactions tab.
    var transactionsRequest: TransactionsRequest?

    func openTransactions(_ request: TransactionsRequest) {
        transactionsRequest = request
        tab = .transactions
    }
}
