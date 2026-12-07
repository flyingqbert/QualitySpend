package com.qualityspend.app.feature.accounts

import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.shared.display.shownAccountCount
import com.qualityspend.shared.display.accountGroups
import com.qualityspend.app.feature.common.UiMessage
import androidx.compose.runtime.Immutable
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.AccountBalanceDisplay
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.BankLogoModel
import com.qualityspend.shared.display.connectionDetail
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.setAsideBreakdown
import com.qualityspend.shared.display.setAsideIn
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.display.typeLabel
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.display.BulkSignOut
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.display.DeviceListDisplay
import com.qualityspend.shared.display.deviceList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.group
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import com.qualityspend.shared.display.connectionSourceText
import com.qualityspend.shared.display.connectionTitle
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Rule
import kotlin.time.Instant
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.shared.display.BanksSummary

@Immutable
data class ConnectionCardModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Baxter Credit Union · via Plaid" */
    val subtitle: String,
    /** Group heading in the Manage Plaid accounts sheet: "Baxter Credit Union". */
    val name: String = title,
    val state: ConnectionState,
    /** Connected: "Last synced 2 min ago · updates arrive automatically". Needs re-auth: what Fix does. */
    val detail: String,
    /** Accessible name of "Sync now": "Sync now: check BCU Visa Signature ••4417 for new transactions". */
    val syncLabel: String,
    /** One switch row per account for the Manage Plaid accounts sheet, even when there's only one. */
    val accounts: List<AccountRowModel> = emptyList(),
    /** The bank's logo tile when Connected (re-auth keeps the warning tile); null: the generic bank tile. */
    val logo: BankLogoModel? = null,
)

/** A switch row for one account in the Manage Plaid accounts sheet. */
@Immutable
data class AccountRowModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Credit card" */
    val typeLabel: String,
    val shown: Boolean,
    /** False for the last shown account: at least one has to stay in QualitySpend. */
    val canToggle: Boolean,
    /** TalkBack name: "Show BCU Visa Signature ••4417 in QualitySpend" (the switch adds "on"/"off"). */
    val accessibilityLabel: String,
    /** Replaces "on" for the locked last account, saying why it can't be turned off. */
    val stateDescription: String?,
)

sealed interface SignOutTarget {
    data object ThisDevice : SignOutTarget
    data class OtherDevice(val id: String, val name: String) : SignOutTarget
    /** A group's "Sign out all 4 browsers" (closes its expansion). */
    data class Platform(val bulk: BulkSignOut) : SignOutTarget
}

