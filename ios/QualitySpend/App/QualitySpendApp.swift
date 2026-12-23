import SwiftUI
@preconcurrency import GoogleSignIn

@main
struct QualitySpendApp: App {
    /// Owns the container, so a notification that launched the app reaches it (`didFinishLaunching` sets the delegate).
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            if let app = delegate.app {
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

/// The app's container and the UIKit callbacks push needs (delivery.md §6.2): the notification delegate at launch, and
/// the APNs token or its failure.
final class AppDelegate: NSObject, UIApplicationDelegate {
    let app: AppContainer? = AppConfig.isRunningTests ? nil : AppContainer.live()

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        app?.push?.start()
        return true
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        app?.push?.didRegister(apnsToken: deviceToken)
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        app?.push?.didFailToRegister(error)
    }
}
