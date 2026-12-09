import UIKit
@preconcurrency import FirebaseAuth
@preconcurrency import FirebaseCore
@preconcurrency import GoogleSignIn

/// Firebase Auth (Android `FirebaseAuthGateway`). Only made when `GoogleService-Info.plist` is bundled: see `make()`.
///
/// ⛔ Lock-in gate G3 (ios/PLAN.md §7a): Apple sign-in for production users ties them to the Apple team that owns
/// the Services ID. Until Matt passes G3, `SignInScreen` offers Apple in Debug builds only.
@MainActor
final class FirebaseAuthGateway: AuthGateway {
    private let auth: Auth

    private init(auth: Auth) {
        self.auth = auth
    }

    /// Configures Firebase when the plist is present (it's git-ignored, like Android's google-services.json).
    static func make() -> FirebaseAuthGateway? {
        guard Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil else { return nil }
        if FirebaseApp.app() == nil { FirebaseApp.configure() }
        return FirebaseAuthGateway(auth: Auth.auth())
    }

    var isSignedIn: Bool { auth.currentUser != nil }
    var displayName: String? { auth.currentUser?.displayName ?? auth.currentUser?.email }

    nonisolated func idToken(forceRefresh: Bool) async throws -> String? {
        guard let user = Auth.auth().currentUser else { return nil }
        return try await user.getIDToken(forcingRefresh: forceRefresh)
    }

    func signInWithGoogle(presenting: UIViewController) async throws {
        guard let clientID = FirebaseApp.app()?.options.clientID else { throw SignInFailure.notConfigured("Google") }
        GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: clientID)
        let result: GIDSignInResult
        do {
            result = try await GIDSignIn.sharedInstance.signIn(withPresenting: presenting)
        } catch let error as NSError where error.domain == kGIDSignInErrorDomain && error.code == GIDSignInError.canceled.rawValue {
            throw SignInFailure.cancelled
        } catch {
            throw SignInFailure.failed("Couldn't sign in with Google. Try again.")
        }
        guard let idToken = result.user.idToken?.tokenString else {
            throw SignInFailure.failed("Couldn't sign in with Google. Try again.")
        }
        let credential = GoogleAuthProvider.credential(withIDToken: idToken, accessToken: result.user.accessToken.tokenString)
        try await firebase { _ = try await self.auth.signIn(with: credential) }
    }

    /// Firebase's web OAuth flow for "apple.com", as Android does (no Sign in with Apple entitlement, so no team yet).
    func signInWithApple() async throws {
        let provider = OAuthProvider(providerID: "apple.com")
        provider.scopes = ["email", "name"]
        try await firebase {
            let credential = try await provider.credential(with: nil)
            _ = try await self.auth.signIn(with: credential)
        }
    }

    /// Email link sign-in, step 1: Firebase emails a one-time link that opens this app.
    func sendEmailLink(to email: String) async throws {
        let settings = ActionCodeSettings()
        settings.url = URL(string: "https://\(AppConfig.emailLinkDomain)/finish-sign-in")
        settings.handleCodeInApp = true
        settings.linkDomain = AppConfig.emailLinkDomain
        settings.setIOSBundleID(Bundle.main.bundleIdentifier ?? "com.qualityspend.app.dev")
        try await firebase { try await self.auth.sendSignInLink(toEmail: email, actionCodeSettings: settings) }
    }

    func isEmailLink(_ link: String) -> Bool { auth.isSignIn(withEmailLink: link) }

    func completeEmailLink(email: String, link: String) async throws {
        try await firebase { _ = try await self.auth.signIn(withEmail: email, link: link) }
    }

    func signOut() {
        try? auth.signOut()
        GIDSignIn.sharedInstance.signOut()
    }

    func deleteCurrentUser() async {
        try? await auth.currentUser?.delete()
    }

    /// Maps Firebase errors to `SignInFailure` (cancel is silent).
    private func firebase(_ block: () async throws -> Void) async throws {
        do {
            try await block()
        } catch let error as NSError {
            if error.domain == AuthErrorDomain, error.code == AuthErrorCode.webContextCancelled.rawValue { throw SignInFailure.cancelled }
            if error.domain == AuthErrorDomain, error.code == AuthErrorCode.networkError.rawValue {
                throw SignInFailure.failed("You're offline. Try again.")
            }
            throw SignInFailure.failed(error.localizedDescription.isEmpty ? "Couldn't sign in. Try again." : error.localizedDescription)
        }
    }
}