@Immutable
data class AccountsUiState(
    val connections: List<ConnectionCardModel> = emptyList(),
    /** First load, nothing cached yet. */
    val loading: Boolean = false,
    /** Load failed and there's nothing to show. */
    val error: String? = null,
    /** Load failed but cached data is shown. */
    val staleError: String? = null,
    val syncingAll: Boolean = false,
    val syncingItemId: String? = null,
    /**
     * 2+ banks: the Banks section is one summary (`AccountsDisplay.banksSummary`, see [withBanks]); null = today's
     * one card per bank.
     */
    val banks: BanksSummary? = null,
    /** The summary is open on Accounts (this device, `BanksExpandedStore`). */
    val banksExpanded: Boolean = false,
    /** Creating a link token for a new link (null) or for this item's fix. */
    val preparingLinkFor: LinkTarget? = null,
    val pendingPlaidLink: PendingPlaidLink? = null,
    val rulesCount: Int? = null,
    val categoriesCount: Int? = null,
    /** Signed-in devices, grouped by platform (`deviceList`); null until the first load (or it failed with no cache). */
    val devices: DeviceListDisplay? = null,
    /** First devices load, nothing cached: the expansion shows a skeleton and the header no count. */
    val devicesLoading: Boolean = false,
    /** The last devices load failed (`AppError.readMessage`); shown above the cached list, if any. */
    val devicesError: String? = null,
    /** Explicit expand/collapse of "Signed-in devices"; null = open (the default). */
    val devicesExpandedOverride: Boolean? = null,
    /**
     * Screen-local: the platform groups opened (all start collapsed). Only groups on screen are kept: a group that
     * drops to one device (a plain row) or disappears leaves the set; one that shrinks 3 → 2 stays open.
     */
    val expandedDeviceGroups: Set<DevicePlatform> = emptySet(),
    val confirmSignOut: SignOutTarget? = null,
    /** Any connection needs re-auth: the Accounts tab shows an attention dot. */
    val needsAttention: Boolean = false,
    /** One-off message for the snackbar; cleared with [AccountsAction.MessageShown]. */
    val message: UiMessage? = null,
    /** "Accounts in QualitySpend" card: accounts shown in QualitySpend, across every connection. */
    val activeAccountCount: Int = 0,
    val totalAccountCount: Int = 0,
    /** Shown accounts with their balances, in card order; each row is its own Hide balances peek group. */
    val activeAccounts: List<Hideable<AccountBalanceDisplay>> = emptyList(),
    /**
     * [activeAccounts] by type (cards and loans, checking and savings, 529 plans, other), each opened or closed in
     * place; null when they're all one type (the rows show without headings).
     */
    val accountGroups: List<AccountRowGroup>? = null,
    /** Hide balances (this device): null until the pref is read (amounts masked), then the switch's value. */
    val hideBalances: Boolean? = false,
    /** The Manage Plaid accounts bottom sheet is open. */
    val manageAccountsOpen: Boolean = false,
    /** Debug builds: the "Remove all transactions" sheet; null = closed. */
    val devReset: DevResetForm? = null,
    /** The Delete account confirmation sheet; null = closed. */
    val deleteAccount: DeleteAccountForm? = null,
    /** Screen-local: which account's settings sheet is open and the limit being typed. */
    val accountSettingsForm: AccountSettingsForm? = null,
    /** The open account settings sheet, built from [accountSettingsForm] and the account. */
    val accountSettings: AccountSettingsModel? = null,
    /** Family capabilities (`FamilyCapabilities.of(me)`; all off while `me` loads): Link, Fix connection. */
    val canManageBanks: Boolean = true,
    /** Manage Plaid accounts (show/hide) and each account's settings sheet. */
    val canEditAccountSettings: Boolean = true,
    /** A member of someone's family: the owner-only parts say who does them. */
    val isMember: Boolean = false,
    /** The family owner's name for a member ("Matt"); null when unknown. */
    val familyOwnerName: String? = null,
    /** People in the family, owner included (the Family row's count); null until loaded. */
    val familyPeople: Int? = null,
    /** Shown accounts in the 529 group: a member can open these rows (read-only projection), and only these. */
    val plan529AccountIds: Set<String> = emptySet(),
)

/** What's typed in the account settings sheet, and the 529 projection's screen-local bits. */
@Immutable
data class AccountSettingsForm(
    val accountId: String,
    val limitText: String,
    val limitError: String? = null,
    val savingLimit: Boolean = false,
    /** A family member's view of a 529 account: the projection only, nothing to change. */
    val readOnly: Boolean = false,
    /** "Added each month" as typed; null = showing the saved amount. */
    val contributionText: String? = null,
    /** The field's error: a bad amount on Done / blur, or a failed save's `AppError.message` (until edited). */
    val contributionError: String? = null,
    /** The Growth slider while it's being dragged (basis points); the chart follows it, it saves on release. */
    val growthDragBp: Int? = null,
    /** The draw start month grid replaces the sheet. */
    val drawStartOpen: Boolean = false,
    /** The projection's "Table" is open. */
    val showPlanTable: Boolean = false,
)

/** One account's settings sheet (tap a row in "Accounts in QualitySpend"). */
@Immutable
data class AccountSettingsModel(
    val accountId: String,
    /** "Cash Rewards Visa Signature ••8072" */
    val title: String,
    /** "Credit card" */
    val typeLabel: String,
    /** Only shown accounts have rows to tap, but a hide elsewhere can land while the sheet is open. */
    val shown: Boolean,
    val inOverview: Boolean,
    /** Cards and credit lines: show the credit limit field. */
    val canSetLimit: Boolean,
    /** What the bank reports ("$5,000.00"), or null when it doesn't. */
    val bankLimit: String?,
    /** The saved typed-in limit as plain text ("5000.00"), or null. */
    val savedLimit: String?,
    val form: AccountSettingsForm,
    /**
     * Money set aside in savings goals here: Balance, each goal, Free to spend (one peek group). Null when nothing is
     * set aside. The credit limit field and its helper are an editor: always real.
     */
    val breakdown: Hideable<SetAsideBreakdown>? = null,
    /** A family member's 529 sheet: no switches, no limit, the projection read-only. */
    val readOnly: Boolean = false,
    /** 529 accounts (`Account.group == Plans529`): the Projection section; null for every other account. */
    val plan529: Plan529SectionModel? = null,
) {
    /** Save is offered only when the field differs from what's saved. */
    val limitChanged: Boolean get() = form.limitText.trim() != savedLimit.orEmpty()
}

