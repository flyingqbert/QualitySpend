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
                        if GIDSignIn.sharedInstance.handle(url) { return }
                        Task { await app.auth.handleEmailLink(url.absoluteString) }
                    }
            } else {
                // Hosting unit / snapshot tests: they build their own containers on fake data.
                Color.clear
            }
        }
    }
}
