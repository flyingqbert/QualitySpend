import SwiftUI
@preconcurrency import Shared

enum AccountsDestination: Hashable {
    case rules, categories, family, developerOptions
}

/// The Accounts tab: owns its model for as long as the tab lives.
struct AccountsRoute: View {
    @Environment(AppContainer.self) private var app
    @State private var model: AccountsModel?
    @State private var notifications: NotificationsModel?

    var body: some View {
        Group {
            if let model, let notifications {
                AccountsScreen(model: model, notifications: notifications)
                    .task { await model.run() }
                    .task { await notifications.run() }
            } else {
                Color.clear
            }
        }
        .onAppear {
            if model == nil { model = AccountsModel(app: app) }
            if notifications == nil { notifications = NotificationsModel(app: app) }
        }
    }
}

/// What the screen's views can do (the model, or no-ops in snapshots).
struct AccountsActions {
    var retry: () -> Void = {}
    var syncAll: () async -> Void = {}
    var syncNow: (String) -> Void = { _ in }
    var fix: (String) -> Void = { _ in }
    var link: () -> Void = {}
    var toggleBanks: () -> Void = {}
    var toggleGroup: (String) -> Void = { _ in }
    var togglePeek: (AccountsPeek) -> Void = { _ in }
    var openSettings: (String) -> Void = { _ in }
    var openManage: () -> Void = {}
    var setHideBalances: (Bool) -> Void = { _ in }
    var navigate: (AccountsDestination) -> Void = { _ in }
    var toggleDevices: () -> Void = {}
    var toggleDeviceGroup: (DevicePlatform) -> Void = { _ in }
    var retryDevices: () -> Void = {}
    var requestSignOut: (SignOutTarget) -> Void = { _ in }
    var openDelete: () -> Void = {}
    var openNotifications: () -> Void = {}
    /// Accounts › Getting started: the walkthrough again, at page 1 (never counted as seen).
    var openWelcome: () -> Void = {}
    /// A tap on the version line (7 quick ones turn on Developer options).
    var tapVersion: () -> Void = {}
    /// The row from `AccountsUiState.revealAccountId` was scrolled to and focused.
    var accountRevealed: () -> Void = {}
}

extension AccountsActions {
    @MainActor init(
        _ m: AccountsModel, navigate: @escaping (AccountsDestination) -> Void, openNotifications: @escaping () -> Void = {},
        openWelcome: @escaping () -> Void = {}, tapVersion: @escaping () -> Void = {}
    ) {
        self.init(
            retry: m.retry, syncAll: m.syncAll, syncNow: m.syncNow, fix: m.fix, link: m.link, toggleBanks: m.toggleBanks,
            toggleGroup: m.toggleGroup, togglePeek: m.togglePeek, openSettings: m.openSettings, openManage: m.openManageAccounts,
            setHideBalances: m.setHideBalances, navigate: navigate, toggleDevices: m.toggleDevices, toggleDeviceGroup: m.toggleDeviceGroup,
            retryDevices: m.retryDevices, requestSignOut: m.requestSignOut, openDelete: m.openDeleteAccount,
            openNotifications: openNotifications, openWelcome: openWelcome, tapVersion: tapVersion, accountRevealed: m.accountRevealed
        )
    }
}

struct AccountsScreen: View {
    @Bindable var model: AccountsModel
    let notifications: NotificationsModel
    @State private var destination: AccountsDestination?
    @Environment(\.scenePhase) private var scenePhase
    @Environment(AppContainer.self) private var app
    @Environment(WelcomeModel.self) private var welcome: WelcomeModel?

    /// The model's state plus which Plaid Link is getting ready (the app's controller).
    private var screenState: AccountsUiState {
        var s = model.state
        s.preparingLink = app.plaid.preparing
        return s
    }

