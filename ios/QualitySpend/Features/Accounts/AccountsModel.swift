import SwiftUI
@preconcurrency import Shared

/// Who a sign-out confirm is for (Android `SignOutTarget`).
enum SignOutTarget: Identifiable {
    case thisDevice
    case otherDevice(id: String, name: String)
    /// A group's "Sign out all 4 browsers".
    case platform(BulkSignOut)

    var id: String {
        switch self {
        case .thisDevice: "this"
        case .otherDevice(let id, _): "device-\(id)"
        case .platform(let b): "platform-\(b.platform.name)"
        }
    }

    var title: String {
        switch self {
        case .thisDevice: "Sign out of this device?"
        case .otherDevice(_, let name): "Sign out \(name)?"
        case .platform(let b): b.confirmTitle
        }
    }

    var message: String {
        switch self {
        case .thisDevice: "Your other devices stay signed in. Your bank stays linked."
        case .otherDevice: "It will need to sign in again. Nothing else changes."
        case .platform: "They’ll need to sign in again. This device stays signed in."
        }
    }
}

/// The Delete account sheet: [deleting] while the server removes everything (then this device signs out).
struct DeleteAccountForm {
    var deleting = false
    /// An owner with members: the family's data goes too.
    var deletesFamilyData = false
    /// A member: only their sign-in goes; the family's data stays with the owner ("Matt", or "" if unknown).
    var memberOf: String?

    var body: String {
        if let memberOf, !memberOf.isEmpty {
            return "You leave \(memberOf)'s family and your sign-in is deleted. The family's data stays with \(memberOf). Every device of yours is signed out. This can't be undone."
        }
        if memberOf != nil {
            return "You leave the family and your sign-in is deleted. The family's data stays with its owner. Every device of yours is signed out. This can't be undone."
        }
        if deletesFamilyData {
            return "Your banks are unlinked at Plaid, and every transaction, category, budget, rule and label is deleted, for everyone in your family too. People who joined get a fresh, empty account. Every device is signed out. This can't be undone."
        }
        return "Your banks are unlinked at Plaid, and every transaction, category, budget, rule and label is deleted. Every device is signed out. This can't be undone."
    }
}

struct AccountsUiState {
    var rows: AccountsRows?
    var loading = true
    var error: String?
    var staleError: String?
    /// 2+ banks: the Banks section is one summary; nil = one card per bank.
    var banks: BanksSummary?
    var banksExpanded = false
    /// The banks as sync rows (the summary's pinned re-auth rows).
    var syncRows: [SyncRowModel] = []
    var syncingAll = false
    var syncingItemId: String?
    /// Plaid Link getting ready (set by the screen from the app's controller).
    var preparingLink: LinkTarget?
    var rulesCount: Int?
    var categoriesCount: Int?
    var devices: DeviceListDisplay?
    var devicesLoading = false
    var devicesError: String?
    var devicesExpanded = true
    var expandedDeviceGroups: Set<DevicePlatform> = []
    var confirmSignOut: SignOutTarget?
    /// Hide balances on this device (the switch).
    var hideBalances = false
    var manageAccountsOpen = false
    var deleteAccount: DeleteAccountForm?
    var settingsForm: AccountSettingsForm?
    var settings: AccountSettingsModel?
    /// Family capabilities (all off while `me` loads).
    var canManageBanks = false
    var canEditAccountSettings = false
    var isMember = false
    var ownerName = "The family's owner"
    /// People in the family, owner included; nil until loaded.
    var familyPeople: Int?

    var connections: [ConnectionCardModel] { rows?.connections ?? [] }
    var activeSummary: String { AccountsDisplay.shared.activeSummary(active: rows?.activeAccountCount ?? 0, total: rows?.totalAccountCount ?? 0) }
    var manageLabel: String { AccountsDisplay.shared.manageLabel(active: rows?.activeAccountCount ?? 0, total: rows?.totalAccountCount ?? 0) }
    /// Which balance rows open their settings sheet: the owner every row, a member 529 rows only.
    func canOpen(_ accountId: String) -> Bool { canEditAccountSettings || (rows?.plan529AccountIds.contains(accountId) ?? false) }
}

