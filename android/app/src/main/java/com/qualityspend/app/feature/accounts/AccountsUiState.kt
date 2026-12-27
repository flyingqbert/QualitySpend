package com.qualityspend.app.feature.accounts

import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.shared.display.shownAccountCount
import com.qualityspend.shared.display.accountGroups
import com.qualityspend.app.feature.common.UiMessage
import androidx.compose.runtime.Immutable
import com.qualityspend.shared.display.RetirementCountsToward
import com.qualityspend.shared.display.BalanceAlertList
import com.qualityspend.shared.model.NotificationSwitch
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
import com.qualityspend.shared.display.AccountsPeek
import com.qualityspend.shared.display.accountsRows
import com.qualityspend.shared.display.shownDeviceGroups

typealias ConnectionCardModel = com.qualityspend.shared.display.ConnectionCardModel
typealias AccountRowModel = com.qualityspend.shared.display.AccountRowModel
typealias AccountRowGroup = com.qualityspend.shared.display.AccountRowGroup
typealias AccountSettingsForm = com.qualityspend.shared.display.AccountSettingsForm
typealias AccountSettingsModel = com.qualityspend.shared.display.AccountSettingsModel

/** The card's connection state for the design system's status text and tile. */
val ConnectionCardModel.state: ConnectionState
    get() = if (needsReauth) ConnectionState.NeedsReauth else ConnectionState.Connected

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
    /** The Delete account confirmation sheet; null = closed. */
    val deleteAccount: DeleteAccountForm? = null,
    /** Screen-local: which account's settings sheet is open and the limit being typed. */
    val accountSettingsForm: AccountSettingsForm? = null,
    /** The open account settings sheet, built from [accountSettingsForm] and the account. */
    val accountSettings: AccountSettingsModel? = null,
    /**
     * The open account's "Counts toward retirement" row and picker (design/retirement-balances §3.5): only for accounts
     * that can count and while Retirement has someone. From `RetirementRepository` (cached for Overview).
     */
    val countsToward: RetirementCountsToward? = null,
    /** Screen-local: the Counts toward retirement picker replaces the account settings sheet. */
    val countsTowardOpen: Boolean = false,
    /** Screen-local: the open account's balance alert level list replaces the sheet's content (balance-alerts §3.2). */
    val alertListOpen: Boolean = false,
    /** The open card's Near-limit level list (with the viewer's "off for you" note); null unless [alertListOpen]. */
    val nearLimitList: BalanceAlertList<Int>? = null,
    /** The open checking or savings account's Low balance level list; null unless [alertListOpen]. */
    val lowBalanceList: BalanceAlertList<Long>? = null,
    /**
     * One-shot from a balance alert's tap (`AccountsRoute.accountId`): scroll this account's row into view and move
     * TalkBack focus to it, then [AccountsAction.AccountRevealed]. Never opens its sheet.
     */
    val revealAccountId: String? = null,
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


/** "4 of 9 accounts active" */
val AccountsUiState.activeAccountsSummary: String
    get() = AccountsDisplay.activeSummary(activeAccountCount, totalAccountCount)

/** TalkBack name of the card's button: "Manage Plaid accounts, 4 of 9 active". */
val AccountsUiState.manageAccountsLabel: String
    get() = AccountsDisplay.manageLabel(activeAccountCount, totalAccountCount)

/** "Signed-in devices" open: the person's choice, else open (grouping keeps the list short). */
val AccountsUiState.devicesExpanded: Boolean get() = devicesExpandedOverride ?: true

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
    /** Tap an account row: its settings sheet. */
    data class OpenAccountSettings(val accountId: String) : AccountsAction
    data object CloseAccountSettings : AccountsAction
    /** "Counts toward retirement": the pick-one sheet (owner only). */
    data object OpenCountsToward : AccountsAction
    data object CloseCountsToward : AccountsAction
    /** A person ([personId]) or "Not counted" (null): saves and goes back to the account settings sheet. */
    data class PickCountsToward(val personId: String?) : AccountsAction
    /** The sheet's Near-limit / Low balance alert row: its level list replaces the sheet's content (owner only). */
    data object OpenBalanceAlert : AccountsAction
    /** Back (button or system) from the level list to the sheet. */
    data object CloseBalanceAlert : AccountsAction
    /** A Near-limit level (percent of the limit) or Off (null): saves optimistically and goes back to the sheet. */
    data class PickNearLimit(val percent: Int?) : AccountsAction
    /** A Low balance level (cents) or Off (null): saves optimistically and goes back to the sheet. */
    data class PickLowBalance(val cents: Long?) : AccountsAction
    /** The level list's "off for you" note: Turn on this person's own switch (the Route also asks for the OS permission once). */
    data class TurnOnBalanceAlerts(val switch: NotificationSwitch) : AccountsAction
    /** The row from [AccountsUiState.revealAccountId] was scrolled to. */
    data object AccountRevealed : AccountsAction
    /** The snackbar's Undo after a pick that moved the account or typed a balance in again. */
    data class Undo(val token: Any) : AccountsAction
    /** Accounts › Settings "Hide balances" switch (this device). */
    data class SetHideBalances(val hide: Boolean) : AccountsAction
    /** A group's Eye: peek for [millis] (accessibility-scaled), or mask it if it's the one showing. */
    data class TogglePeek(val group: AccountsPeek, val millis: Long) : AccountsAction
    /** The screen stopped (background, rotation, navigated away): mask everything. */
    data object MaskAll : AccountsAction
    data class SetAccountInOverview(val accountId: String, val inOverview: Boolean) : AccountsAction
    data class SetPendingReversed(val accountId: String, val reversed: Boolean) : AccountsAction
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
    val r = accountsRows(list.orEmpty(), now, goals, hideBalances, collapsedGroups, peeking)
    val cards = r.connections
    // This device pinned first, the rest grouped by platform; devices idle 60+ days are dropped.
    val deviceDisplay = devices.value?.let { deviceList(it, now, today, zone) }
    return local.copy(
        connections = cards,
        activeAccountCount = r.activeAccountCount,
        totalAccountCount = r.totalAccountCount,
        activeAccounts = r.activeAccounts,
        accountGroups = r.accountGroups,
        hideBalances = hideBalances,
        manageAccountsOpen = local.manageAccountsOpen && cards.isNotEmpty(),
        needsAttention = r.needsAttention,
        loading = list == null && connections.error == null,
        error = if (list == null) connections.error?.readMessage else null,
        staleError = if (list != null) connections.error?.readMessage else null,
        rulesCount = rules.value?.size,
        categoriesCount = categories.value?.size,
        devices = deviceDisplay,
        devicesLoading = devices.value == null && devices.error == null,
        devicesError = devices.error?.readMessage,
        expandedDeviceGroups = shownDeviceGroups(local.expandedDeviceGroups, deviceDisplay),
        plan529AccountIds = r.plan529AccountIds,
    )
}

/**
 * Adds the connected banks summary from [connections] (any order; `banksSummary` sorts them) and this state's role and sync
 * flags: Fix only for [AccountsUiState.canManageBanks]; "syncing…" while any bank or pull to refresh syncs.
 */
fun AccountsUiState.withBanks(connections: List<Connection>?, now: Instant): AccountsUiState = copy(
    banks = AccountsDisplay.banksSummary(
        connections.orEmpty(), canManageBanks, syncing = syncingAll || syncingItemId != null, now = now,
    ),
)
