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
    /// The open account's "Counts toward retirement" row and picker (design/retirement-balances §3.5): only for accounts
    /// that can count and while Retirement has someone. From the retirement repository (cached for Overview).
    var countsToward: RetirementCountsToward?
    /// The Counts toward retirement picker replaces the account settings sheet.
    var countsTowardOpen = false
    /// One-shot from a balance alert's tap: scroll this account's row into view and move VoiceOver focus to it, then
    /// `accountRevealed()`. Never opens its sheet.
    var revealAccountId: String?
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
            Task { await repos.retirement.retirement.observe { [weak self] _ in self?.remap() } },
            // The balance alert's "off for you" note (custom-amounts.md §3.1): the same settings the Notifications sheet uses.
            Task { await repos.notificationSettings.settings.observe { [weak self] _ in self?.remap() } },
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
            ).map { $0.withAlertSettings(settings: repos.notificationSettings.settings.value.value as? NotificationSettingsDto) }
        } else {
            s.settings = nil
        }
        let plan = repos.retirement.retirement.value.value
        s.countsToward = local.settingsForm.flatMap { form in
            guard s.canEditAccountSettings, !form.readOnly, let plan else { return nil }
            return RetirementBalanceDisplay.shared.countsToward(r: plan, accountId: form.accountId, canEdit: s.canManageBanks)
        }
        s.countsTowardOpen = local.countsTowardOpen && s.countsToward != nil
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

    /// A re-auth notification's Fix connection (events.md §2.2, shared `NotificationOpening.fixConnection`): after the
    /// connections load, that bank's update flow, or a message when it was fixed meanwhile; nothing for a member.
    func fixFromNotification(_ itemId: String) {
        Task { [repos, plaid, toasts] in
            let r = try? await repos.connections.refresh()
            var list: [Connection]?
            if let r, case .ok(let ok) = onEnum(of: r) { list = ok.value as? [Connection] }
            // Read-only Kotlin values, handed to the shared helper and not touched here again.
            nonisolated(unsafe) let loaded = list ?? repos.connections.connections.value.value as? [Connection]
            guard let outcome = try? await NotificationOpening.shared.fixConnection(
                itemId: itemId, connections: loaded, session: repos.session, meWaitMs: NotificationOpening.shared.ME_WAIT_MS
            ) else { return }
            switch onEnum(of: outcome) {
            case .launch(let l): plaid.fix(l.itemId)
            case .alreadyConnected(let a): toasts.show(a.message)
            case .ignore: break
            }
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
            accountId: account.id, limitText: account.manualLimitText, limitError: nil, alertText: nil, alertError: nil,
            rememberedAlertCents: nil, readOnly: !owner, contributionText: nil, contributionError: nil, growthDragBp: nil, drawStartOpen: false, showPlanTable: false
        )
        update { $0.settingsForm = form; $0.countsTowardOpen = false }
        // Usually cached for Overview; Accounts can be opened first.
        if owner, repos.retirement.retirement.value.value == nil { Task { [repos] in _ = try? await repos.retirement.refresh() } }
        // The balance alert's "off for you" note shows once settings have loaded; nothing waits on them.
        if owner, BalanceAlertDisplay.shared.sheetItem(account: account, settings: nil) != nil {
            Task { [repos] in _ = try? await repos.notificationSettings.refreshIfStale() }
        }
    }

    func closeSettings() {
        // Closing blurs every field: valid typed text saves (the limit first, so the alert amount is checked against it);
        // bad text is dropped and Accounts says what wasn't saved (custom-amounts.md §3.3). Then the contribution field.
        let accountId = local.settingsForm?.accountId
        let limit = commitLimit(closing: true)
        let account = alertAccount.map { a in limit.saved.map { AccountsRowsKt.accountWithManualLimit(account: a, cents: $0.cents) } ?? a }
        let alert = commitAlertAmount(closing: true, account: account)
        let notSaved = [limit.closedMessage, alert.closedMessage].compactMap { $0 }
        if let accountId, limit.saved != nil || alert.save != nil { saveClosingFields(accountId, limit.saved, alert.save) }
        commitContribution(closing: true)
        update { $0.settingsForm = nil; $0.countsTowardOpen = false }
        if !notSaved.isEmpty { toasts.show(notSaved.joined(separator: " ")) }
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

    /// Cards whose bank sends pending purchases as credits: count them as spending until they post.
    func setPendingReversed(_ accountId: String, _ on: Bool) {
        guard state.canEditAccountSettings else { return }
        Task { [repos, toasts] in
            let r = try? await repos.connections.setPendingReversed(accountId: accountId, reversed: on)
            Self.toastIfFailed(r, toasts)
        }
    }

    // MARK: Balance alerts

    /// The open account, while its owner has the sheet open (shared `BalanceAlertDisplay` guards the rest).
    private var alertAccount: Account? {
        guard let form = local.settingsForm, !form.readOnly else { return nil }
        return allAccounts.first { $0.id == form.accountId }
    }

    /// The alert's switch (custom-amounts.md §3.3): on sends the pre-fill (shared `prefillCents`: the amount it held when
    /// it was turned off in this sheet, else the default), off its clear. The repository's per-account queue saves
    /// optimistically and rolls back; a failure says why.
    func setBalanceAlert(_ on: Bool) {
        guard state.canEditAccountSettings, let account = alertAccount, let form = local.settingsForm,
              let control = BalanceAlertDisplay.shared.sheetItem(account: account, settings: nil) as? BalanceAlertSheetItemControl else { return }
        let kind = control.kind
        let saved = BalanceAlertDisplay.shared.savedCents(account: account, kind: kind)
        let cents: KotlinLong?
        if on {
            guard let c = BalanceAlertDisplay.shared.prefillCents(account: account, kind: kind, remembered: form.rememberedAlertCents) else { return }
            cents = c
        } else {
            cents = nil
        }
        let remembered = on ? form.rememberedAlertCents : saved
        update { $0.settingsForm = $0.settingsForm?.with(alertText: .some(nil), alertError: .some(nil), rememberedAlertCents: .some(remembered)) }
        let id = account.id
        Task { [repos, toasts] in
            let r = try? await repos.connections.setBalanceAlert(accountId: id, kind: kind, cents: cents)
            if let message = Self.failure(r) { toasts.show(BalanceAlertDisplay.shared.saveFailed(message: message)) }
        }
    }

    /// The alert's amount field, as typed (clears its error).
    func editAlertAmount(_ text: String) {
        guard state.canEditAccountSettings else { return }
        update { $0.settingsForm = $0.settingsForm?.with(alertText: .some(text), alertError: .some(nil)) }
    }

    /// Keyboard Done or blur on the alert amount.
    func saveAlertAmount() { _ = commitAlertAmount() }

    /// What committing the alert amount did: the toast text for bad text on close, or (closing) the save to send.
    private struct AlertCommit {
        var closedMessage: String?
        var save: (kind: BalanceAlertKind, cents: Int64)?
    }

    /// The sheet closed with text to save in the limit and/or the amount: shared `saveClosingFields` queues the limit
    /// first, so the server checks the amount against it. The sheet is gone, so a failure says so on Accounts.
    private func saveClosingFields(_ accountId: String, _ limit: FieldCommitSave?, _ alert: (kind: BalanceAlertKind, cents: Int64)?) {
        Task { [repos, toasts] in
            let r = try? await AccountsRowsKt.saveClosingFields(
                repos.connections, accountId: accountId, saveLimit: limit != nil, limitCents: limit?.cents,
                kind: alert?.kind, alertCents: alert.map { KotlinLong(value: $0.cents) }
            )
            if limit != nil, let message = Self.failure(r?.limit) { toasts.show(message) }
            if alert != nil, let message = Self.failure(r?.alert) { toasts.show(BalanceAlertDisplay.shared.saveFailed(message: message)) }
        }
    }

    /// Keyboard Done, blur or the sheet closing on the alert amount (custom-amounts.md §3.3, shared `AccountSettingsFields`).
    /// Bad text shows its error, or (`closing` the sheet) is dropped and its toast text returned. A save that fails puts the
    /// typed text back with `AppError.message` as its error while the sheet is open. `closing`: the save is returned for
    /// `saveClosingFields`, not sent here. `account`: the open account, with a credit limit saved in the same close applied.
    private func commitAlertAmount(closing: Bool = false, account: Account?? = nil) -> AlertCommit {
        guard state.canEditAccountSettings, let account = account ?? alertAccount, let form = local.settingsForm,
              let text = form.alertText else { return AlertCommit() }
        switch onEnum(of: AccountSettingsFields.shared.alert(account: account, text: text)) {
        case .unchanged:
            update { $0.settingsForm = $0.settingsForm?.with(alertText: .some(nil), alertError: .some(nil)) }
        case .invalid(let c):
            if closing { return AlertCommit(closedMessage: c.closedMessage) }
            update { $0.settingsForm = $0.settingsForm?.with(alertError: .some(c.error)) }
        case .save(let c):
            guard let cents = c.cents?.int64Value,
                  let kind = (BalanceAlertDisplay.shared.sheetItem(account: account, settings: nil) as? BalanceAlertSheetItemControl)?.kind
            else { return AlertCommit() }
            // Back to showing the saved amount: the queue already shows the new one.
            update { $0.settingsForm = $0.settingsForm?.with(alertText: .some(nil), alertError: .some(nil)) }
            if closing { return AlertCommit(save: (kind, cents)) }
            let id = account.id
            Task { [repos, toasts] in
                let r = try? await repos.connections.saveBalanceAlertAmount(accountId: id, kind: kind, cents: cents)
                guard let message = Self.failure(r) else { return }
                if let f = self.local.settingsForm, f.accountId == id, f.alertText == nil {
                    self.update { $0.settingsForm = f.with(alertText: .some(text), alertError: .some(message)) }
                } else {
                    toasts.show(BalanceAlertDisplay.shared.saveFailed(message: message))
                }
            }
        }
        return AlertCommit()
    }

    /// The alert's "off for you" note: turns this person's own switch on (optimistic in the repository, so the
    /// note goes away at once and comes back if the save fails). The screen also asks for the OS permission once.
    func turnOnBalanceAlerts(_ sw: NotificationSwitch) {
        Task { [repos, toasts] in
            let r = try? await repos.notificationSettings.setEnabled(switch: sw, on: true)
            if let message = Self.failure(r) { toasts.show(BalanceAlertDisplay.shared.turnOnFailed(message: message)) }
        }
    }

    /// A balance alert's tap (shared `NotificationOpening.account`): after the connections load, Accounts scrolled to
    /// that account's row (its group opened first), owner and member alike, never its sheet; or a message when it's
    /// gone or hidden.
    func revealFromNotification(_ accountId: String) {
        Task { [repos] in
            let r = try? await repos.connections.refresh()
            var list: [Connection]?
            if let r, case .ok(let ok) = onEnum(of: r) { list = ok.value as? [Connection] }
            let loaded = list ?? repos.connections.connections.value.value as? [Connection]
            switch onEnum(of: NotificationOpening.shared.account(accountId: accountId, connections: loaded)) {
            case .reveal(let o):
                if collapsedGroups.contains(o.groupKey) { toggleGroup(o.groupKey) }
                update { $0.revealAccountId = o.accountId }
            case .gone(let g): toasts.show(g.message)
            case .ignore: break
            }
        }
    }

    /// The row from `revealAccountId` was scrolled to.
    func accountRevealed() { update { $0.revealAccountId = nil } }

    // MARK: Counts toward retirement

    func openCountsToward() { if state.countsToward?.canChange == true { update { $0.countsTowardOpen = true } } }
    func closeCountsToward() { update { $0.countsTowardOpen = false } }

    /// A person links the open account to them (moving it from the other person); "Not counted" (nil) unlinks it.
    /// Optimistic in the repository; the picker goes back to the account's sheet at once. A move, or a balance typed in
    /// again, says so with Undo (plan §2.5).
    func pickCountsToward(_ personId: String?) {
        update { $0.countsTowardOpen = false }
        guard state.canManageBanks, let accountId = local.settingsForm?.accountId, let plan = repos.retirement.retirement.value.value else { return }
        guard let pick = RetirementBalanceDisplay.shared.pickTarget(r: plan, accountId: accountId, personId: personId) else { return }
        let target = pick.personId
        Task {
            let r = try? await (pick.linked
                ? repos.retirement.link(personId: target, accountId: accountId)
                : repos.retirement.unlink(personId: target, accountId: accountId))
            // The repository rolled back and refetched on failure (409 `account_taken` shows who has it now).
            guard let r, case .ok(let ok) = onEnum(of: r), let change = ok.value as? RetirementLinkChange else { return Self.toastIfFailed(r, toasts) }
            guard let after = repos.retirement.retirement.value.value,
                  let outcome = RetirementBalanceDisplay.shared.linkOutcome(after: after, personId: target, accountId: accountId, linked: pick.linked, change: change)
            else { return }
            toasts.show(outcome.text, undo: outcome.undo.map { undo in { [weak self] in self?.relink(undo) } })
        }
    }

    /// Undo after a pick: count the account for that person again.
    private func relink(_ undo: RetirementUndo) {
        guard state.canManageBanks, repos.retirement.person(id: undo.personId) != nil else { return }
        Task { [repos, toasts] in
            let r = try? await repos.retirement.link(personId: undo.personId, accountId: undo.accountId)
            Self.toastIfFailed(r, toasts)
        }
    }

    func editLimit(_ text: String) {
        update { $0.settingsForm = $0.settingsForm?.with(limitText: text, limitError: nil) }
    }

    /// Keyboard Done or blur on the credit limit: saves when it parses and differs (cleared = Remove limit).
    func saveLimit() { _ = commitLimit() }

    /// Remove limit: back to what the bank reports.
    func clearLimit() { _ = commitLimit(clear: true) }

    /// What committing the credit limit did: the limit it `saved` (if any), or the toast text for bad text on close.
    private struct LimitCommit {
        var saved: FieldCommitSave?
        var closedMessage: String?
    }

    /// Keyboard Done, blur, the sheet closing or Remove limit (`clear`) on the credit limit (custom-amounts.md §3.3, shared
    /// `AccountSettingsFields`): more than $0, or cleared to go back to what the bank reports. Through the account's
    /// settings queue, so a limit and an alert amount reach the server in the order they were typed. A failed save puts
    /// the typed text back with `AppError.message` as its error while the sheet is open, else says so on Accounts.
    /// `closing`: the save is returned for `saveClosingFields`, not sent here.
    private func commitLimit(closing: Bool = false, clear: Bool = false) -> LimitCommit {
        guard state.canEditAccountSettings, let account = alertAccount, account.canSetCreditLimit, let form = local.settingsForm else { return LimitCommit() }
        let text = clear ? "" : form.limitText
        let save: FieldCommitSave
        switch onEnum(of: AccountSettingsFields.shared.limit(account: account, text: text)) {
        case .save(let c): save = c
        case .invalid(let c):
            if closing { return LimitCommit(closedMessage: c.closedMessage) }
            update { $0.settingsForm = $0.settingsForm?.with(limitError: .some(c.error)) }
            return LimitCommit()
        case .unchanged:
            update { $0.settingsForm = $0.settingsForm?.with(limitText: account.manualLimitText, limitError: .some(nil)) }
            return LimitCommit()
        }
        let shown = AccountsRowsKt.creditLimitText(cents: save.cents)
        update { $0.settingsForm = $0.settingsForm?.with(limitText: shown, limitError: .some(nil)) }
        if closing { return LimitCommit(saved: save) }
        let id = account.id
        Task { [repos, toasts] in
            let r = try? await AccountsRowsKt.setCreditLimitCents(repos.connections, accountId: id, cents: save.cents)
            guard let message = Self.failure(r) else { return }
            if let f = self.local.settingsForm, f.accountId == id, f.limitText == shown {
                self.update { $0.settingsForm = f.with(limitText: text, limitError: .some(message)) }
            } else {
                toasts.show(message)
            }
        }
        return LimitCommit(saved: save)
    }

    // MARK: 529 projection

    /// The open sheet's account, if the owner has it open and it's a 529 (members never edit).
    private var planAccount: Account? {
        guard let form = local.settingsForm, !form.readOnly, state.canEditAccountSettings else { return nil }
        return allAccounts.first { $0.id == form.accountId && $0.group == .plans529 }
    }

    private func editPlanForm(_ f: (AccountSettingsForm) -> AccountSettingsForm) {
        guard planAccount != nil, let form = local.settingsForm else { return }
        update { $0.settingsForm = f(form) }
    }

    /// Anyone's view of the projection, a member's included.
    func togglePlanTable() {
        guard let form = local.settingsForm else { return }
        update { $0.settingsForm = form.with(showPlanTable: !form.showPlanTable) }
    }

    func openDrawStart() { editPlanForm { $0.with(drawStartOpen: true) } }
    func closeDrawStart() { editPlanForm { $0.with(drawStartOpen: false) } }

    /// First setup saves the default plan with the picked month; later picks change only the month. Back to the sheet.
    func pickDrawStart(_ month: Kotlinx_datetimeYearMonth) {
        guard let account = planAccount, let editor = state.settings?.plan529?.section.editor,
              month.compareTo(other: editor.rangeStart) >= 0, month.compareTo(other: editor.rangeEnd) <= 0 else { return }
        closeDrawStart()
        let plan = account.plan529?.with(drawStart: month) ?? Plan529Math.shared.defaultPlan(drawStart: month)
        if !plan.isEqual(account.plan529) { savePlan(plan) }
    }

    func stepDrawYears(_ delta: Int) {
        guard let plan = planAccount?.plan529 else { return }
        let years = min(max(plan.drawYears + Int32(delta), Plan529Math.shared.DRAW_YEARS_MIN), Plan529Math.shared.DRAW_YEARS_MAX)
        if years != plan.drawYears { savePlan(plan.with(drawYears: years)) }
    }

    /// The Growth slider moving (the chart follows); `releaseGrowth` saves.
    func dragGrowth(_ bp: Int) {
        let clamped = min(max(Int32(bp), 0), Plan529Math.shared.GROWTH_MAX_BP)
        editPlanForm { $0.with(growthDragBp: KotlinInt(int: clamped)) }
    }

    func releaseGrowth() {
        let bp = local.settingsForm?.growthDragBp?.int32Value
        if let bp, let plan = planAccount?.plan529, bp != plan.growthBp { savePlan(plan.with(growthBp: bp)) }
        editPlanForm { $0.with(growthDragBp: .some(nil)) }
    }

    func editContribution(_ text: String) {
        editPlanForm { $0.with(contributionText: text, contributionError: .some(nil)) }
    }

    /// Done or blur: a valid amount that differs from the saved one saves; an invalid one shows its error (or,
    /// `closing` the sheet, is dropped).
    func commitContribution(closing: Bool = false) {
        guard let form = local.settingsForm, let text = form.contributionText, let plan = planAccount?.plan529 else { return }
        if form.contributionError != nil && !closing { return }
        let parsed = Plan529Input.shared.parseContribution(text: text)
        guard let cents = parsed.cents?.int64Value else {
            if !closing { editPlanForm { $0.with(contributionError: parsed.error) } }
            return
        }
        // Back to showing the saved amount (the optimistic plan already holds the new one).
        editPlanForm { $0.with(contributionText: .some(nil), contributionError: .some(nil)) }
        if cents != plan.monthlyContributionCents { savePlan(plan.with(contributionCents: cents), typed: text) }
    }

    /// Optimistic, serialized, latest-wins in the repository. A failure that rolled back says why; a typed amount that
    /// failed comes back into the field with the same words until it's edited.
    private func savePlan(_ plan: Plan529, typed: String? = nil) {
        guard let accountId = local.settingsForm?.accountId else { return }
        Task { [repos, toasts] in
            let r = try? await repos.connections.setPlan529(accountId: accountId, plan: plan)
            let message: String
            if let r { guard case .err(let e) = onEnum(of: r) else { return }; message = e.error.message } else { message = AppErrorOffline.shared.message }
            toasts.show(message)
            guard let typed, let form = self.local.settingsForm, form.accountId == accountId, form.contributionText == nil else { return }
            self.update { $0.settingsForm = form.with(contributionText: typed, contributionError: message) }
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

    /// A failed save's `AppError.message` (offline when the call threw), or nil when it saved.
    private static func failure(_ r: ApiResult?) -> String? {
        guard let r else { return AppErrorOffline.shared.message }
        if case .err(let e) = onEnum(of: r) { return e.error.message }
        return nil
    }

    private static func toastIfFailed(_ r: ApiResult?, _ toasts: ToastCenter) {
        if let r, case .err(let e) = onEnum(of: r) { toasts.show(e.error.message) } else if r == nil { toasts.show(AppErrorOffline.shared.message) }
    }
}

extension AccountSettingsForm {
    /// Kotlin `copy` with Swift defaults (SKIE's `doCopy` needs every argument). `.some(nil)` clears an optional.
    func with(
        limitText: String? = nil, limitError: String?? = nil, alertText: String?? = nil, alertError: String?? = nil,
        rememberedAlertCents: KotlinLong?? = nil, contributionText: String?? = nil,
        contributionError: String?? = nil, growthDragBp: KotlinInt?? = nil, drawStartOpen: Bool? = nil, showPlanTable: Bool? = nil
    ) -> AccountSettingsForm {
        doCopy(
            accountId: accountId, limitText: limitText ?? self.limitText, limitError: limitError ?? self.limitError,
            alertText: alertText ?? self.alertText, alertError: alertError ?? self.alertError,
            rememberedAlertCents: rememberedAlertCents ?? self.rememberedAlertCents, readOnly: readOnly, contributionText: contributionText ?? self.contributionText,
            contributionError: contributionError ?? self.contributionError, growthDragBp: growthDragBp ?? self.growthDragBp,
            drawStartOpen: drawStartOpen ?? self.drawStartOpen, showPlanTable: showPlanTable ?? self.showPlanTable
        )
    }
}

private extension Plan529 {
    func with(growthBp: Int32? = nil, contributionCents: Int64? = nil, drawStart: Kotlinx_datetimeYearMonth? = nil, drawYears: Int32? = nil) -> Plan529 {
        doCopy(
            growthBp: growthBp ?? self.growthBp, monthlyContributionCents: contributionCents ?? monthlyContributionCents,
            drawStartMonth: drawStart ?? drawStartMonth, drawYears: drawYears ?? self.drawYears
        )
    }
}
