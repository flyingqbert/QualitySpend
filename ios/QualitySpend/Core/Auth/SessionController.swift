import Foundation
@preconcurrency import Shared

/// Ties local credentials (`AuthManager`) to the server session (`SessionRepository`), as on Android:
/// - when any API call says this device is no longer signed in (401 after refresh, signed out elsewhere, account
///   deleted), drop credentials and caches and return to Sign in with the reason;
/// - right after sign-in (and on every start while signed in), register this device (`GET /v1/me`), then its push
///   token (`PushCenter`);
/// - "Sign out of this device": clear the push token and revoke this device's session on the server, then sign out locally;
/// - every local sign-out clears the push token store first (`PushCenter.signedOut`).
@MainActor
final class SessionController {
    private let auth: AuthManager
    private let session: SessionRepository
    private let push: PushCenter?
    private var listener: Task<Void, Never>?

    init(auth: AuthManager, session: SessionRepository, push: PushCenter?) {
        self.auth = auth
        self.session = session
        self.push = push
    }

    func start() {
        listener?.cancel()
        listener = Task { [weak self, session] in
            for await event in session.events {
                guard case let .signedOut(signedOut) = onEnum(of: event) else { continue }
                // Requests still in flight when this device signs out fail with 401; once signed out, the first
                // reason ("Your account was deleted") stays on the sign-in screen.
                guard let self, case .signedIn = self.auth.state else { continue }
                await self.signOutLocally(message: signedOut.reason.message)
            }
        }
    }

    /// Registers this device with the backend; call once after a successful sign-in.
    func onSignedIn() {
        Task { [session, push] in
            let r = try? await session.refreshMe()
            if let r, case .ok(let ok) = onEnum(of: r), let me = ok.value as? Me { await push?.signedIn(deviceId: me.deviceId) }
        }
    }

    func signOutThisDevice() async {
        let deviceId = session.me.value.value?.deviceId
        await push?.unregister() // best effort and bounded; revoking the device clears the token on the server too
        if let deviceId {
            _ = try? await session.signOutDevice(id: deviceId) // best effort: offline still signs out locally
        }
        await signOutLocally(message: nil)
    }

    private func signOutLocally(message: String?) async {
        await push?.signedOut() // first: nothing arriving from here on may pass the recipient guard
        session.clear()
        auth.signOutLocally(message: message)
    }
}
