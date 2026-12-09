import SwiftUI

/// The four tabs (Android `TopLevelDestination`). Each tab has its own navigation stack.
enum AppTab: Hashable, CaseIterable {
    case overview, transactions, budgets, accounts

    var title: String {
        switch self {
        case .overview: "Overview"
        case .transactions: "Transactions"
        case .budgets: "Budgets"
        case .accounts: "Accounts"
        }
    }

    var icon: QsIcon {
        switch self {
        case .overview: .overview
        case .transactions: .transactions
        case .budgets: .budgets
        case .accounts: .accounts
        }
    }
}

/// The signed-in shell: native tab bar tinted accent, the review badge on Transactions and the re-auth badge on
/// Accounts (a number and a VoiceOver phrase, never color alone).
struct MainTabs: View {
    @Environment(AppContainer.self) private var app

    var body: some View {
        let shell = app.shell
        TabView(selection: Bindable(app.router).tab) {
            ForEach(AppTab.allCases, id: \.self) { tab in
                NavigationStack { root(for: tab) }
                    .tabItem { Label { Text(tab.title) } icon: { tab.icon.image } }
                    .tag(tab)
                    .badge(badge(for: tab, shell: shell))
                    .accessibilityValue(badgeDescription(for: tab, shell: shell))
            }
        }
        .tint(QsColors.accent)
        .task(id: ObjectIdentifier(shell)) { await shell.run() }
    }

    @ViewBuilder private func root(for tab: AppTab) -> some View {
        switch tab {
        case .overview: OverviewRoute()
        case .transactions: TransactionsRoute()
        case .budgets: BudgetsRoute()
        default: TabRootScreen(tab: tab)
        }
    }

    private func badge(for tab: AppTab, shell: AppShellModel) -> Int {
        switch tab {
        case .transactions: shell.needsReviewCount
        case .accounts: shell.needsReauthCount
        default: 0
        }
    }

    private func badgeDescription(for tab: AppTab, shell: AppShellModel) -> String {
        switch tab {
        case .transactions where shell.needsReviewCount > 0: "\(shell.needsReviewCount) need review"
        case .accounts where shell.needsReauthCount > 0: shell.needsReauthCount == 1 ? "1 needs attention" : "\(shell.needsReauthCount) need attention"
        default: ""
        }
    }
}