    var body: some View {
        let s = screenState
        AccountsContent(
            state: s,
            actions: AccountsActions(
                model, navigate: { destination = $0 }, openNotifications: notifications.show, openWelcome: { welcome?.replay() },
                tapVersion: tapVersion
            ),
            versionText: AppConfig.versionText, notificationsTrailing: notifications.state.entryTrailing,
            devOptionsRow: app.devOptions.visible
        )
            .navigationDestination(item: $destination) { d in
                switch d {
                case .rules: RulesRoute()
                case .categories: ManageCategoriesRoute()
                case .family: FamilyRoute()
                case .developerOptions: DeveloperOptionsRoute()
                }
            }
            .qsSheet(isPresented: Binding(get: { s.manageAccountsOpen }, set: { if !$0 { model.closeManageAccounts() } })) {
                ManageAccountsSheet(state: model.state, onSetShown: model.setShown, onClose: model.closeManageAccounts)
            }
            .qsSheet(isPresented: Binding(get: { s.settings != nil }, set: { if !$0 { model.closeSettings() } })) {
                if let settings = model.state.settings, let editor = settings.plan529?.section.editor {
                    // In place of the settings, as on Android (a second sheet on top stops this one from sizing to its
                    // content). Its X or a month goes back, so a swipe doesn't close both.
                    DrawStartSheet(accountTitle: settings.title, editor: editor, onPick: model.pickDrawStart, onClose: model.closeDrawStart)
                        .interactiveDismissDisabled()
                } else if let settings = model.state.settings {
                    AccountSettingsSheet(
                        model: settings, onInOverview: { model.setInOverview(settings.accountId, $0) }, onEditLimit: model.editLimit,
                        onSaveLimit: model.saveLimit, onClearLimit: model.clearLimit,
                        onPendingReversed: { model.setPendingReversed(settings.accountId, $0) }, plan: Plan529Actions(model),
                        onTogglePeek: model.togglePeek, countsToward: model.state.countsToward, onOpenCountsToward: model.openCountsToward,
                        onSetBalanceAlert: model.setBalanceAlert, onEditAlertAmount: model.editAlertAmount,
                        onSaveAlertAmount: model.saveAlertAmount,
                        onTurnOnBalanceAlerts: { sw in
                            // Saves the person's own switch, then asks for the OS permission if it was never asked.
                            model.turnOnBalanceAlerts(sw)
                            notifications.switchTurnedOnElsewhere()
                        },
                        onClose: model.closeSettings
                    )
                    // On top of the account's sheet: a pick, ✕ or a swipe down closes only the picker.
                    .qsSheet(isPresented: Binding(get: { model.state.countsTowardOpen }, set: { if !$0 { model.closeCountsToward() } })) {
                        if let counts = model.state.countsToward {
                            CountsTowardSheet(model: counts, onPick: model.pickCountsToward, onClose: model.closeCountsToward)
                        } else {
                            Color.clear.frame(height: 1)
                        }
                    }
                }
            }
            .qsSheet(isPresented: Binding(get: { s.deleteAccount != nil }, set: { if !$0 { model.closeDeleteAccount() } })) {
                if let form = model.state.deleteAccount {
                    DeleteAccountSheet(form: form, onConfirm: model.confirmDeleteAccount, onClose: model.closeDeleteAccount)
                }
            }
            .alert(
                s.confirmSignOut?.title ?? "", isPresented: Binding(get: { s.confirmSignOut != nil }, set: { if !$0 { model.dismissSignOut() } }),
                presenting: s.confirmSignOut
            ) { _ in
                Button("Cancel", role: .cancel) { model.dismissSignOut() }
                Button("Sign out", role: .destructive) { model.confirmSignOut() }
            } message: { Text($0.message) }
            .notificationsSheet(notifications)
            .onChange(of: scenePhase) { _, phase in if phase != .active { model.maskAll() } }
            .onDisappear {
                model.maskAll()
                app.devOptions.resetCount()
            }
            // A re-auth notification: Accounts with nothing pushed, and (Fix connection) that bank's update flow once. A
            // balance alert: that account's row scrolled to and focused once.
            .onAppear(perform: consumeRequest)
            .onChange(of: app.router.accountsRequest) { consumeRequest() }
    }

    private func tapVersion() {
        if let message = app.devOptions.tapVersion() { app.toasts.show(message) }
    }

    private func consumeRequest() {
        guard let r = app.router.accountsRequest else { return }
        app.router.accountsRequest = nil
        destination = nil
        if let id = r.fixConnectionId { model.fixFromNotification(id) }
        if let id = r.accountId { model.revealFromNotification(id) }
    }
}

/// m-accounts: banks, the accounts with their balances, then settings (Hide balances, Rules, Categories, Family,
/// devices, sign out) and Delete account in its own card.
struct AccountsContent: View {
    let state: AccountsUiState
    let actions: AccountsActions
    /// "Version 0.1.0 (292)", the screen's last line; nil leaves it out.
    var versionText: String? = nil
    /// The Notifications row's trailing: "Off" when this phone can't show any of them, else nil.
    var notificationsTrailing: String? = nil
    /// The Developer options row (debug builds, or turned on on this device).
    var devOptionsRow = false
    /// VoiceOver focus for a balance alert's account row.
    @AccessibilityFocusState private var focusedAccount: String?

