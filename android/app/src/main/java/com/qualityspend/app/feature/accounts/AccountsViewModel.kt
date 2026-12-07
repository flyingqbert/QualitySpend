package com.qualityspend.app.feature.accounts

import com.qualityspend.shared.display.shownAccountCount
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.app.core.auth.DeleteAccount
import com.qualityspend.app.feature.common.syncMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.R
import com.qualityspend.shared.model.Money
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.core.plaid.PlaidLinkController
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.model.FamilyCapabilities
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.app.core.settings.AccountGroupsStore
import com.qualityspend.app.core.settings.HideBalancesStore
import com.qualityspend.app.feature.common.AmountPeekController
import com.qualityspend.shared.model.SavingsGoal
import kotlinx.coroutines.flow.MutableStateFlow
import com.qualityspend.shared.display.BulkSignOut
import com.qualityspend.shared.display.bulkSignOutDone
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.qualityspend.shared.model.SyncResult

/**
 * Accounts & connections: linked banks (Sync now / Fix connection / Link another account via
 * Plaid Link), entry points to Rules and Categories, signed-in devices, sign out.
 *
 * Pattern (copy it): repositories own data as StateFlows; this VM keeps only screen-local state
 * in [local] and `combine`s both into one immutable [AccountsUiState] via the pure
 * [accountsUiState] mapper.
 */
