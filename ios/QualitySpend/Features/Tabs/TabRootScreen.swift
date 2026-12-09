import SwiftUI

/// A tab's root until its real screen lands (plan phases I2–I6). Accounts carries "Sign out of this device" and, in
/// Debug, the design system catalog, so the shell can be used end to end now.
struct TabRootScreen: View {
    let tab: AppTab
    @Environment(AppContainer.self) private var app
    @State private var signingOut = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                QsTopBar(title: tab.title)
                VStack(spacing: QsSpacing.m) {
                    EmptyState(title: "\(tab.title) is coming next", message: Self.phase(tab), icon: tab.icon)
                    if tab == .accounts { accountsActions }
                }
                .padding(.horizontal, QsSpacing.gutter)
            }
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    private var accountsActions: some View {
        VStack(spacing: QsSpacing.m) {
            #if DEBUG
            NavigationLink { CatalogScreen() } label: {
                QsCard {
                    HStack {
                        Text("Design system catalog").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                        Spacer()
                        QsIconView(.chevronRight).foregroundStyle(QsColors.muted)
                    }
                }
            }
            .buttonStyle(QsPressStyle())
            #endif
            QsSecondaryButton(text: "Sign out of this device", icon: .signOut, size: .large, loading: signingOut, loadingText: "Signing out…") {
                signingOut = true
                Task {
                    await app.session.signOutThisDevice()
                    signingOut = false
                }
            }
        }
    }

    static func phase(_ tab: AppTab) -> String {
        switch tab {
        case .overview: "The Overview cards arrive in phase I3."
        case .transactions: "Review, categorize and split arrive in phase I2."
        case .budgets: "Budgets, Bills, Categories and Rules arrive in phase I4."
        case .accounts: "Banks, devices and Family arrive in phase I5."
        }
    }
}