    static func accountRowId(_ id: String) -> String { "account-\(id)" }

    var body: some View {
        ScrollViewReader { proxy in
            scroll.onChange(of: state.revealAccountId, initial: true) { _, id in
                guard let id else { return }
                Task { @MainActor in
                    // After the opened group's first layout.
                    try? await Task.sleep(for: .milliseconds(150))
                    withAnimation { proxy.scrollTo(Self.accountRowId(id), anchor: .center) }
                    try? await Task.sleep(for: .milliseconds(350))
                    focusedAccount = id
                    actions.accountRevealed()
                }
            }
        }
    }

    private var scroll: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                QsTopBar(title: "Accounts")
                VStack(spacing: QsSpacing.m) {
                    banks
                    // 24 below the accounts section, whatever follows it: Link another account, or a member's Settings.
                    if hasBanks && state.canManageBanks { linkAnother.padding(.top, QsSpacing.m) }
                    SettingsCard(state: state, actions: actions, notificationsTrailing: notificationsTrailing, devOptionsRow: devOptionsRow)
                        .padding(.top, hasBanks && !state.canManageBanks ? QsSpacing.m : 0)
                    QsListCard {
                        NavigationRow(title: "Delete account", icon: .trash, showChevron: false, destructive: true, action: actions.openDelete)
                    }
                    .padding(.top, QsSpacing.m)
                    if let versionText { VersionLine(text: versionText, onTap: actions.tapVersion) }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.bottom, QsSpacing.xl)
            }
        }
        .refreshable { await actions.syncAll() }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
    }

    /// The banks and accounts show (not loading, failed or empty).
    private var hasBanks: Bool { !state.loading && state.error == nil && !state.connections.isEmpty }

    @ViewBuilder private var banks: some View {
        if state.loading {
            SkeletonList(rows: 4)
        } else if let error = state.error {
            ErrorState(message: error, onRetry: actions.retry)
        } else if state.connections.isEmpty {
            if state.canManageBanks {
                QsCard(spacing: QsSpacing.m) {
                    Text("Link your bank").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
                    Text("QualitySpend reads purchases through Plaid. Linked once for your whole account: your other devices see it automatically.")
                        .qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    QsPrimaryButton(text: "Link a bank", icon: .bank, loading: state.preparingLink == .newAccount, loadingText: "Opening Plaid…", action: actions.link)
                }
            } else {
                EmptyState(title: "No bank linked yet", message: "\(state.ownerName) links banks for the family. Purchases show here once they do.", icon: .bank)
            }
        } else {
            if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
            if let summary = state.banks {
                BanksCard(state: state, banks: summary, actions: actions)
            } else {
                ForEach(state.connections, id: \.id) { card in
                    QsCard { ConnectionCardContent(card: card, state: state, actions: actions) }
                }
            }
            // The section's title floats on the ground: 24 above it, 12 inside.
            AccountsInAppSection(state: state, actions: actions, focus: $focusedAccount).padding(.top, QsSpacing.m)
            if state.isMember {
                InfoNote(text: "\(state.ownerName) manages the family's banks and account settings.", icon: .info)
            }
        }
    }

    private var linkAnother: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            QsSecondaryButton(text: "Link another account", icon: .plus, loading: state.preparingLink == .newAccount, loadingText: "Opening Plaid…", action: actions.link)
            HelperText(text: "Linked once for your whole account — your other devices see it automatically.")
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: Banks

/// 2+ banks: one summary that opens in place to every bank's card; closed, banks needing re-auth stay pinned.
private struct BanksCard: View {
    let state: AccountsUiState
    let banks: BanksSummary
    let actions: AccountsActions

    var body: some View {
        QsListCard {
            BanksSummaryHeader(summary: banks, expanded: state.banksExpanded, onToggle: actions.toggleBanks)
            if banks.showSyncAll {
                QsDivider()
                QsSecondaryButton(
                    text: AccountsDisplay.shared.SYNC_ALL, icon: .sync, loading: state.syncingAll,
                    loadingText: AccountsDisplay.shared.SYNC_ALL_LOADING, accessibilityLabel: AccountsDisplay.shared.SYNC_ALL
                ) { Task { await actions.syncAll() } }
                    .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
            }
            if state.banksExpanded {
                ForEach(state.connections, id: \.id) { card in
                    QsDivider()
                    ConnectionCardContent(card: card, state: state, actions: actions).padding(QsSpacing.l)
                }
            } else if !banks.pinned.isEmpty {
                let pinned = Set(banks.pinned.map(\.id))
                ForEach(state.syncRows.filter { pinned.contains($0.id) }, id: \.id) { row in
                    QsDivider()
                    SyncRow(row: row, fixing: state.preparingLink == .fix(row.id), onFix: banks.showFix ? { actions.fix(row.id) } : nil, pinned: true)
                }
                if banks.ownerNoteCount > 0 {
                    QsDivider()
                    Text("\(state.ownerName) can reconnect \(banks.ownerNoteCount > 1 ? "them" : "it") in Accounts.")
                        .qsStyle(QsType.caption).foregroundStyle(QsColors.ink)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                }
            }
        }
    }
}

