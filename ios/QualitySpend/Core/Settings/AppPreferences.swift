import Foundation
@preconcurrency import Shared

/// Per-device preferences in UserDefaults (Android `AppPreferences` on DataStore): the device id, the dev user and
/// server override (Debug only), and the email a sign-in link was sent to.
final class AppPreferences: @unchecked Sendable {
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// A random id made once per install; the server's devices list keys on it.
    var deviceId: String {
        if let id = defaults.string(forKey: Keys.deviceId) { return id }
        let id = UUID().uuidString.lowercased()
        defaults.set(id, forKey: Keys.deviceId)
        return id
    }

    var devUser: String? {
        get { defaults.string(forKey: Keys.devUser) }
        set { defaults.set(newValue, forKey: Keys.devUser) }
    }

    /// Debug only: another server than the build's default (e.g. a Mac's LAN address for a phone).
    var baseUrlOverride: String? {
        get { defaults.string(forKey: Keys.baseUrlOverride) }
        set { defaults.set(newValue, forKey: Keys.baseUrlOverride) }
    }

    var pendingEmail: String? {
        get { defaults.string(forKey: Keys.pendingEmail) }
        set { defaults.set(newValue, forKey: Keys.pendingEmail) }
    }

    /// Whether the connected banks summary is open, per screen ("overview", "accounts"; shared `BanksExpandedStore`).
    func banksExpanded(_ screenId: String) -> Bool {
        (defaults.stringArray(forKey: Keys.banksExpanded) ?? []).contains(screenId)
    }

    func setBanksExpanded(_ screenId: String, _ open: Bool) {
        var set = Set(defaults.stringArray(forKey: Keys.banksExpanded) ?? [])
        if open { set.insert(screenId) } else { set.remove(screenId) }
        defaults.set(set.sorted(), forKey: Keys.banksExpanded)
    }

    /// The Budgets side shown last ("spending", "saving", "bills"); it opens there next time.
    var budgetsView: String {
        get { defaults.string(forKey: Keys.budgetsView) ?? "spending" }
        set { defaults.set(newValue, forKey: Keys.budgetsView) }
    }

    /// Budgets' "Only categories with budgets" switch on the spending bar (default off: every category).
    var budgetsBudgetedOnly: Bool {
        get { defaults.bool(forKey: Keys.budgetsBudgetedOnly) }
        set { defaults.set(newValue, forKey: Keys.budgetsBudgetedOnly) }
    }

    /// The graph on Overview's Spent card (shared `SpendingGraphStore`: same key and ids; nothing stored = running total).
    var spendingGraph: SpendingGraph {
        get { SpendingGraph.companion.of(id: defaults.string(forKey: SpendingGraphStoreCompanion.shared.PREF_KEY)) }
        set { defaults.set(newValue.id, forKey: SpendingGraphStoreCompanion.shared.PREF_KEY) }
    }

    /// Hide balances (shared `HiddenAmounts.PREF_KEY`, default off): bank balances and retirement amounts masked on this device.
    var hideBalances: Bool {
        get { defaults.object(forKey: HiddenAmounts.shared.PREF_KEY) as? Bool ?? HiddenAmounts.shared.PREF_DEFAULT }
        set { defaults.set(newValue, forKey: HiddenAmounts.shared.PREF_KEY) }
    }

    /// The "Accounts in QualitySpend" groups closed on this device (`AccountGroup.key`s; Android `AccountGroupsStore`).
    var collapsedAccountGroups: Set<String> {
        get { Set(defaults.stringArray(forKey: Keys.collapsedAccountGroups) ?? []) }
        set { defaults.set(newValue.sorted(), forKey: Keys.collapsedAccountGroups) }
    }

    /// This install has shown the notification prompt (shared `NotificationPermissionStore.PREF_KEY`, settings.md §2.7).
    /// Written just before the prompt and kept at sign-out. iOS's state machine doesn't need it (the OS says
    /// `.notDetermined`); it's kept so both apps record the same thing.
    var notificationPermissionRequested: Bool {
        get { defaults.bool(forKey: NotificationPermissionStoreCompanion.shared.PREF_KEY) }
        set { defaults.set(newValue, forKey: NotificationPermissionStoreCompanion.shared.PREF_KEY) }
    }

    /// Developer options turned on with 7 taps on Accounts' version line (design/onboarding/plan.md §9). This device
    /// only; kept at sign-out.
    var devOptionsOn: Bool {
        get { defaults.bool(forKey: Keys.devOptionsOn) }
        set { defaults.set(newValue, forKey: Keys.devOptionsOn) }
    }

    private enum Keys {
        static let devOptionsOn = "dev_options_on"
        static let collapsedAccountGroups = "collapsed_account_groups"
        static let budgetsView = "budgets_view"
        static let budgetsBudgetedOnly = "budgets_budgeted_only"
        static let banksExpanded = "banks_expanded"
        static let deviceId = "device_id"
        static let devUser = "dev_user"
        static let baseUrlOverride = "base_url_override"
        static let pendingEmail = "pending_email"
    }
}