/** Hide balances peek groups on Accounts: one per balance row, and the settings sheet's breakdown. */
sealed interface AccountsPeek {
    data class Row(val accountId: String) : AccountsPeek
    data class Breakdown(val accountId: String) : AccountsPeek
    /** A 529 sheet's projection: the chart, its summary and table (and a member's monthly amount) share one Eye. */
    data class Projection(val accountId: String) : AccountsPeek
}

fun accountSettingsModel(
    form: AccountSettingsForm,
    connections: List<Connection>,
    goals: List<SavingsGoal>? = null,
    /** Hide balances: null = not read yet (masked). */
    hideBalances: Boolean?,
    peeking: AccountsPeek? = null,
    /** This month on the device (`AppClock`): the projection starts here. */
    today: YearMonth,
    /** The owner (`canEditAccountSettings`); a member only ever gets a 529 account, read-only. */
    editable: Boolean = true,
    /** The family owner's name, for a member's "Only Matt can change this plan." */
    ownerName: String? = null,
): AccountSettingsModel? {
    val account = connections.flatMap { it.accounts }.firstOrNull { it.id == form.accountId } ?: return null
    val plan = plan529Section(account, form, today, editable, ownerName, hideBalances, peeking)
    if (!editable && plan == null) return null
    return AccountSettingsModel(
        accountId = account.id,
        title = account.displayName,
        typeLabel = account.typeLabel,
        shown = account.shown,
        inOverview = account.inOverview,
        canSetLimit = account.canSetCreditLimit,
        bankLimit = account.creditLimit?.format(),
        savedLimit = account.manualCreditLimit?.toPlainString(),
        form = form,
        // Never missing while the row says "set aside": without goals, one line with the server's total.
        breakdown = Hideable.of(hideBalances, peeking == AccountsPeek.Breakdown(account.id)) { account.setAsideBreakdown(goals, it) }
            .let { h -> h.value?.let { Hideable(it, h.hidden, h.peekable) } },
        readOnly = !editable,
        plan529 = plan,
    )
}

/** Debug-only reset sheet: what else to remove, and whether the reset is running. */
@Immutable
/** Delete account sheet: [deleting] while the server removes everything (then this device signs out). */
data class DeleteAccountForm(
    val deleting: Boolean = false,
    /** An owner with members: the family's data goes too (`Family.deleteAccountDeletesFamilyData`). */
    val deletesFamilyData: Boolean = false,
    /** A member: only their sign-in goes; the family's data stays with this owner ("Matt", or "" if unknown). */
    val memberOf: String? = null,
)

data class DevResetForm(val removeRules: Boolean = false, val removeLabels: Boolean = false, val running: Boolean = false)

/** "4 of 9 accounts active" */
val AccountsUiState.activeAccountsSummary: String
    get() = AccountsDisplay.activeSummary(activeAccountCount, totalAccountCount)

/** TalkBack name of the card's button: "Manage Plaid accounts, 4 of 9 active". */
val AccountsUiState.manageAccountsLabel: String
    get() = AccountsDisplay.manageLabel(activeAccountCount, totalAccountCount)

/** "Signed-in devices" open: the person's choice, else open (grouping keeps the list short). */
val AccountsUiState.devicesExpanded: Boolean get() = devicesExpandedOverride ?: true

/** [expanded] limited to the groups [devices] shows (a group gone, or down to one plain row, drops out). */
fun shownDeviceGroups(expanded: Set<DevicePlatform>, devices: DeviceListDisplay?): Set<DevicePlatform> {
    if (expanded.isEmpty() || devices == null) return emptySet()
    return devices.entries.filterIsInstance<DeviceEntry.Group>().map { it.platform }.filterTo(mutableSetOf()) { it in expanded }
}

