import SwiftUI
@preconcurrency import Shared

/// What came back from the QR scanner.
enum QrScanOutcome {
    case scanned(String)
    case cancelled
    /// No camera (the simulator) or the scanner isn't allowed.
    case unavailable
}

struct JoinFamilyUiState {
    enum Step { case enter, confirm }
    var step = Step.enter
    /// As typed, formatted by `InviteCodes.typed` ("K7MP-2Q").
    var code = ""
    /// Under the code field (Enter) or above the button (Confirm).
    var error: String?
    var joining = false

    /// Continue is on once the code is whole.
    var codeComplete: Bool { InviteCodes.shared.normalize(raw: code) != nil }
}

/// The one Join a family sheet (Android `JoinFamilyViewModel`), hosted by the signed-in shell: opened from Family,
/// Overview's no-bank card or an invite link. Type or scan the code, confirm that this account's data is replaced,
/// join; then the app goes to Overview.
@MainActor @Observable
final class JoinFamilyModel {
    private(set) var state = JoinFamilyUiState()
    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let router: AppRouter

    init(app: AppContainer, code: String?) {
        repos = app.repos
        toasts = app.toasts
        router = app.router
        state.code = InviteCodes.shared.typed(raw: code ?? "")
        // A link already holds the whole code: straight to the confirm step (fewest taps).
        if state.codeComplete { state.step = .confirm }
    }

    func editCode(_ text: String) {
        guard !state.joining else { return }
        state.code = InviteCodes.shared.typed(raw: text)
        state.error = nil
    }

    func next() {
        if state.codeComplete {
            state.step = .confirm
            state.error = nil
        } else {
            state.error = Self.invalid
        }
    }

    func back() {
        guard !state.joining else { return }
        state.step = .enter
        state.error = nil
    }

    /// A readable invite goes straight to the confirm step; anything else says why on the Enter step.
    func scanned(_ outcome: QrScanOutcome) {
        switch outcome {
        case .cancelled: break
        case .unavailable:
            state.step = .enter
            state.error = "The scanner isn't ready yet. Type the code, or try again in a minute."
        case .scanned(let text):
            if let code = InviteCodes.shared.fromPayload(payload: text) {
                state.code = InviteCodes.shared.typed(raw: code)
                state.step = .confirm
                state.error = nil
            } else {
                state.step = .enter
                state.error = "That QR code isn't a QualitySpend invite."
            }
        }
    }

    func join() {
        guard !state.joining, state.codeComplete else { return }
        state.joining = true
        state.error = nil
        let code = state.code
        Task { [repos] in
            let r = try? await repos.family.join(code: code)
            state.joining = false
            if let r, case .ok(let ok) = onEnum(of: r), let family = ok.value as? Family {
                toasts.show("You joined \(family.owner.displayName)'s family.")
                router.closeJoinFamily()
                router.familyLeftOrJoined()
                return
            }
            if let r, case .err(let e) = onEnum(of: r) {
                switch e.error {
                case is AppErrorInvalidCode:
                    state.step = .enter
                    state.error = Self.invalid
                case is AppErrorHasBanks:
                    state.error = "Unlink your banks first (Accounts). Joining replaces this account's data, so it can't have a bank linked."
                case is AppErrorAlreadyMember:
                    state.error = "You're already in a family. Leave it first (Accounts › Family) to join another."
                default:
                    state.error = e.error.message
                }
            } else {
                state.error = AppErrorOffline.shared.message
            }
        }
    }

    static let invalid = "That code didn't work. It may have expired or been used, or the invite is for another email. Ask for a new one."
}
