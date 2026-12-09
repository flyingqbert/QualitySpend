import UIKit

enum SignInMethod: Sendable, Equatable {
    case google, apple, email, dev
}

/// Why a sign-in attempt didn't finish. `cancelled` is silent; the others show their message (Android `SignInFailure`).
enum SignInFailure: Error, Equatable {
    case cancelled
    case notConfigured(String)
    case failed(String)

    var message: String? {
        switch self {
        case .cancelled: nil
        case let .notConfigured(what): "\(what) sign-in isn't set up in this build yet."
        case let .failed(message): message
        }
    }
}

/// Firebase Auth behind a protocol, so the app runs (dev user only) without `GoogleService-Info.plist` and tests can
/// use a fake. The real one is `FirebaseAuthGateway`.
@MainActor
protocol AuthGateway: AnyObject {
    var isSignedIn: Bool { get }
    var displayName: String? { get }
    /// The Firebase ID token; `forceRefresh` after a 401. Callable from any thread.
    nonisolated func idToken(forceRefresh: Bool) async throws -> String?
    func signInWithGoogle(presenting: UIViewController) async throws
    func signInWithApple() async throws
    func sendEmailLink(to email: String) async throws
    func isEmailLink(_ link: String) -> Bool
    func completeEmailLink(email: String, link: String) async throws
    func signOut()
    func deleteCurrentUser() async
}
