import SwiftUI

/// The sign-in gate: Sign in when signed out, the tabbed app when signed in (Android `AppRoot`).
struct AppRoot: View {
    @Environment(AppContainer.self) private var app

    var body: some View {
        Group {
            switch app.auth.state {
            case .unknown:
                QsColors.ground.ignoresSafeArea()
            case let .signedOut(message):
                SignInRoute(signedOutMessage: message)
            case .signedIn:
                MainTabs()
                    .task { app.session.onSignedIn() }
            }
        }
        .qsToasts(app.toasts)
    }
}
