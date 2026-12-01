package com.qualityspend.app.feature.accounts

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
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val plaid: PlaidLinkController,
    private val clock: AppClock,
) : ViewModel() {

    private val local = MutableStateFlow(AccountsUiState())

    private val sources = combine(connections.connections, session.devices, rules.rules, categories.categories) { conns, devices, ruleList, cats ->
        accountsUiState(conns, devices, ruleList, cats, clock.now())
    }

    val state: StateFlow<AccountsUiState> = combine(sources, local, plaid.state) { base, l, p ->
        // `local` carries only screen-local bits; the mapped lists come from the repositories.
        base.copy(
            syncingAll = l.syncingAll,
            syncingItemId = l.syncingItemId,
            preparingLinkFor = p.preparing,
            pendingPlaidLink = p.pending,
            devicesExpandedOverride = l.devicesExpandedOverride,
            confirmSignOut = l.confirmSignOut,
            // Nothing to manage once every connection is gone.
            manageAccountsOpen = l.manageAccountsOpen && base.connections.isNotEmpty(),
            devReset = l.devReset,
            accountSettingsForm = l.accountSettingsForm,
            accountSettings = l.accountSettingsForm?.let { accountSettingsModel(it, connections.connections.value.value.orEmpty()) },
            message = l.message ?: p.message,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        accountsUiState(
            connections.connections.value, session.devices.value, rules.rules.value, categories.categories.value, clock.now(),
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
    }

    fun onAction(action: AccountsAction) {
        when (action) {
            AccountsAction.Retry -> load()
            AccountsAction.SyncAll -> syncAll()
            is AccountsAction.SyncNow -> syncNow(action.itemId)
            is AccountsAction.FixConnection -> plaid.fix(action.itemId)
            AccountsAction.LinkAnother -> plaid.link()
            AccountsAction.PlaidLaunched -> plaid.launched()
            is AccountsAction.PlaidFinished -> plaid.finished(action.outcome)
            AccountsAction.ToggleDevices -> local.update { it.copy(devicesExpandedOverride = !state.value.devicesExpanded) }
            is AccountsAction.RequestSignOut -> local.update { it.copy(confirmSignOut = action.target) }
            AccountsAction.DismissSignOut -> local.update { it.copy(confirmSignOut = null) }
            AccountsAction.ConfirmSignOut -> confirmSignOut()
            AccountsAction.OpenManageAccounts -> local.update { it.copy(manageAccountsOpen = true) }
            AccountsAction.CloseManageAccounts -> local.update { it.copy(manageAccountsOpen = false) }
            is AccountsAction.SetAccountShown -> setAccountShown(action.accountId, action.shown)
            AccountsAction.OpenDevReset -> local.update { it.copy(devReset = DevResetForm()) }
            AccountsAction.CloseDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = null) }
            is AccountsAction.EditDevReset -> local.update { if (it.devReset?.running == true) it else it.copy(devReset = action.form) }
            AccountsAction.ConfirmDevReset -> devReset()
            is AccountsAction.OpenAccountSettings -> {
                val account = connections.connections.value.value.orEmpty().flatMap { it.accounts }.firstOrNull { it.id == action.accountId } ?: return
                local.update { it.copy(accountSettingsForm = AccountSettingsForm(account.id, account.manualCreditLimit?.toPlainString().orEmpty())) }
            }
            AccountsAction.CloseAccountSettings -> local.update { it.copy(accountSettingsForm = null) }
            is AccountsAction.SetAccountInOverview -> viewModelScope.launch {
                val r = connections.setAccountInOverview(action.accountId, action.inOverview)
                if (r is ApiResult.Err) local.update { it.copy(message = r.error.message) }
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
            local.update { it.copy(accountSettingsForm = form.copy(limitError = "Enter a limit like 5,000")) }
            return
        }
        local.update { it.copy(accountSettingsForm = form.copy(savingLimit = true, limitError = null)) }
        viewModelScope.launch {
            val r = connections.setCreditLimit(form.accountId, limit)
            local.update { l ->
                val f = l.accountSettingsForm?.takeIf { it.accountId == form.accountId }
                when (r) {
                    is ApiResult.Ok -> l.copy(accountSettingsForm = f?.copy(savingLimit = false, limitText = limit?.toPlainString().orEmpty()))
                    is ApiResult.Err -> l.copy(accountSettingsForm = f?.copy(savingLimit = false), message = r.error.message)
                }
            }
        }
    }

    /** Debug builds only (the local backend 404s it anywhere else). */
    private fun devReset() {
        val form = local.value.devReset ?: return
        if (form.running) return
        local.update { it.copy(devReset = form.copy(running = true)) }
        viewModelScope.launch {
            val r = connections.devResetAndResync(form.removeRules, form.removeLabels)
            if (r is ApiResult.Ok && form.removeRules) rules.refresh()
            local.update {
                when (r) {
                    is ApiResult.Err -> it.copy(devReset = form, message = r.error.message)
                    is ApiResult.Ok -> it.copy(
                        devReset = null,
                        message = buildString {
                            append("Removed ${r.value.removed} transactions, synced ${r.value.added}.")
                            if (r.value.failedConnections > 0) append(" ${r.value.failedConnections} bank couldn’t sync.")
                        },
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
        if (account.hidden == !shown) return
        // At least one account has to stay in QualitySpend (the switch is disabled too).
        if (!shown && list.shownAccountCount() <= 1) return
        viewModelScope.launch {
            val r = connections.setAccountHidden(accountId, hidden = !shown)
            if (r is ApiResult.Err) local.update { it.copy(message = r.error.message) }
        }
    }

    private fun confirmSignOut() {
        val target = local.value.confirmSignOut ?: return
        local.update { it.copy(confirmSignOut = null) }
        viewModelScope.launch {
            when (target) {
                SignOutTarget.ThisDevice -> signOut.signOutThisDevice()
                is SignOutTarget.OtherDevice -> {
                    val r = session.signOutDevice(target.id)
                    local.update {
                        it.copy(message = if (r is ApiResult.Err) r.error.message else "${target.name} is signed out.")
                    }
                }
            }
        }
    }

    private fun ApiResult<SyncResult>.syncMessage(): String = when (this) {
        is ApiResult.Ok -> when (val n = value.added) {
            0 -> "Up to date. No new transactions."
            1 -> "1 new transaction."
            else -> "$n new transactions."
        }
        is ApiResult.Err -> when (error) {
            is AppError.NeedsReauth -> "Fix the bank connection to sync again."
            else -> error.readMessage
        }
    }
}
