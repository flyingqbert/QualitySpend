import Foundation

/// Build-time settings from Info.plist (set per configuration in project.yml): Debug talks to the local backend and
/// offers dev sign-in; Cloud and Release use the production API with real sign-in only.
enum AppConfig {
    static let apiBaseUrl: String = (Bundle.main.object(forInfoDictionaryKey: "QSApiBaseUrl") as? String) ?? "http://localhost:8080"
    static let devAuthEnabled: Bool = (Bundle.main.object(forInfoDictionaryKey: "QSDevAuth") as? String) == "YES"
    static let version: String = (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "0.0.0"
    /// The domain Firebase email sign-in links use (same as Android's EMAIL_LINK_DOMAIN).
    static let emailLinkDomain = "qualityspend.firebaseapp.com"
    /// True while XCTest hosts the app: the app starts on fake data and shows nothing.
    static let isRunningTests = ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
}
