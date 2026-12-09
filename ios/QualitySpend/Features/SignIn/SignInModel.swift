import SwiftUI

struct SignInUiState: Equatable {
    /// The method currently signing in (its button shows a spinner; the others are disabled).
    var busy: SignInMethod?
    /// Inline note under the buttons (errors, "signed out on another device").
    var message: String?
    /// Debug builds: "Continue as dev user".
    var showDevOption = false
    /// Apple: hidden until lock-in gate G3 (native flow + team; ios/PLAN.md §7a). Snapshots still show the full layout.
    var showApple = false
    var email: EmailSheetState?
    var dev: DevSheetState?
}

struct EmailSheetState: Equatable, Identifiable {
    var id: String { "email" }
    var address = ""
    var sending = false
    /// Set once the link is sent: the sheet switches to "Check your email".
    var sentTo: String?
    var error: String?
    /// Seconds until "Resend link" is enabled again (30s cooldown after each send).
    var resendInSeconds = 0

    var canSend: Bool {
        !sending && address.trimmingCharacters(in: .whitespaces).wholeMatch(of: /[^@\s]+@[^@\s]+\.[^@\s]+/) != nil
    }
}

struct DevSheetState: Equatable, Identifiable {
    var id: String { "dev" }
    var name = "matt"
    var serverUrl = ""
}

enum SignInAction {
    case apple, google
    case openEmail, emailChanged(String), sendEmailLink, resendEmailLink, openEmailApp, dismissEmail
    case openDev, devNameChanged(String), devUrlChanged(String), continueAsDev, dismissDev
}

/// Sign in (Android `SignInViewModel`). Google needs a presenting view controller, found from the key window.
@MainActor @Observable
final class SignInModel {
    private(set) var state: SignInUiState
    private let app: AppContainer
    private var cooldown: Task<Void, Never>?
    private static let resendCooldown = 30

    init(app: AppContainer, signedOutMessage: String?) {
        self.app = app
        // Apple needs the native flow and an Apple team (⛔ gate G3), so it stays hidden until Matt passes that gate.
        state = SignInUiState(message: signedOutMessage, showDevOption: app.auth.devAuthEnabled, showApple: false)
    }

    func onAction(_ action: SignInAction) {
        switch action {
        case .apple: attempt(.apple) { try await self.app.auth.signInWithApple() }
        case .google:
            attempt(.google) {
                guard let vc = Self.presenter() else { throw SignInFailure.failed("Couldn't sign in with Google. Try again.") }
                try await self.app.auth.signInWithGoogle(presenting: vc)
            }
        case .openEmail:
            cooldown?.cancel()
            state.email = EmailSheetState()
            state.message = nil
        case let .emailChanged(value):
            state.email?.address = value
            state.email?.error = nil
        case .sendEmailLink: sendEmailLink()
        case .resendEmailLink: resendEmailLink()
        case .openEmailApp:
            if let url = URL(string: "message://") { UIApplication.shared.open(url) }
        case .dismissEmail: state.email = nil
        case .openDev:
            state.dev = DevSheetState(serverUrl: app.baseUrl)
            state.message = nil
        case let .devNameChanged(value): state.dev?.name = value
        case let .devUrlChanged(value): state.dev?.serverUrl = value
        case .continueAsDev:
            guard let dev = state.dev else { return }
            attempt(.dev) {
                let url = dev.serverUrl.trimmingCharacters(in: .whitespaces)
                if !url.isEmpty { self.app.useServer(url) }
                self.app.auth.signInAsDev(dev.name)
            }
        case .dismissDev: state.dev = nil
        }
    }

    private func attempt(_ method: SignInMethod, _ block: @escaping @MainActor () async throws -> Void) {
        guard state.busy == nil else { return }
        state.busy = method
        state.message = nil
        Task {
            var message: String?
            do {
                try await block()
            } catch let failure as SignInFailure {
                message = failure.message
            } catch {
                message = "Couldn't sign in. Try again."
            }
            // On success AuthManager flips to signed in and this screen goes away.
            state.busy = nil
            state.message = message
            if message == nil { state.dev = nil }
        }
    }

    private func sendEmailLink() {
        guard var email = state.email, email.canSend else { return }
        email.sending = true
        email.error = nil
        state.email = email
        let address = email.address.trimmingCharacters(in: .whitespaces)
        Task {
            do {
                try await app.auth.sendEmailLink(address)
                state.email?.sending = false
                state.email?.sentTo = address
                startCooldown()
            } catch {
                state.email?.sending = false
                state.email?.error = (error as? SignInFailure)?.message ?? "Couldn't send the link. Try again."
            }
        }
    }

    private func resendEmailLink() {
        guard let email = state.email, let address = email.sentTo, email.resendInSeconds == 0, !email.sending else { return }
        state.email?.sending = true
        Task {
            do {
                try await app.auth.sendEmailLink(address)
                state.email?.sending = false
                state.email?.error = nil
                startCooldown()
            } catch {
                state.email?.sending = false
                state.email?.error = (error as? SignInFailure)?.message ?? "Couldn't send the link. Try again."
            }
        }
    }

    private func startCooldown() {
        cooldown?.cancel()
        cooldown = Task {
            for left in stride(from: Self.resendCooldown, through: 0, by: -1) {
                guard !Task.isCancelled else { return }
                state.email?.resendInSeconds = left
                if left > 0 { try? await Task.sleep(for: .seconds(1)) }
            }
        }
    }

    private static func presenter() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        var top = scene?.keyWindow?.rootViewController
        while let next = top?.presentedViewController { top = next }
        return top
    }
}
