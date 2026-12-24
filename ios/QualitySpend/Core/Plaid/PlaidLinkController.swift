import Foundation
@preconcurrency import Shared

/// Which Plaid Link flow is being prepared: a new account, or update mode ("Fix connection") for an item.
enum LinkTarget: Equatable {
    case newAccount
    case fix(String)
}

/// What came back from Plaid Link.
enum PlaidLinkOutcome {
    /// Hand the public token to the backend (`exchange`, or `reauthComplete` in update mode).
    case success(publicToken: String, institutionId: String?, institutionName: String?, accounts: [LinkedAccountDto])
    /// Closed (nil) or failed (Plaid's display message).
    case exited(String?)
}

/// Opens Plaid Link with a link token (LinkKit in the app, a stub in tests).
@MainActor
protocol PlaidLinkOpening: AnyObject {
    func open(token: String, completion: @escaping (PlaidLinkOutcome) -> Void)
}

/// The Plaid Link flow (link token → Link → exchange / re-auth complete), shared by Overview and Accounts (Android
/// `PlaidLinkController`). It lives in the app container, so linking finishes even if the screen that started it is
/// left. The device only ever sees Plaid's short-lived public token; the server keeps the access token.
@MainActor @Observable
final class PlaidLinkController {
    /// Creating a link token for this target: its button says "Opening Plaid…".
    private(set) var preparing: LinkTarget?
    /// Banks fixed so far (update mode came back and the server took it): screens that show a bank's state (Retirement's
    /// paused balance) read again when it changes.
    private(set) var fixedCount = 0
    /// Which flow the Link that's open right now belongs to.
    @ObservationIgnored private var inFlight: LinkTarget? { didSet { linkOpen = inFlight != nil } }
    /// Plaid Link is on screen (the shell holds Getting started back meanwhile).
    private(set) var linkOpen = false
    /// A Fix connection flow started on this run (Getting started waits for the next start).
    private(set) var fixStarted = false
    @ObservationIgnored private let connections: () -> ConnectionsRepository
    @ObservationIgnored private let toasts: ToastCenter
    @ObservationIgnored var opener: PlaidLinkOpening

    init(connections: @escaping () -> ConnectionsRepository, toasts: ToastCenter, opener: PlaidLinkOpening) {
        self.connections = connections
        self.toasts = toasts
        self.opener = opener
    }

    func link() { prepare(.newAccount) }
    func fix(_ itemId: String) { prepare(.fix(itemId)) }

    private func prepare(_ target: LinkTarget) {
        guard preparing == nil, inFlight == nil else { return }
        preparing = target
        if case .fix = target { fixStarted = true }
        let fixId: String? = if case .fix(let id) = target { id } else { nil }
        Task {
            let r = try? await connections().createLinkToken(fixItemId: fixId, androidPackageName: nil)
            preparing = nil
            guard let r, case .ok(let ok) = onEnum(of: r), let token = ok.value as? String else {
                toasts.show(Self.errorMessage(r))
                return
            }
            inFlight = target
            opener.open(token: token) { [weak self] outcome in self?.finished(outcome) }
        }
    }

    private func finished(_ outcome: PlaidLinkOutcome) {
        let target = inFlight
        inFlight = nil
        switch outcome {
        case .exited(let message):
            if let message { toasts.show(message) }
        case let .success(publicToken, institutionId, institutionName, accounts):
            nonisolated(unsafe) let picked = accounts
            Task {
                if case .fix(let itemId) = target {
                    let r = try? await connections().reauthComplete(itemId: itemId)
                    if Self.isOk(r) { fixedCount += 1 }
                    toasts.show(Self.isOk(r) ? "Connection fixed. Syncing resumes on every device." : Self.errorMessage(r))
                } else {
                    let r = try? await connections().exchange(
                        publicToken: publicToken, institutionId: institutionId, institutionName: institutionName, accounts: picked
                    )
                    toasts.show(Self.isOk(r)
                        ? "Linked \(institutionName ?? "your bank"). Transactions appear here and on your other devices within a few minutes."
                        : Self.errorMessage(r))
                }
            }
        }
    }

    private static func isOk(_ r: ApiResult?) -> Bool {
        if let r, case .ok = onEnum(of: r) { true } else { false }
    }

    private static func errorMessage(_ r: ApiResult?) -> String {
        if let r, case .err(let e) = onEnum(of: r) { return e.error.message }
        return AppErrorOffline.shared.message
    }
}

/// Tests and previews: Link "succeeds" at once with a Sandbox-looking token and the bank named here.
@MainActor
final class StubPlaidLinkOpener: PlaidLinkOpening {
    var outcome: PlaidLinkOutcome = .success(publicToken: "public-sandbox-stub", institutionId: "ins_109508", institutionName: "First Platypus Bank", accounts: [])
    private(set) var openedTokens: [String] = []

    func open(token: String, completion: @escaping (PlaidLinkOutcome) -> Void) {
        openedTokens.append(token)
        completion(outcome)
    }
}