/// One bank: logo (or the warning tile), name, then its status with Fix connection or Sync now.
struct ConnectionCardContent: View {
    let card: ConnectionCardModel
    let state: AccountsUiState
    let actions: AccountsActions
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let syncing = state.syncingAll || state.syncingItemId == card.id
        VStack(alignment: .leading, spacing: QsSpacing.m) {
            HStack(spacing: QsSpacing.m) {
                if card.needsReauth {
                    IconTile(background: QsColors.warningSoft, border: nil) { QsIconView(.warning, size: 22).foregroundStyle(QsColors.warning) }
                } else {
                    BankLogoTile(logo: card.logo, size: 40) {
                        IconTile { QsIconView(.bank, size: 22).foregroundStyle(QsColors.ink) }
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(card.title).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                    Text(card.subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
            if card.needsReauth {
                ConnectionStatusText(state: .needsReauth, detail: card.detail)
                if state.canManageBanks {
                    QsPrimaryButton(text: "Fix connection", size: .medium, loading: state.preparingLink == .fix(card.id), loadingText: "Opening Plaid…", accessibilityLabel: "Fix connection for \(card.name)") { actions.fix(card.id) }
                } else {
                    Text("\(state.ownerName) can reconnect it in Accounts.").qsStyle(QsType.caption).foregroundStyle(QsColors.ink)
                }
            } else {
                let status = ConnectionStatusText(state: .connected, detail: syncing ? "Syncing now…" : card.detail)
                let button = QsSecondaryButton(
                    text: "Sync now", size: .small, loading: syncing, loadingText: "Syncing…", accessibilityLabel: card.syncLabel
                ) { actions.syncNow(card.id) }
                    .fixedSize()
                if typeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: QsSpacing.s) { status; button }
                } else {
                    HStack(spacing: QsSpacing.s) { status.frame(maxWidth: .infinity, alignment: .leading); button }
                }
            }
        }
    }
}

// MARK: Accounts in QualitySpend

/// The title on the ground, one card per group (its header is the card's top row), then Manage. One kind of account:
/// a single card without a header.
private struct AccountsInAppSection: View {
    let state: AccountsUiState
    let actions: AccountsActions
    /// A balance alert's account row takes VoiceOver focus.
    var focus: AccessibilityFocusState<String?>.Binding

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.m) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Accounts in QualitySpend").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                Text(state.activeSummary).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
            .padding(.horizontal, QsSpacing.xs)
            if let groups = state.rows?.accountGroups {
                ForEach(groups, id: \.key) { group in
                    QsListCard {
                        ExpandableRow(
                            title: group.title, trailing: group.countText, expanded: group.expanded, onToggle: { actions.toggleGroup(group.key) },
                            groupHeading: true
                        ) {
                            rows(group.rows, underHeader: true)
                        }
                    }
                }
            } else if let accounts = state.rows?.activeAccounts, !accounts.isEmpty {
                QsListCard { rows(accounts, underHeader: false) }
            }
            if state.canEditAccountSettings {
                QsSecondaryButton(text: state.manageLabel, icon: .settings, size: .small, action: actions.openManage)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// A full-width line above every account that isn't the first thing in its card.
    @ViewBuilder private func rows(_ list: [Hideable<AccountBalanceDisplay>], underHeader: Bool) -> some View {
        ForEach(Array(list.enumerated()), id: \.element.value?.id) { i, item in
            if underHeader || i > 0 { QsDivider() }
            if let value = item.value {
                AccountBalanceRow(
                    row: value, hidden: item.hidden, peekable: item.peekable,
                    onTogglePeek: { actions.togglePeek(AccountsPeekRow(accountId: value.id)) },
                    onOpen: state.canOpen(value.id) ? { actions.openSettings(value.id) } : nil, focus: focus
                )
                .id(AccountsContent.accountRowId(value.id))
            }
        }
    }
}

/// One account: name and balance, the credit-used bar, its type, then what's available (warning when over), set aside.
struct AccountBalanceRow: View {
    let row: AccountBalanceDisplay
    var hidden = false
    var peekable = false
    var onTogglePeek: () -> Void = {}
    var onOpen: (() -> Void)?
    /// Where a balance alert's tap moves VoiceOver focus (this row's id), or nil.
    var focus: AccessibilityFocusState<String?>.Binding? = nil
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        HStack(alignment: .center, spacing: 0) {
            Button { onOpen?() } label: { content }
                .buttonStyle(QsPressStyle())
                .disabled(onOpen == nil)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(row.accessibilityLabel)
                .accessibilityAddTraits(onOpen != nil ? .isButton : [])
                .modifier(FocusTarget(focus: focus, id: row.id))
            if peekable {
                PeekButton(hidden: hidden, label: hidden ? "Show balance for \(row.title)" : "Hide balance for \(row.title)", action: onTogglePeek)
            }
            if onOpen != nil {
                QsIconView(.chevronRight, size: 18).foregroundStyle(QsColors.muted).padding(.trailing, QsSpacing.m).accessibilityHidden(true)
            }
        }
    }

