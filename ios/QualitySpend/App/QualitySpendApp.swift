import SwiftUI
@preconcurrency import GoogleSignIn

@main
struct QualitySpendApp: App {
    @State private var app: AppContainer? = AppConfig.isRunningTests ? nil : AppContainer.live()

    var body: some Scene {
        WindowGroup {
            if let app {
                AppRoot()
                    .environment(app)
                    .onOpenURL { url in
                        if app.router.handleInviteLink(url) { return }
                        if GIDSignIn.sharedInstance.handle(url) { return }
                        Task { await app.auth.handleEmailLink(url.absoluteString) }
                    }
                    // Universal links (invite links, once the app has its associated domain).
                    .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                        if let url = activity.webpageURL { _ = app.router.handleInviteLink(url) }
                    }
            } else {
                // Hosting unit / snapshot tests: they build their own containers on fake data.
                Color.clear
            }
        }
    }
}