sealed interface AccountsAction {
    data object SyncAll : AccountsAction
    data class SyncNow(val itemId: String) : AccountsAction
    data class FixConnection(val itemId: String) : AccountsAction
    data object LinkAnother : AccountsAction
    data object PlaidLaunched : AccountsAction
    data class PlaidFinished(val outcome: PlaidLinkOutcome) : AccountsAction
    data object ToggleDevices : AccountsAction
    /** A platform group's header: open or close it. */
    data class ToggleDeviceGroup(val platform: DevicePlatform) : AccountsAction
    /** Open or close one "Accounts in QualitySpend" group (remembered on this device). */
    data class ToggleAccountGroup(val key: String) : AccountsAction
    /** The devices error banner's Retry. */
    data object RetryDevices : AccountsAction
    data class RequestSignOut(val target: SignOutTarget) : AccountsAction
    data object ConfirmSignOut : AccountsAction
    data object DismissSignOut : AccountsAction
    data object MessageShown : AccountsAction
    /** Opens the Manage Plaid accounts sheet. */
    data object OpenManageAccounts : AccountsAction
    /** Done, close or swipe-down on the sheet. */
    data object CloseManageAccounts : AccountsAction
    /** An account's switch in the Manage Plaid accounts sheet. */
    data class SetAccountShown(val accountId: String, val shown: Boolean) : AccountsAction
    data object Retry : AccountsAction
    /** Delete account and its confirmation sheet. */
    data object OpenDeleteAccount : AccountsAction
    data object CloseDeleteAccount : AccountsAction
    data object ConfirmDeleteAccount : AccountsAction
    /** Debug builds: "Remove all transactions" and its sheet. */
    data object OpenDevReset : AccountsAction
    data object CloseDevReset : AccountsAction
    data class EditDevReset(val form: DevResetForm) : AccountsAction
    data object ConfirmDevReset : AccountsAction
    /** Tap an account row: its settings sheet. */
    data class OpenAccountSettings(val accountId: String) : AccountsAction
    data object CloseAccountSettings : AccountsAction
    /** Accounts › Settings "Hide balances" switch (this device). */
    data class SetHideBalances(val hide: Boolean) : AccountsAction
    /** A group's Eye: peek for [millis] (accessibility-scaled), or mask it if it's the one showing. */
    data class TogglePeek(val group: AccountsPeek, val millis: Long) : AccountsAction
    /** The screen stopped (background, rotation, navigated away): mask everything. */
    data object MaskAll : AccountsAction
    data class SetAccountInOverview(val accountId: String, val inOverview: Boolean) : AccountsAction
    data class EditCreditLimit(val text: String) : AccountsAction
    data object SaveCreditLimit : AccountsAction
    data object ClearCreditLimit : AccountsAction
    // ---- 529 projection (owner only, except the table) ----
    /** "Draws start" row, "Pick when draws start" or "Pick a new start": the month grid replaces the sheet. */
    data object OpenDrawStart : AccountsAction
    /** Back from the month grid without picking. */
    data object CloseDrawStart : AccountsAction
    /** Tap a month: saves (first setup saves the default plan with it) and goes back to the sheet. */
    data class PickDrawStart(val month: YearMonth) : AccountsAction
    /** Years of draws − / +: each tap saves. */
    data class StepDrawYears(val delta: Int) : AccountsAction
    /** The Growth slider moving (the chart follows); [ReleaseGrowth] saves. */
    data class DragGrowth(val bp: Int) : AccountsAction
    data object ReleaseGrowth : AccountsAction
    data class EditContribution(val text: String) : AccountsAction
    /** Keyboard Done or the field losing focus: saves a valid, changed amount. */
    data object CommitContribution : AccountsAction
    data object TogglePlanTable : AccountsAction
    /** The connected banks summary's header: open or close it (remembered on this device). */
    data object ToggleBanks : AccountsAction
}

fun Account.toRowModel(shownCount: Int): AccountRowModel {
    val locked = shown && shownCount <= 1
    return AccountRowModel(
        id = id,
        title = displayName,
        typeLabel = typeLabel,
        shown = shown,
        canToggle = !locked,
        accessibilityLabel = AccountsDisplay.showLabel(displayName),
        stateDescription = if (locked) AccountsDisplay.LAST_ACCOUNT_LOCKED else null,
    )
}

/** Pure mapping from repository state to UI models; shared by the ViewModel, previews and snapshot tests. */
fun Connection.toCardModel(now: Instant, shownCount: Int = accounts.count { it.shown }): ConnectionCardModel {
    val rows = accounts.map { it.toRowModel(shownCount) }
    // The card is the connection (one bank login): see connectionTitle / connectionSourceText.
    val institution = institutionName ?: "Bank"
    val title = connectionTitle(this)
    return when (status) {
        ConnectionStatus.Connected -> ConnectionCardModel(
            id = id,
            title = title,
            subtitle = connectionSourceText(this),
            name = institution,
            state = ConnectionState.Connected,
            detail = connectionDetail(this, now),
            syncLabel = AccountsDisplay.syncLabel(title),
            accounts = rows,
            logo = AccountsDisplay.bankLogo(this),
        )
        ConnectionStatus.NeedsReauth -> ConnectionCardModel(
            id = id,
            title = title,
            subtitle = connectionSourceText(this),
            name = institution,
            state = ConnectionState.NeedsReauth,
            detail = connectionDetail(this, now),
            syncLabel = AccountsDisplay.syncLabel(title),
            accounts = rows,
        )
    }
}

