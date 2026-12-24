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
    /// Getting started, hosted once here so it opens over whichever tab shows (and replays from Accounts).
    @State private var welcome: WelcomeModel?

    var body: some View {
        let shell = app.shell
        tabs(shell)
            .environment(welcome)
            .onAppear { if welcome == nil { welcome = WelcomeModel(app: app) } }
            .welcomeHost(welcome, app: app)
    }

    private func tabs(_ shell: AppShellModel) -> some View {
        TabView(selection: Bindable(app.router).tab) {
            ForEach(AppTab.allCases, id: \.self) { tab in
                stack(for: tab)
                    .tabItem { Label { Text(tab.title) } icon: { tab.icon.image } }
                    .tag(tab)
                    .badge(badge(for: tab, shell: shell))
                    .accessibilityValue(badgeDescription(for: tab, shell: shell))
            }
        }
        .tint(QsColors.accent)
        // Joined or left a family: every tab's data changed hands, so each tab starts fresh (Overview is selected).
        .id(app.router.familyChanges)
        .task(id: ObjectIdentifier(shell)) { await shell.run() }
        .qsSheet(item: Bindable(app.router).joinFamily) { JoinFamilyRoute(request: $0) }
    }

    /// Budgets' and Transactions' paths are the router's: Overview's "See all budgets" and notification taps set them.
    @ViewBuilder private func stack(for tab: AppTab) -> some View {
        if tab == .budgets {
            NavigationStack(path: Bindable(app.router).budgetsPath) { root(for: tab) }
        } else if tab == .transactions {
            NavigationStack(path: Bindable(app.router).transactionsPath) { root(for: tab) }
        } else {
            NavigationStack { root(for: tab) }
        }
    }

    @ViewBuilder private func root(for tab: AppTab) -> some View {
        switch tab {
        case .overview: OverviewRoute()
        case .transactions: TransactionsRoute()
        case .budgets: BudgetsRoute()
        case .accounts: AccountsRoute()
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