    private var content: some View {
        let stack = typeSize.isAccessibilitySize || peekable
        let amount = Text(row.balanceText ?? "No balance").qsStyle(row.balanceText == nil ? QsType.body : QsType.amount)
            .foregroundStyle(row.balanceText == nil ? QsColors.muted : QsColors.ink).monospacedDigit()
        return VStack(alignment: .leading, spacing: 4) {
            if stack {
                Text(row.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                amount
            } else {
                HStack(alignment: .firstTextBaseline, spacing: QsSpacing.m) {
                    Text(row.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                    amount
                }
            }
            if let used = row.creditUsed {
                BudgetProgressBar(progress: used.floatValue, over: row.overLimit, label: "Credit used", stateDescription: row.detailText ?? "")
                    .padding(.vertical, 2)
            }
            Text(row.notInOverview ? "\(row.typeLabel) · Not in Overview" : row.typeLabel).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            if let detail = row.detailText {
                let warn = row.overLimit || row.freeOver
                HStack(spacing: 4) {
                    if row.freeOver { QsIconView(.warning, size: 14) }
                    Text(detail).qsStyle(QsType.caption)
                }
                .foregroundStyle(warn ? QsColors.warning : QsColors.muted)
            }
            if let setAside = row.setAsideText {
                HStack(spacing: 4) {
                    QsIconView(.savings, size: 14).foregroundStyle(QsColors.accent)
                    Text(setAside).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
            }
        }
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, peekable || onOpen != nil ? QsSpacing.xs : QsSpacing.l)
        .padding(.vertical, QsSpacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }
}

// MARK: Settings

struct SettingsCard: View {
    let state: AccountsUiState
    let actions: AccountsActions
    var notificationsTrailing: String? = nil
    var devOptionsRow = false

    var body: some View {
        QsListCard {
            QsLabeledSwitch(
                label: "Hide balances", isOn: Binding(get: { state.hideBalances }, set: actions.setHideBalances),
                description: "Bank balances and retirement amounts stay hidden on this device until you tap the eye.", icon: .eyeOff
            )
            .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.s)
            QsDivider()
            // Per person (the server's settings) and per phone (the permission): opens the notifications sheet.
            NavigationRow(title: NotificationSettingsDisplay.shared.ENTRY_TITLE, icon: .bell, trailing: notificationsTrailing, action: actions.openNotifications)
            QsDivider()
            NavigationRow(title: "Rules", icon: .rules, trailing: state.rulesCount.map(String.init)) { actions.navigate(.rules) }
            QsDivider()
            NavigationRow(title: "Categories", icon: .categories, trailing: state.categoriesCount.map(String.init)) { actions.navigate(.categories) }
            QsDivider()
            NavigationRow(title: "Family", icon: .people, trailing: state.familyPeople.map { $0 == 1 ? "Just you" : "\($0) people" }) { actions.navigate(.family) }
            QsDivider()
            // Help, not an account action: before the devices group.
            NavigationRow(title: WelcomeText.shared.ACCOUNTS_ROW, icon: .info, action: actions.openWelcome)
            QsDivider()
            DevicesSection(state: state, actions: actions)
            QsDivider()
            NavigationRow(title: "Sign out of this device", icon: .signOut, showChevron: false) { actions.requestSignOut(.thisDevice) }
            if devOptionsRow {
                QsDivider()
                NavigationRow(title: DevOptionsText.shared.TITLE, icon: .settings) { actions.navigate(.developerOptions) }
            }
        }
    }
}

private let deviceInset: CGFloat = 48

/// "Signed-in devices": this device first, then single devices and platform groups, then the idle note.
private struct DevicesSection: View {
    let state: AccountsUiState
    let actions: AccountsActions
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        ExpandableRow(
            title: "Signed-in devices", icon: .devices, trailing: state.devices.flatMap { $0.total > 0 ? "\($0.total)" : nil },
            expanded: state.devicesExpanded, onToggle: actions.toggleDevices
        ) {
            VStack(alignment: .leading, spacing: 0) {
                if let error = state.devicesError {
                    InlineErrorBanner(message: error, onRetry: actions.retryDevices).padding(.leading, deviceInset).padding(.trailing, QsSpacing.m).padding(.bottom, QsSpacing.s)
                }
                if let list = state.devices {
                    let nested: CGFloat = typeSize.isAccessibilitySize ? deviceInset : 64
                    if let current = list.current {
                        DeviceRowView(row: current, indent: deviceInset, onSignOut: nil)
                        QsDivider(inset: deviceInset)
                    }
                    ForEach(Array(list.entries.enumerated()), id: \.offset) { _, entry in
                        switch onEnum(of: entry) {
                        case .single(let single):
                            DeviceRowView(row: single.row, indent: deviceInset) {
                                actions.requestSignOut(.otherDevice(id: single.row.id, name: single.row.name))
                            }
                        case .group(let group):
                            ExpandableRow(
                                title: group.title, subtitle: group.subtitle, expanded: state.expandedDeviceGroups.contains(group.platform),
                                onToggle: { actions.toggleDeviceGroup(group.platform) }, leadingInset: deviceInset
                            ) {
                                ForEach(group.rows, id: \.id) { row in
                                    DeviceRowView(row: row, indent: nested) { actions.requestSignOut(.otherDevice(id: row.id, name: row.name)) }
                                    QsDivider(inset: nested)
                                }
                                NavigationRow(title: group.signOutAll.rowLabel, icon: .signOut, showChevron: false) {
                                    actions.requestSignOut(.platform(group.signOutAll))
                                }
                                .padding(.leading, nested - QsSpacing.l)
                            }
                        }
                        QsDivider(inset: deviceInset)
                    }
                    HelperText(text: "Devices unused for \(DevicePolicy.shared.IDLE_DAYS) days sign out on their own.")
                        .padding(.leading, deviceInset - 4).padding(.trailing, QsSpacing.m).padding(.vertical, QsSpacing.m)
                } else if state.devicesLoading {
                    SkeletonList(rows: 2).padding(.leading, deviceInset).padding(.trailing, QsSpacing.m).padding(.bottom, QsSpacing.m)
                }
            }
        }
    }
}

/// One device: name and "iOS · active 3 hours ago", and Sign out unless it's this device. At AX sizes the button stacks.
private struct DeviceRowView: View {
    let row: DeviceRowDisplay
    let indent: CGFloat
    let onSignOut: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let text = VStack(alignment: .leading, spacing: 2) {
            Text(row.name).qsStyle(QsType.label).foregroundStyle(QsColors.ink)
            Text(row.subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
        }
        .frame(minHeight: QsSpacing.touchTarget)
        .accessibilityElement(children: .combine)
        let layout = typeSize.isAccessibilitySize && onSignOut != nil ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: QsSpacing.s))
        layout {
            text.frame(maxWidth: .infinity, alignment: .leading)
            if let onSignOut {
                QsSecondaryButton(text: "Sign out", size: .small, accessibilityLabel: row.signOutLabel, action: onSignOut).fixedSize()
            }
        }
        .padding(.leading, indent).padding(.trailing, QsSpacing.s).padding(.vertical, 4)
    }
}

/// Accounts' last line (Android's version Text): "Version 0.1.0 (292)", centered and muted. Tapping it 7 times turns
/// on Developer options: a hidden gesture on purpose, so it isn't announced as a button.
struct VersionLine: View {
    let text: String
    var onTap: () -> Void = {}

    var body: some View {
        Text(text).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, QsSpacing.xs)
            .frame(minHeight: QsSpacing.touchTarget)
            .contentShape(Rectangle())
            .onTapGesture(perform: onTap)
    }
}