/** Builds the screen state from repository values plus the screen's own local state. */
fun accountsUiState(
    connections: Loadable<List<Connection>>,
    devices: Loadable<List<Device>>,
    rules: Loadable<List<Rule>>,
    categories: Loadable<List<Category>>,
    now: Instant,
    local: AccountsUiState = AccountsUiState(),
    /** Savings goals, for each account's "set aside" line; null = not loaded (the server's numbers are used). */
    goals: List<SavingsGoal>? = null,
    /** Hide balances: null = not read yet (every row masked; real text is never built). */
    hideBalances: Boolean?,
    /** The account groups closed on this device (`AccountGroup.key`s). */
    collapsedGroups: Set<String> = emptySet(),
    /** The row showing its real balance for a few seconds; ignored unless [hideBalances] is true. */
    peeking: AccountsPeek? = null,
    /** The device's time zone and today in it: a device group's "last active today / yesterday". */
    zone: TimeZone = TimeZone.UTC,
    today: LocalDate = now.toLocalDateTime(zone).date,
): AccountsUiState {
    val list = connections.value
    val shownCount = list.orEmpty().shownAccountCount()
    // The card that needs action first, then server order (oldest link first).
    val sorted = AccountsDisplay.sortConnections(list.orEmpty())
    val cards = sorted.map { it.toCardModel(now, shownCount) }
    val rows = cards.flatMap { it.accounts }
    val active = sorted.flatMap { it.accounts }.filter { it.shown }.map { a ->
        a to Hideable.of(hideBalances, peeking == AccountsPeek.Row(a.id)) { a.balanceDisplay(a.setAsideIn(goals), it) }
    }
    // This device pinned first, the rest grouped by platform; devices idle 60+ days are dropped.
    val deviceDisplay = devices.value?.let { deviceList(it, now, today, zone) }
    return local.copy(
        connections = cards,
        activeAccountCount = shownCount,
        totalAccountCount = rows.size,
        activeAccounts = active.map { it.second },
        accountGroups = accountGroups(active) { it.first }?.map { g ->
            AccountRowGroup(g.group.key, g.group.title, g.countText, expanded = g.group.key !in collapsedGroups, rows = g.items.map { it.second })
        },
        hideBalances = hideBalances,
        manageAccountsOpen = local.manageAccountsOpen && cards.isNotEmpty(),
        needsAttention = list.orEmpty().any { it.status == ConnectionStatus.NeedsReauth },
        loading = list == null && connections.error == null,
        error = if (list == null) connections.error?.readMessage else null,
        staleError = if (list != null) connections.error?.readMessage else null,
        rulesCount = rules.value?.size,
        categoriesCount = categories.value?.size,
        devices = deviceDisplay,
        devicesLoading = devices.value == null && devices.error == null,
        devicesError = devices.error?.readMessage,
        expandedDeviceGroups = shownDeviceGroups(local.expandedDeviceGroups, deviceDisplay),
        plan529AccountIds = active.map { it.first }.filter { it.group == AccountGroup.Plans529 }.mapTo(mutableSetOf()) { it.id },
    )
}

/** One "Accounts in QualitySpend" group: heading, count ("2 accounts"), open or closed, and its rows. */
@Immutable
data class AccountRowGroup(
    val key: String,
    val title: String,
    val countText: String,
    val expanded: Boolean,
    val rows: List<Hideable<AccountBalanceDisplay>>,
)

/**
 * Adds the connected banks summary from [connections] (any order; `banksSummary` sorts them) and this state's role and sync
 * flags: Fix only for [AccountsUiState.canManageBanks]; "syncing…" while any bank or pull to refresh syncs.
 */
fun AccountsUiState.withBanks(connections: List<Connection>?, now: Instant): AccountsUiState = copy(
    banks = AccountsDisplay.banksSummary(
        connections.orEmpty(), canManageBanks, syncing = syncingAll || syncingItemId != null, now = now,
    ),
)
