import Foundation
@preconcurrency import Shared

/// Ties local credentials (`AuthManager`) to the server session (`SessionRepository`), as on Android:
/// - when any API call says this device is no longer signed in (401 after refresh, signed out elsewhere, account
///   deleted), drop credentials and caches and return to Sign in with the reason;
/// - right after sign-in, register this device (`GET /v1/me`);
/// - "Sign out of this device": revoke this device's session on the server, then sign out locally.
@MainActor
final class SessionController {
    private let auth: AuthManager
    private let session: SessionRepository
    private var listener: Task<Void, Never>?

    init(auth: AuthManager, session: SessionRepository) {
        self.auth = auth
        self.session = session
    }

    func start() {
        listener?.cancel()
        listener = Task { [weak self, session] in
            for await event in session.events {
                guard case let .signedOut(signedOut) = onEnum(of: event) else { continue }
                // Requests still in flight when this device signs out fail with 401; once signed out, the first
                // reason ("Your account was deleted") stays on the sign-in screen.
                guard let self, case .signedIn = self.auth.state else { continue }
                self.signOutLocally(message: signedOut.reason.message)
            }
        }
    }

    /// Registers this device with the backend; call once after a successful sign-in.
    func onSignedIn() {
        Task { [session] in _ = try? await session.refreshMe() }
    }

    func signOutThisDevice() async {
        if let deviceId = session.me.value.value?.deviceId {
            _ = try? await session.signOutDevice(id: deviceId) // best effort: offline still signs out locally
        }
        signOutLocally(message: nil)
    }

    private func signOutLocally(message: String?) {
        session.clear()
        auth.signOutLocally(message: message)
    }
}
