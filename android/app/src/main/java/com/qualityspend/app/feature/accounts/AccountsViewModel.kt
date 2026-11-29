package com.qualityspend.app.feature.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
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
    private val clock: AppClock,
) : ViewModel() {

    private val local = MutableStateFlow(AccountsUiState())
    /** Which flow the Plaid Link that's open right now belongs to. */
    private var linkInFlight: LinkTarget? = null

    val state: StateFlow<AccountsUiState> = combine(
        connections.connections, session.devices, rules.rules, categories.categories, local,
    ) { conns, devices, ruleList, cats, l ->
        accountsUiState(conns, devices, ruleList, cats, clock.now(), l)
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
            is AccountsAction.FixConnection -> prepareLink(LinkTarget.Fix(action.itemId))
            AccountsAction.LinkAnother -> prepareLink(LinkTarget.NewAccount)
            AccountsAction.PlaidLaunched -> local.update { it.copy(pendingPlaidLink = null) }
            is AccountsAction.PlaidFinished -> onPlaidFinished(action.outcome)
            AccountsAction.ToggleDevices -> local.update { it.copy(devicesExpandedOverride = !state.value.devicesExpanded) }
            is AccountsAction.RequestSignOut -> local.update { it.copy(confirmSignOut = action.target) }
            AccountsAction.DismissSignOut -> local.update { it.copy(confirmSignOut = null) }
            AccountsAction.ConfirmSignOut -> confirmSignOut()
            AccountsAction.MessageShown -> local.update { it.copy(message = null) }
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

    private fun prepareLink(target: LinkTarget) {
        if (local.value.preparingLinkFor != null || linkInFlight != null) return
        local.update { it.copy(preparingLinkFor = target) }
        viewModelScope.launch {
            val fixId = (target as? LinkTarget.Fix)?.itemId
            when (val r = connections.createLinkToken(fixItemId = fixId, androidPackageName = BuildConfig.APPLICATION_ID)) {
                is ApiResult.Ok -> {
                    linkInFlight = target
                    local.update { it.copy(preparingLinkFor = null, pendingPlaidLink = PendingPlaidLink(r.value, fixId)) }
                }
                is ApiResult.Err -> local.update { it.copy(preparingLinkFor = null, message = r.error.message) }
            }
        }
    }

    private fun onPlaidFinished(outcome: PlaidLinkOutcome) {
        val target = linkInFlight
        linkInFlight = null
        when (outcome) {
            is PlaidLinkOutcome.Exited -> outcome.errorMessage?.let { msg -> local.update { it.copy(message = msg) } }
            is PlaidLinkOutcome.Success -> viewModelScope.launch {
                val message = when (target) {
                    is LinkTarget.Fix -> when (val r = connections.reauthComplete(target.itemId)) {
                        is ApiResult.Ok -> "Connection fixed. Syncing resumes on every device."
                        is ApiResult.Err -> r.error.message
                    }
                    else -> when (val r = connections.exchange(outcome.publicToken, outcome.institutionId, outcome.institutionName)) {
                        is ApiResult.Ok -> "Linked ${outcome.institutionName ?: "your bank"}. Transactions appear here and on your other devices within a few minutes."
                        is ApiResult.Err -> r.error.message
                    }
                }
                local.update { it.copy(message = message) }
            }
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

    private fun ApiResult<com.qualityspend.shared.model.SyncResult>.syncMessage(): String = when (this) {
        is ApiResult.Ok -> when (val n = value.added) {
            0 -> "Up to date. No new transactions."
            1 -> "1 new transaction."
            else -> "$n new transactions."
        }
        is ApiResult.Err -> when (error) {
            is AppError.NeedsReauth -> "Fix the connection to sync again."
            else -> error.readMessage
        }
    }
}
