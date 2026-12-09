import Foundation
import UIKit
@preconcurrency import Shared

enum AuthState: Equatable {
    /// Reading persisted state at launch (a frame).
    case unknown
    /// `message` explains why, when the server signed us out ("This device was signed out…").
    case signedOut(message: String?)
    case signedIn(method: SignInMethod, displayName: String?)
}

/// The app's single source of truth for "who is signed in" (Android `AuthManager`):
/// - Firebase (Google / Apple / email link) when `GoogleService-Info.plist` is bundled;
/// - Debug only: "Continue as dev user" → `Bearer dev-<name>` (backend `DEV_AUTH_ENABLED`).
/// The bearer token itself comes from `tokens` (the shared `AuthProvider`), which any thread may ask.
/// Signing out of the server session is `SessionController`'s job; this class only owns credentials.
@MainActor @Observable
final class AuthManager {
    private(set) var state: AuthState = .unknown
    let tokens: TokenSource
    let devAuthEnabled: Bool
    var firebaseConfigured: Bool { firebase != nil }

    private let prefs: AppPreferences
    private let firebase: AuthGateway?

    init(prefs: AppPreferences, firebase: AuthGateway?, devAuthEnabled: Bool = AppConfig.devAuthEnabled) {
        self.prefs = prefs
        self.firebase = firebase
        self.devAuthEnabled = devAuthEnabled
        self.tokens = TokenSource(firebase: firebase)
        if devAuthEnabled, let dev = prefs.devUser {
            tokens.devUser = dev
            state = .signedIn(method: .dev, displayName: dev)
        } else if let firebase, firebase.isSignedIn {
            state = .signedIn(method: .google, displayName: firebase.displayName)
        } else {
            state = .signedOut(message: nil)
        }
    }

    func signInAsDev(_ name: String) {
        precondition(devAuthEnabled, "Dev sign-in is debug-only")
        let clean = Self.devName(name)
        prefs.devUser = clean
        tokens.devUser = clean
        state = .signedIn(method: .dev, displayName: clean)
    }

    /// Lowercase letters, digits, `_` and `-`; anything else becomes `-`; empty is "matt" (same as Android).
    nonisolated static func devName(_ raw: String) -> String {
        let lowered = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let mapped = String(lowered.map { c in
            (c.isASCII && (c.isLetter || c.isNumber)) || c == "_" || c == "-" ? c : "-"
        })
        return mapped.isEmpty ? "matt" : mapped
    }

    func signInWithGoogle(presenting: UIViewController) async throws {
        guard let firebase else { throw SignInFailure.notConfigured("Google") }
        try await firebase.signInWithGoogle(presenting: presenting)
        state = .signedIn(method: .google, displayName: firebase.displayName)
    }

    func signInWithApple() async throws {
        guard let firebase else { throw SignInFailure.notConfigured("Apple") }
        try await firebase.signInWithApple()
        state = .signedIn(method: .apple, displayName: firebase.displayName)
    }

    func sendEmailLink(_ email: String) async throws {
        guard let firebase else { throw SignInFailure.notConfigured("Email") }
        try await firebase.sendEmailLink(to: email)
        prefs.pendingEmail = email
    }

    /// Called with every incoming URL. Returns true when it was an email sign-in link (handled, successfully or not).
    @discardableResult
    func handleEmailLink(_ link: String) async -> Bool {
        guard let firebase, firebase.isEmailLink(link) else { return false }
        guard let email = prefs.pendingEmail else {
            state = .signedOut(message: "Open the sign-in link on the phone you requested it from.")
            return true
        }
        do {
            try await firebase.completeEmailLink(email: email, link: link)
            prefs.pendingEmail = nil
            state = .signedIn(method: .email, displayName: firebase.displayName)
        } catch {
            state = .signedOut(message: "That sign-in link has expired. Send a new one.")
        }
        return true
    }

    /// Delete account, after the server deleted our data: removes the Firebase user too (best effort).
    func deleteFirebaseUser() async {
        await firebase?.deleteCurrentUser()
    }

    /// Drops local credentials. `message` is shown on the sign-in screen.
    func signOutLocally(message: String? = nil) {
        tokens.devUser = nil
        prefs.devUser = nil
        firebase?.signOut()
        state = .signedOut(message: message)
    }
}

/// The shared `AuthProvider`: Kotlin asks it for a bearer token on every request, from its own threads.
final class TokenSource: NSObject, AuthProvider, @unchecked Sendable {
    private let lock = NSLock()
    private var _devUser: String?
    private let firebase: AuthGateway?

    init(firebase: AuthGateway?) {
        self.firebase = firebase
    }

    var devUser: String? {
        get { lock.withLock { _devUser } }
        set { lock.withLock { _devUser = newValue } }
    }

    /// SKIE exposes the Kotlin `suspend fun token` to implementers as `__token(forceRefresh:completionHandler:)`.
    func __token(forceRefresh: Bool, completionHandler: @escaping @Sendable (String?, (any Error)?) -> Void) {
        if let dev = devUser {
            completionHandler("dev-\(dev)", nil)
            return
        }
        guard let firebase else {
            completionHandler(nil, nil)
            return
        }
        Task {
            let token = try? await firebase.idToken(forceRefresh: forceRefresh)
            completionHandler(token, nil)
        }
    }
}