/// Accounts (Android `AccountsViewModel`): banks, the accounts shown with balances (Hide balances, peek), account
/// settings, Rules / Categories / Family / devices, sign out, delete account.
@MainActor @Observable
final class AccountsModel {
    private(set) var state = AccountsUiState()
    private var local = AccountsUiState()
    private let repos: SharedRepositories
    private let toasts: ToastCenter
    private let prefs: AppPreferences
    private let session: SessionController
    private let plaid: PlaidLinkController
    private var peeking: AccountsPeek?
    private var peekTimer: Task<Void, Never>?
    private var collapsedGroups: Set<String>

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
        prefs = app.prefs
        session = app.session
        plaid = app.plaid
        collapsedGroups = app.prefs.collapsedAccountGroups
        local.banksExpanded = app.prefs.banksExpanded(BanksScreen.accounts.id)
        local.hideBalances = app.prefs.hideBalances
        remap()
    }

    func run() async {
        load()
        let observers = [
            Task { await repos.connections.connections.observe { [weak self] _ in self?.remap() } },
            Task { await repos.session.devices.observe { [weak self] _ in self?.remap() } },
            Task { await repos.session.me.observe { [weak self] _ in self?.remap() } },
            Task { await repos.rules.rules.observe { [weak self] _ in self?.remap() } },
            Task { await repos.categories.categories.observe { [weak self] _ in self?.remap() } },
            Task { await repos.goals.goals.observe { [weak self] _ in self?.remap() } },
            Task { await repos.family.family.observe { [weak self] _ in self?.remap() } },
        ]
        while !Task.isCancelled { try? await Task.sleep(for: .seconds(3600)) }
        observers.forEach { $0.cancel() }
        maskAll()
    }

    private func load() {
        Task { [repos] in
            async let a = try? repos.connections.refresh()
            async let b = try? repos.session.refreshDevices()
            async let c = try? repos.rules.refresh()
            async let d = try? repos.categories.refresh()
            async let e = try? repos.goals.refresh()
            async let f = try? repos.family.refresh()
            _ = await (a, b, c, d, e, f)
        }
        if repos.session.me.value.value == nil { Task { [repos] in _ = try? await repos.session.refreshMe() } }
    }

    // MARK: Mapping

    private func remap() {
        var s = local
        let source = repos.connections.connections.value
        let list = source.value as? [Connection]
        let err = source.error?.readMessage
        let now = repos.clock.now()
        let goals = repos.goals.goals.value.value as? [SavingsGoal]
        let me = repos.session.me.value.value
        let caps = me.map { FamilyCapabilities.companion.of(me: $0) }
        s.canManageBanks = caps?.canManageBanks ?? false
        s.canEditAccountSettings = caps?.canEditAccountSettings ?? false
        s.isMember = me?.role == .member
        let family = repos.family.family.value.value
        s.ownerName = (s.isMember ? me?.familyOwnerName ?? family?.owner.displayName : nil) ?? "The family's owner"
        s.familyPeople = family.map { 1 + $0.members.count }
        s.rows = AccountsRowsKt.accountsRows(
            connections: list ?? [], now: now, goals: goals, hideBalances: KotlinBoolean(bool: local.hideBalances),
            collapsedGroups: collapsedGroups, peeking: peeking
        )
        s.banks = AccountsDisplay.shared.banksSummary(
            connections: list ?? [], canManageBanks: s.canManageBanks, syncing: local.syncingAll || local.syncingItemId != nil, now: now
        )
        s.syncRows = OverviewRowsKt.syncRows(connections: list ?? [], now: now)
        s.loading = list == nil && err == nil
        s.error = list == nil ? err : nil
        s.staleError = list != nil ? err : nil
        s.rulesCount = (repos.rules.rules.value.value as? [Rule])?.count
        s.categoriesCount = (repos.categories.categories.value.value as? [QsCategory])?.count
        let devices = repos.session.devices.value
        let today = repos.clock.today()
        s.devices = (devices.value as? [Device]).map {
            DeviceListKt.deviceList(devices: $0, now: now, today: today, zone: Kotlinx_datetimeTimeZone.companion.currentSystemDefault())
        }
        s.devicesLoading = devices.value == nil && devices.error == nil
        s.devicesError = devices.error?.readMessage
        s.expandedDeviceGroups = AccountsRowsKt.shownDeviceGroups(expanded: local.expandedDeviceGroups, devices: s.devices)
        s.manageAccountsOpen = local.manageAccountsOpen && !s.connections.isEmpty
        if let form = local.settingsForm {
            s.settings = AccountsRowsKt.accountSettingsModel(
                form: form, connections: list ?? [], goals: goals, hideBalances: KotlinBoolean(bool: local.hideBalances), peeking: peeking,
                today: repos.clock.currentMonth(), editable: s.canEditAccountSettings, ownerName: s.isMember ? s.ownerName : nil
            )
        } else {
            s.settings = nil
        }
        state = s
    }

    private func update(_ f: (inout AccountsUiState) -> Void) {
        f(&local)
        remap()
    }

    private var allAccounts: [Account] { ((repos.connections.connections.value.value as? [Connection]) ?? []).flatMap(\.accounts) }

    // MARK: Hide balances

    func setHideBalances(_ on: Bool) {
        prefs.hideBalances = on
        peekTimer?.cancel()
        peeking = nil
        update { $0.hideBalances = on }
    }

    /// The group's Eye: show its real amounts for a few seconds (one group at a time), or mask it again.
    func togglePeek(_ group: AccountsPeek) {
        peekTimer?.cancel()
        peeking = HiddenAmounts.shared.togglePeek(peeking: peeking, group: group) as? AccountsPeek
        if peeking != nil {
            peekTimer = Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(HiddenAmounts.shared.PEEK_MILLIS))
                guard !Task.isCancelled else { return }
                self?.maskAll()
            }
        }
        remap()
    }

    /// Background, leaving the screen, a pref change: everything masks again.
    func maskAll() {
        peekTimer?.cancel()
        guard peeking != nil else { return }
        peeking = nil
        remap()
    }

    // MARK: Banks

    func retry() { load() }

    func syncAll() async {
        guard !local.syncingAll else { return }
        update { $0.syncingAll = true }
        let r = try? await repos.connections.syncAll()
        _ = try? await repos.session.refreshDevices()
        update { $0.syncingAll = false }
        toasts.show(TransactionsModel.syncMessage(r))
    }

    func syncNow(_ itemId: String) {
        guard local.syncingItemId == nil else { return }
        update { $0.syncingItemId = itemId }
        Task { [repos] in
            let r = try? await repos.connections.syncNow(itemId: itemId)
            self.update { $0.syncingItemId = nil }
            self.toasts.show(TransactionsModel.syncMessage(r))
        }
    }

    func link() { plaid.link() }
    func fix(_ id: String) { plaid.fix(id) }

    func toggleBanks() {
        let open = !local.banksExpanded
        prefs.setBanksExpanded(BanksScreen.accounts.id, open)
        update { $0.banksExpanded = open }
    }

    func toggleGroup(_ key: String) {
        if collapsedGroups.contains(key) { collapsedGroups.remove(key) } else { collapsedGroups.insert(key) }
        prefs.collapsedAccountGroups = collapsedGroups
        remap()
    }

    // MARK: Manage Plaid accounts

    func openManageAccounts() { if state.canEditAccountSettings { update { $0.manageAccountsOpen = true } } }
    func closeManageAccounts() { update { $0.manageAccountsOpen = false } }

    /// Optimistic in the repository; a failure rolls the switch back and says why.
    func setShown(_ accountId: String, _ shown: Bool) {
        guard state.canEditAccountSettings, let account = allAccounts.first(where: { $0.id == accountId }), account.shown != shown else { return }
        // At least one account has to stay in QualitySpend (the switch is disabled too).
        if !shown && (state.rows?.activeAccountCount ?? 0) <= 1 { return }
        Task { [repos, toasts] in
            let r = try? await repos.connections.setAccountShown(accountId: accountId, shown: shown)
            Self.toastIfFailed(r, toasts)
        }
    }

    // MARK: Account settings

    func openSettings(_ accountId: String) {
        guard let account = allAccounts.first(where: { $0.id == accountId }) else { return }
        let owner = state.canEditAccountSettings
        // Members open 529 rows only, read-only.
        if !owner && account.group != .plans529 { return }
        let form = AccountSettingsForm(
            accountId: account.id, limitText: account.manualLimitText, limitError: nil, savingLimit: false,
            readOnly: !owner, contributionText: nil, contributionError: nil, growthDragBp: nil, drawStartOpen: false, showPlanTable: false
        )
        update { $0.settingsForm = form }
    }

    func closeSettings() {
        update { $0.settingsForm = nil }
        // A peeked breakdown or projection hides again with its sheet.
        if peeking is AccountsPeekBreakdown || peeking is AccountsPeekProjection { maskAll() }
    }

    func setInOverview(_ accountId: String, _ on: Bool) {
        guard state.canEditAccountSettings else { return }
        Task { [repos, toasts] in
            let r = try? await repos.connections.setAccountInOverview(accountId: accountId, inOverview: on)
            Self.toastIfFailed(r, toasts)
        }
    }

    func editLimit(_ text: String) {
        update { $0.settingsForm = $0.settingsForm?.with(limitText: text, limitError: nil) }
    }

    /// A typed-in credit limit: more than $0, or `clear` to go back to what the bank reports.
    func saveLimit(clear: Bool = false) {
        guard state.canEditAccountSettings, let form = local.settingsForm, !form.savingLimit else { return }
        let cents: Int64? = clear ? nil : AccountsRowsKt.parseCreditLimitCents(text: form.limitText)?.int64Value
        if !clear && cents == nil {
            update { $0.settingsForm = form.with(limitError: AccountsDisplay.shared.LIMIT_INVALID) }
            return
        }
        update { $0.settingsForm = form.with(limitError: nil, savingLimit: true) }
        Task { [repos] in
            let r = try? await AccountsRowsKt.setCreditLimitCents(repos.connections, accountId: form.accountId, cents: cents.map { KotlinLong(value: $0) })
            let ok: Bool = if let r, case .ok = onEnum(of: r) { true } else { false }
            self.update { l in
                guard let f = l.settingsForm, f.accountId == form.accountId else { return }
                l.settingsForm = ok
                    ? f.with(limitText: AccountsRowsKt.creditLimitText(cents: cents.map { KotlinLong(value: $0) }), savingLimit: false)
                    : f.with(savingLimit: false)
            }
            if !ok { Self.toastIfFailed(r, self.toasts) }
        }
    }

    // MARK: Devices

    func toggleDevices() { update { $0.devicesExpanded.toggle() } }

    func toggleDeviceGroup(_ platform: DevicePlatform) {
        let open = state.expandedDeviceGroups
        update { $0.expandedDeviceGroups = open.contains(platform) ? open.subtracting([platform]) : open.union([platform]) }
    }

    func retryDevices() { Task { [repos] in _ = try? await repos.session.refreshDevices() } }

    func requestSignOut(_ target: SignOutTarget) { update { $0.confirmSignOut = target } }
    func dismissSignOut() { update { $0.confirmSignOut = nil } }

    func confirmSignOut() {
        guard let target = local.confirmSignOut else { return }
        update { $0.confirmSignOut = nil }
        Task { [repos, toasts, session] in
            switch target {
            case .thisDevice:
                await session.signOutThisDevice()
            case .otherDevice(let id, let name):
                // Optimistic in the repository (rolls back on failure; a device already gone counts as done).
                let r = try? await repos.session.signOutDevice(id: id)
                if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.message) } else if r == nil { toasts.show(AppErrorOffline.shared.message) } else {
                    toasts.show("\(name) is signed out.")
                    _ = try? await repos.session.refreshDevices()
                }
            case .platform(let bulk):
                let r = try? await repos.session.signOutOtherDevices(platform: bulk.platform)
                if let r, case .ok(let ok) = onEnum(of: r), let n = ok.value as? KotlinInt {
                    toasts.show(DeviceListKt.bulkSignOutDone(signedOut: n.int32Value, platform: bulk.platform))
                } else {
                    Self.toastIfFailed(r, toasts)
                }
            }
        }
    }

    // MARK: Delete account

    func openDeleteAccount() {
        let me = repos.session.me.value.value
        let family = repos.family.family.value.value
        let member = me?.role == .member
        update {
            $0.deleteAccount = DeleteAccountForm(
                deletesFamilyData: family?.deleteAccountDeletesFamilyData == true,
                memberOf: member ? (me?.familyOwnerName ?? family?.owner.displayName ?? "") : nil
            )
        }
    }

    func closeDeleteAccount() { update { if $0.deleteAccount?.deleting != true { $0.deleteAccount = nil } } }

    /// On success this device signs out (the session's SignedOut event), so only a failure comes back here.
    func confirmDeleteAccount() {
        guard var form = local.deleteAccount, !form.deleting else { return }
        form.deleting = true
        update { $0.deleteAccount = form }
        Task { [repos] in
            let r = try? await repos.session.deleteAccount()
            if let r, case .ok = onEnum(of: r) { return }
            form.deleting = false
            self.update { $0.deleteAccount = form }
            Self.toastIfFailed(r, self.toasts)
        }
    }

    private static func toastIfFailed(_ r: ApiResult?, _ toasts: ToastCenter) {
        if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.message) } else if r == nil { toasts.show(AppErrorOffline.shared.message) }
    }
}

extension AccountSettingsForm {
    /// Kotlin `copy` with Swift defaults (SKIE's `doCopy` needs every argument).
    func with(limitText: String? = nil, limitError: String?? = nil, savingLimit: Bool? = nil) -> AccountSettingsForm {
        doCopy(
            accountId: accountId, limitText: limitText ?? self.limitText, limitError: limitError ?? self.limitError,
            savingLimit: savingLimit ?? self.savingLimit, readOnly: readOnly, contributionText: contributionText,
            contributionError: contributionError, growthDragBp: growthDragBp, drawStartOpen: drawStartOpen, showPlanTable: showPlanTable
        )
    }
}
