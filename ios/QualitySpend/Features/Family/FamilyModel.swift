import SwiftUI
@preconcurrency import Shared

/// Invite someone: their email, then (created) the code, QR and Share.
struct InviteForm {
    var email = ""
    var error: String?
    var creating = false
    var created: CreatedInviteModel?
}

/// Remove a member / Leave family (Android `FamilyConfirm`).
enum FamilyConfirm: Identifiable {
    case remove(id: String, name: String)
    case leave(ownerName: String)

    var id: String {
        switch self {
        case .remove(let id, _): "remove-\(id)"
        case .leave: "leave"
        }
    }

    var title: String {
        switch self {
        case .remove(_, let name): "Remove \(name)?"
        case .leave(let owner): "Leave \(owner)'s family?"
        }
    }

    var message: String {
        switch self {
        case .remove(_, let name): "\(name) stops seeing the family's data and gets a fresh, empty account. You can invite them again."
        case .leave(let owner): "You stop seeing the family's purchases, budgets and goals, and your view switches to a fresh, empty account. \(owner) can invite you again."
        }
    }

    var confirmLabel: String {
        if case .remove = self { "Remove" } else { "Leave" }
    }
}

struct FamilyUiState {
    var rows: FamilyRows?
    var loading = true
    var error: String?
    var staleError: String?
    var invite: InviteForm?
    var confirm: FamilyConfirm?
    var leaving = false
}

/// Family (Accounts › Family; Android `FamilyViewModel`): who shares this data. The owner invites, withdraws invites and
/// removes members; a member leaves. Join a family is the shell's sheet (`JoinFamilyModel`).
@MainActor @Observable
final class FamilyModel {
    private(set) var state = FamilyUiState()
    private var local = FamilyUiState()
    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let router: AppRouter

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        router = app.router
        remap()
    }

    func run() async {
        retry()
        await repos.family.family.observe { [weak self] _ in self?.remap() }
    }

    func retry() { Task { [repos] in _ = try? await repos.family.refresh() } }

    private func remap() {
        var s = local
        let source = repos.family.family.value
        let err = source.error?.readMessage
        if let f = source.value {
            s.rows = FamilyRowsKt.familyRows(f: f, now: repos.clock.now(), timeZone: Kotlinx_datetimeTimeZone.companion.currentSystemDefault())
        } else {
            s.rows = nil
        }
        s.loading = s.rows == nil && err == nil
        s.error = s.rows == nil ? err : nil
        s.staleError = s.rows != nil ? err : nil
        state = s
    }

    private func update(_ f: (inout FamilyUiState) -> Void) {
        f(&local)
        remap()
    }

    // MARK: Invite

    func openInvite() { if state.rows?.canManageFamily == true { update { $0.invite = InviteForm() } } }
    func closeInvite() { update { if $0.invite?.creating != true { $0.invite = nil } } }

    func editInviteEmail(_ email: String) {
        update {
            guard $0.invite?.creating == false else { return }
            $0.invite?.email = email
            $0.invite?.error = nil
        }
    }

    func createInvite() {
        guard var form = local.invite, !form.creating, form.created == nil else { return }
        if form.email.trimmingCharacters(in: .whitespaces).isEmpty {
            form.error = "Enter their email address."
            update { $0.invite = form }
            return
        }
        form.creating = true
        form.error = nil
        update { $0.invite = form }
        Task { [repos] in
            let r = try? await repos.family.invite(email: form.email)
            self.update { l in
                guard l.invite != nil else { return }
                l.invite?.creating = false
                if let r, case .ok(let ok) = onEnum(of: r), let created = ok.value as? CreatedInvite {
                    l.invite?.created = created.toModel(now: repos.clock.now())
                } else {
                    l.invite?.error = Self.message(r)
                }
            }
        }
    }

    /// Optimistic in the repository; no confirm (inviting again makes a new code).
    func withdraw(_ id: String) {
        guard let invite = state.rows?.invites.first(where: { $0.id == id }) else { return }
        Task { [repos, toasts] in
            let r = try? await repos.family.cancelInvite(id: id)
            if let r, case .err(let e) = onEnum(of: r) {
                if !(e.error is AppErrorNotFound) { toasts.show(e.error.message) }
            } else if r == nil {
                toasts.show(AppErrorOffline.shared.message)
            } else {
                toasts.show("Invite for \(invite.email) withdrawn.")
            }
        }
    }

    // MARK: Remove / leave

    func requestRemove(_ id: String) {
        guard let p = state.rows?.people.first(where: { $0.id == id && $0.canRemove }) else { return }
        update { $0.confirm = .remove(id: p.id, name: p.name) }
    }

    func requestLeave() {
        guard let rows = state.rows, rows.canLeave, !local.leaving else { return }
        update { $0.confirm = .leave(ownerName: rows.ownerName) }
    }

    func dismissConfirm() { update { $0.confirm = nil } }

    func confirm() {
        switch local.confirm {
        case .remove(let id, let name)?:
            update { $0.confirm = nil }
            Task { [repos, toasts] in
                let r = try? await repos.family.removeMember(personId: id)
                if let r, case .err(let e) = onEnum(of: r) {
                    if !(e.error is AppErrorNotFound) { toasts.show(e.error.message) }
                } else if r == nil {
                    toasts.show(AppErrorOffline.shared.message)
                } else {
                    toasts.show("\(name) was removed from the family.")
                }
            }
        case .leave?:
            update {
                $0.confirm = nil
                $0.leaving = true
            }
            // Not optimistic: on Ok every cache was dropped, and the app goes back to Overview.
            Task { [repos, toasts, router] in
                let r = try? await repos.family.leave()
                self.update { $0.leaving = false }
                if let r, case .ok = onEnum(of: r) {
                    toasts.show("You left the family. This is a fresh, empty account.")
                    router.familyLeftOrJoined()
                } else {
                    toasts.show(Self.message(r))
                }
            }
        case nil:
            break
        }
    }

    private static func message(_ r: ApiResult?) -> String {
        if let r, case .err(let e) = onEnum(of: r) { return e.error.message }
        return AppErrorOffline.shared.message
    }
}
