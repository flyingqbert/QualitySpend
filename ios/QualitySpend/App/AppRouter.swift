import SwiftUI
@preconcurrency import Shared

/// Where another screen sends Transactions (Overview's "3 need review" and its category rows).
struct TransactionsRequest: Equatable {
    let id = UUID()
    var view: TxnView = .all
    var categoryId: String?
    var month: Kotlinx_datetimeYearMonth?

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// Where Overview sends Budgets: a side, whatever was shown last, and (See all budgets) its month.
struct BudgetsRequest: Equatable {
    let id = UUID()
    var view: BudgetsView
    /// Nil: the month Budgets is on.
    var month: Kotlinx_datetimeYearMonth?

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// Opens Join a family, with the code when an invite link brought it.
struct JoinFamilyRequest: Identifiable {
    let id = UUID()
    var code: String?
}

/// A notification's Accounts: the re-auth row's bank, (Fix connection) the bank whose update flow opens once, and (a
/// balance alert) the account whose row is scrolled to and focused once.
struct AccountsRequest: Equatable {
    let id = UUID()
    var fixConnectionId: String?
    var accountId: String?

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// A notification's Upcoming, over Overview, with its one series' sheet when set.
struct UpcomingRequest: Equatable {
    let id = UUID()
    var seriesId: String?

    static func == (a: Self, b: Self) -> Bool { a.id == b.id }
}

/// The selected tab, and hand-offs between tabs.
@MainActor @Observable
final class AppRouter {
    var tab: AppTab = .overview
    /// Read and cleared by the Transactions tab.
    var transactionsRequest: TransactionsRequest?

    /// What Budgets shows next; read and cleared by the Budgets tab.
    var budgetsRequest: BudgetsRequest?
    /// The screens pushed on the Budgets tab; a request starts from none.
    var budgetsPath = NavigationPath()
    /// The screens pushed on the Transactions tab (a notification's purchase to review).
    var transactionsPath = NavigationPath()
    /// Read and cleared by Accounts (a re-auth notification or a balance alert).
    var accountsRequest: AccountsRequest?
    /// Read and cleared by Overview, which pushes Upcoming (an Upcoming notification).
    var upcomingRequest: UpcomingRequest?

    /// The Join a family sheet is open (code from an invite link, or nil to type or scan one).
    var joinFamily: JoinFamilyRequest?
    /// A notification's tap or Fix connection reached the app on this run (Getting started waits for the next start).
    private(set) var openedFromNotification = false
    /// Bumped after joining or leaving a family: every tab's data is someone else's now, so the app shows Overview.
    private(set) var familyChanges = 0

    func openJoinFamily(code: String? = nil) { joinFamily = JoinFamilyRequest(code: code) }
    func closeJoinFamily() { joinFamily = nil }

    func familyLeftOrJoined() {
        familyChanges += 1
        budgetsPath = NavigationPath()
        transactionsPath = NavigationPath()
        tab = .overview
    }

    /// An invite link (`https://qualityspend.web.app/join?code=…`): opens the join sheet; false when it isn't one.
    func handleInviteLink(_ url: URL) -> Bool {
        guard url.path == "/join", let code = InviteCodes.shared.fromPayload(payload: url.absoluteString) else { return false }
        openJoinFamily(code: code)
        return true
    }

    /// Budgets on `view` (and `month`), with nothing pushed on top of it.
    func openBudgets(_ view: BudgetsView, month: Kotlinx_datetimeYearMonth? = nil) {
        budgetsRequest = BudgetsRequest(view: view, month: month)
        budgetsPath = NavigationPath()
        tab = .budgets
    }

    func openTransactions(_ request: TransactionsRequest) {
        transactionsRequest = request
        tab = .transactions
    }

    /// A notification's tap or Fix connection (shared `NotificationRoute`, events.md §2): the tab, then the pushed screen,
    /// as on Android. Each tab reads its request when it shows.
    func open(_ route: NotificationRoute) {
        openedFromNotification = true
        switch onEnum(of: route) {
        case .categoryMonth(let r):
            guard let month = Self.month(r.month) else { return openBudgets(.spending) }
            openBudgets(.spending, month: month)
            budgetsPath.append(BudgetsDestination.category(id: r.categoryId, month: month))
        case .budgets(let r):
            openBudgets(.spending, month: r.month.flatMap(Self.month))
        case .accounts(let r):
            accountsRequest = AccountsRequest(fixConnectionId: r.fixConnectionId, accountId: r.accountId)
            tab = .accounts
        case .upcoming(let r):
            upcomingRequest = UpcomingRequest(seriesId: r.seriesId)
            tab = .overview
        case .review(let r):
            transactionsPath = NavigationPath()
            openTransactions(TransactionsRequest(view: .needsReview))
            if let id = r.transactionId { transactionsPath.append(TransactionRoute(id: id, fromReview: true)) }
        }
    }

    /// "2026-12" → December 2026.
    static func month(_ s: String) -> Kotlinx_datetimeYearMonth? {
        let parts = s.split(separator: "-")
        guard parts.count == 2, let y = Int32(parts[0]), let m = Int32(parts[1]), (1...12).contains(m) else { return nil }
        return Kotlinx_datetimeYearMonth(year: y, month: m)
    }
}
