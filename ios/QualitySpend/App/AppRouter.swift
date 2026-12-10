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

/// Opens Join a family, with the code when an invite link brought it.
struct JoinFamilyRequest: Identifiable {
    let id = UUID()
    var code: String?
}

/// The selected tab, and hand-offs between tabs.
@MainActor @Observable
final class AppRouter {
    var tab: AppTab = .overview
    /// Read and cleared by the Transactions tab.
    var transactionsRequest: TransactionsRequest?

    /// The side of Budgets to show next (Overview's "All goals"); read and cleared by the Budgets tab.
    var budgetsRequest: BudgetsView?

    /// The Join a family sheet is open (code from an invite link, or nil to type or scan one).
    var joinFamily: JoinFamilyRequest?
    /// Bumped after joining or leaving a family: every tab's data is someone else's now, so the app shows Overview.
    private(set) var familyChanges = 0

    func openJoinFamily(code: String? = nil) { joinFamily = JoinFamilyRequest(code: code) }
    func closeJoinFamily() { joinFamily = nil }

    func familyLeftOrJoined() {
        familyChanges += 1
        tab = .overview
    }

    /// An invite link (`https://qualityspend.web.app/join?code=…`): opens the join sheet; false when it isn't one.
    func handleInviteLink(_ url: URL) -> Bool {
        guard url.path == "/join", let code = InviteCodes.shared.fromPayload(payload: url.absoluteString) else { return false }
        openJoinFamily(code: code)
        return true
    }

    func openBudgets(_ view: BudgetsView) {
        budgetsRequest = view
        tab = .budgets
    }

    func openTransactions(_ request: TransactionsRequest) {
        transactionsRequest = request
        tab = .transactions
    }
}