class AccountsViewModel(
    private val connections: ConnectionsRepository,
    private val session: SessionRepository,
    private val rules: RulesRepository,
    private val categories: CategoriesRepository,
    private val signOut: SignOutThisDevice,
    private val deleteAccount: DeleteAccount,
    private val plaid: PlaidLinkController,
    private val clock: AppClock,
    /** Savings goals: each account's "set aside" line and the settings sheet's Free to spend. */
    private val goals: GoalsRepository,
    /** The Family row's count and Delete account's family wording. Owner-only controls gate on `session.me`. */
    private val family: FamilyRepository,
    /** Hide balances (this device): the Settings switch and the masked balance rows. */
    private val prefs: HideBalancesStore,
    /** The account groups closed on this device. */
    private val groupsStore: AccountGroupsStore,
) : ViewModel() {

    private val local = MutableStateFlow(AccountsUiState())

    /** Device groups' "last active today / yesterday" go by this phone's calendar. */
    private val zone: TimeZone = TimeZone.currentSystemDefault()

    /** Hide balances peeks: each balance row and the settings sheet's breakdown; cleared on stop and on a switch flip. */
    private val peek = AmountPeekController<AccountsPeek>(viewModelScope, prefs.hideBalances)

    private class Mapped(val base: AccountsUiState, val goals: List<SavingsGoal>?, val hide: Boolean?, val peeking: AccountsPeek?)

    /** The mapped screen, plus what it was built from (the settings sheet's breakdown uses the same goals and peek). */
    private val sources = combine(
        combine(connections.connections, session.devices, rules.rules, categories.categories, goals.goals) { conns, devices, ruleList, cats, g ->
            { hide: Boolean?, peeking: AccountsPeek?, collapsed: Set<String> ->
                Mapped(
                    accountsUiState(conns, devices, ruleList, cats, clock.now(), goals = g.value, hideBalances = hide, collapsedGroups = collapsed, peeking = peeking, zone = zone, today = clock.today()),
                    g.value, hide, peeking,
                )
            }
        },
        peek.hideBalances,
        peek.peeking,
        groupsStore.collapsedAccountGroups,
    ) { map, hide, peeking, collapsed -> map(hide, peeking, collapsed) }

    val state: StateFlow<AccountsUiState> = combine(sources, local, plaid.state, session.me, family.family) { m, l, p, meL, fam ->
        val base = m.base
        val me = meL.value
        val caps = FamilyCapabilities.of(me)
        val member = me?.role == FamilyRole.Member
        // `local` carries only screen-local bits; the mapped lists come from the repositories.
        base.copy(
            canManageBanks = caps.canManageBanks,
            canEditAccountSettings = caps.canEditAccountSettings,
            isMember = member,
            familyOwnerName = if (member) me?.familyOwnerName ?: fam.value?.owner?.displayName else null,
            familyPeople = fam.value?.let { 1 + it.members.size },
            syncingAll = l.syncingAll,
            syncingItemId = l.syncingItemId,
            preparingLinkFor = p.preparing,
            pendingPlaidLink = p.pending,
            devicesExpandedOverride = l.devicesExpandedOverride,
            expandedDeviceGroups = shownDeviceGroups(l.expandedDeviceGroups, base.devices),
            confirmSignOut = l.confirmSignOut,
            // Nothing to manage once every connection is gone.
            manageAccountsOpen = l.manageAccountsOpen && base.connections.isNotEmpty() && caps.canEditAccountSettings,
            devReset = l.devReset,
            deleteAccount = l.deleteAccount?.copy(
                deletesFamilyData = fam.value?.deleteAccountDeletesFamilyData == true,
                memberOf = if (member) me?.familyOwnerName ?: fam.value?.owner?.displayName.orEmpty() else null,
            ),
            accountSettingsForm = l.accountSettingsForm?.takeIf { caps.canEditAccountSettings },
            accountSettings = l.accountSettingsForm?.takeIf { caps.canEditAccountSettings }?.let { accountSettingsModel(it, connections.connections.value.value.orEmpty(), m.goals, m.hide, m.peeking) },
            message = l.message ?: p.message,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        accountsUiState(
            connections.connections.value, session.devices.value, rules.rules.value, categories.categories.value, clock.now(),
            goals = goals.goals.value.value,
            // Masked until the pref has been read.
            hideBalances = null,
            zone = zone,
            today = clock.today(),
        ),
    )

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch { connections.refresh() }
        viewModelScope.launch { session.refreshDevices() }
        viewModelScope.launch { rules.refresh() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { goals.refresh() }
        viewModelScope.launch { family.refresh() }
        // Owner-only controls stay off until `me` says who this is.
        if (session.me.value.value == null) viewModelScope.launch { session.refreshMe() }
    }

    private val capabilities: FamilyCapabilities get() = FamilyCapabilities.of(session.me.value.value)

    fun onAction(action: AccountsAction) {
        when (action) {
            AccountsAction.Retry -> load()
            AccountsAction.SyncAll -> syncAll()
            is AccountsAction.SetHideBalances -> viewModelScope.launch { prefs.setHideBalances(action.hide) }
            is AccountsAction.TogglePeek -> peek.toggle(action.group, action.millis)
            AccountsAction.MaskAll -> peek.maskAll()
            is AccountsAction.SyncNow -> syncNow(action.itemId)
            is AccountsAction.FixConnection -> if (capabilities.canManageBanks) plaid.fix(action.itemId)
            AccountsAction.LinkAnother -> if (capabilities.canManageBanks) plaid.link()
            AccountsAction.PlaidLaunched -> plaid.launched()
            is AccountsAction.PlaidFinished -> plaid.finished(action.outcome)
            AccountsAction.ToggleDevices -> local.update { it.copy(devicesExpandedOverride = !state.value.devicesExpanded) }
            is AccountsAction.ToggleAccountGroup -> viewModelScope.launch { groupsStore.toggleAccountGroup(action.key) }
            is AccountsAction.ToggleDeviceGroup -> {
                // From what's on screen, so groups that have gone don't linger in the set.
                val open = state.value.expandedDeviceGroups
                local.update { it.copy(expandedDeviceGroups = if (action.platform in open) open - action.platform else open + action.platform) }
            }
            AccountsAction.RetryDevices -> viewModelScope.launch { session.refreshDevices() }
            is AccountsAction.RequestSignOut -> local.update { it.copy(confirmSignOut = action.target) }
            AccountsAction.DismissSignOut -> local.update { it.copy(confirmSignOut = null) }
            AccountsAction.ConfirmSignOut -> confirmSignOut()
            AccountsAction.OpenManageAccounts -> if (capabilities.canEditAccountSettings) local.update { it.copy(manageAccountsOpen = true) }
            AccountsAction.CloseManageAccounts -> local.update { it.copy(manageAccountsOpen = false) }
            is AccountsAction.SetAccountShown -> setAccountShown(action.accountId, action.shown)
            AccountsAction.OpenDeleteAccount -> local.update { it.copy(deleteAccount = DeleteAccountForm()) }
            AccountsAction.CloseDeleteAccount -> local.update { if (it.deleteAccount?.deleting == true) it else it.copy(deleteAccount = null) }
            AccountsAction.ConfirmDeleteAccount -> confirmDeleteAccount()
            AccountsAction.OpenDevReset -> local.update { it.copy(devReset = DevResetForm()) }
            AccountsAction.CloseDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = null) }
            is AccountsAction.EditDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = action.form) }
            AccountsAction.ConfirmDevReset -> devReset()
            is AccountsAction.OpenAccountSettings -> {
                if (!capabilities.canEditAccountSettings) return
                val account = connections.connections.value.value.orEmpty().flatMap { it.accounts }.firstOrNull { it.id == action.accountId } ?: return
                local.update { it.copy(accountSettingsForm = AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty())) }
            }
            AccountsAction.CloseAccountSettings -> {
                local.update { it.copy(accountSettingsForm = null) }
                // A peeked breakdown hides again with its sheet, so reopening the sheet starts masked.
                if (peek.peeking.value is AccountsPeek.Breakdown) peek.maskAll()
            }
            is AccountsAction.SetAccountInOverview -> viewModelScope.launch {
                val r = connections.setAccountInOverview(action.accountId, action.inOverview)
                if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
            }
            is AccountsAction.EditCreditLimit -> local.update { it.copy(accountSettingsForm = it.accountSettingsForm?.copy(limitText = action.text, limitError = null)) }
            AccountsAction.SaveCreditLimit -> saveCreditLimit()
            AccountsAction.ClearCreditLimit -> saveCreditLimit(clear = true)
            AccountsAction.MessageShown -> {
                local.update { it.copy(message = null) }
                plaid.messageShown()
            }
        }
    }

    /** Typed-in credit limit: more than $0, or [clear] to go back to what the bank reports. */
    private fun saveCreditLimit(clear: Boolean = false) {
        val form = local.value.accountSettingsForm ?: return
        if (form.savingLimit) return
        val limit = if (clear) null else Money.parse(form.limitText.trim())?.takeIf { it.cents > 0 }
        if (!clear && limit == null) {
            local.update { it.copy(accountSettingsForm = form.copy(limitError = AccountsDisplay.LIMIT_INVALID)) }
            return
        }
        local.update { it.copy(accountSettingsForm = form.copy(savingLimit = true, limitError = null)) }
        viewModelScope.launch {
            val r = connections.setCreditLimit(form.accountId, limit)
            local.update { l ->
                val f = l.accountSettingsForm?.takeIf { it.accountId == form.accountId }
                when (r) {
                    is ApiResult.Ok -> l.copy(accountSettingsForm = f?.copy(savingLimit = false, limitText = limit?.toPlainString().orEmpty()))
                    is ApiResult.Err -> l.copy(accountSettingsForm = f?.copy(savingLimit = false), message = UiMessage.error(r.error.message))
                }
            }
        }
    }

    /** Debug builds only (the local backend 404s it anywhere else). */
    /** On success this device signs out (SessionController), so only a failure comes back here. */
    private fun confirmDeleteAccount() {
        if (local.value.deleteAccount?.deleting != false) return
        local.update { it.copy(deleteAccount = DeleteAccountForm(deleting = true)) }
        viewModelScope.launch {
            val r = deleteAccount.deleteAccount()
            if (r is ApiResult.Err) {
                local.update { it.copy(deleteAccount = DeleteAccountForm(), message = UiMessage.writeFailed(r.error)) }
            }
        }
    }

    private fun devReset() {
        val form = local.value.devReset ?: return
        if (form.running) return
        local.update { it.copy(devReset = form.copy(running = true)) }
        viewModelScope.launch {
            val r = connections.devResetAndResync(form.removeRules, form.removeLabels)
            if (r is ApiResult.Ok && form.removeRules) rules.refresh()
            local.update {
                when (r) {
                    is ApiResult.Err -> it.copy(devReset = form, message = UiMessage.error(r.error.message))
                    is ApiResult.Ok -> it.copy(
                        devReset = null,
                        message = UiMessage(
                            r.value.run {
                                if (failedConnections > 0) UiText.Plural(R.plurals.accounts_dev_reset_failed, failedConnections, listOf(removed, added, failedConnections))
                                else UiText.res(R.string.accounts_dev_reset_done, removed, added)
                            },
                        ),
                    )
                }
            }
        }
    }

    private fun syncAll() {
        if (local.value.syncingAll) return
        local.update { it.copy(syncingAll = true) }
        viewModelScope.launch {
            val result = connections.syncAll()
            session.refreshDevices()
            local.update { it.copy(syncingAll = false, message = result.syncMessage()) }
        }
    }

    private fun syncNow(itemId: String) {
        if (local.value.syncingItemId != null) return
        local.update { it.copy(syncingItemId = itemId) }
        viewModelScope.launch {
            val result = connections.syncNow(itemId)
            local.update { it.copy(syncingItemId = null, message = result.syncMessage()) }
        }
    }

    /** Optimistic in the repository; a failure rolls the switch back and says why. */
    private fun setAccountShown(accountId: String, shown: Boolean) {
        val list = connections.connections.value.value ?: return
        val account = list.flatMap { it.accounts }.firstOrNull { it.id == accountId } ?: return
        if (account.shown == shown) return
        // At least one account has to stay in QualitySpend (the switch is disabled too).
        if (!shown && list.shownAccountCount() <= 1) return
        viewModelScope.launch {
            val r = connections.setAccountShown(accountId, shown)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.error(r.error.message)) }
        }
    }

    /**
     * A group's "Sign out all N". The repository removes the rows at once, rolls back
     * to the exact list on failure, and on success refreshes. The snackbar counts what the server signed out.
     */
    private suspend fun signOutSeveral(bulk: BulkSignOut) {
        val message = when (val r = session.signOutOtherDevices(bulk.platform)) {
            is ApiResult.Ok -> UiMessage(UiText.Plain(bulkSignOutDone(r.value, bulk.platform)))
            is ApiResult.Err -> UiMessage.error(r.error.message)
        }
        local.update { it.copy(message = message) }
    }

    private fun confirmSignOut() {
        val target = local.value.confirmSignOut ?: return
        local.update { it.copy(confirmSignOut = null) }
        viewModelScope.launch {
            when (target) {
                SignOutTarget.ThisDevice -> signOut.signOutThisDevice()
                is SignOutTarget.OtherDevice -> {
                    // Optimistic in the repository (rolls back on failure; a device already gone counts as done).
                    val r = session.signOutDevice(target.id)
                    local.update {
                        it.copy(message = if (r is ApiResult.Err) UiMessage.error(r.error.message) else UiMessage(UiText.res(R.string.accounts_device_signed_out, target.name)))
                    }
                    // The repository doesn't refresh after one device: replace the cache with the server's list.
                    if (r is ApiResult.Ok) session.refreshDevices()
                }
                is SignOutTarget.Platform -> signOutSeveral(target.bulk)
            }
        }
    }
}
