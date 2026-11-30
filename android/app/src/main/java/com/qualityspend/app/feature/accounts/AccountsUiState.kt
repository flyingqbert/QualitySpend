package com.qualityspend.app.feature.accounts

import androidx.compose.runtime.Immutable
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.deviceSubtitle
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Rule
import kotlin.time.Instant

@Immutable
data class ConnectionCardModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    /** "Baxter Credit Union · via Plaid" */
    val subtitle: String,
    val state: ConnectionState,
    /** Connected: "Last synced 2 min ago · updates arrive automatically". Needs re-auth: what Fix does. */
    val detail: String,
    /** Accessible name of "Sync now": "Sync now: check BCU Visa Signature ••4417 for new transactions". */
    val syncLabel: String,
    /** One "Show in QualitySpend" row per account, even when there's only one. */
    val accounts: List<AccountRowModel> = emptyList(),
)

/** A "Show in QualitySpend" switch row for one account. */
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

@Immutable
data class DeviceRowModel(val id: String, val name: String, val subtitle: String, val current: Boolean)

sealed interface SignOutTarget {
    data object ThisDevice : SignOutTarget
    data class OtherDevice(val id: String, val name: String) : SignOutTarget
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
    /** Creating a link token for a new link (null) or for this item's fix. */
    val preparingLinkFor: LinkTarget? = null,
    val pendingPlaidLink: PendingPlaidLink? = null,
    val rulesCount: Int? = null,
    val categoriesCount: Int? = null,
    val devices: List<DeviceRowModel> = emptyList(),
    /** Explicit expand/collapse; null = automatic (expanded when there are ≤ 3 devices). */
    val devicesExpandedOverride: Boolean? = null,
    val confirmSignOut: SignOutTarget? = null,
    /** Any connection needs re-auth: the Accounts tab shows an attention dot. */
    val needsAttention: Boolean = false,
    /** One-off message for the snackbar; cleared with [AccountsAction.MessageShown]. */
    val message: String? = null,
)

/** Devices list open: the person's choice, else open for the normal household case (≤ 3 devices). */
val AccountsUiState.devicesExpanded: Boolean get() = devicesExpandedOverride ?: (devices.size <= 3)

sealed interface AccountsAction {
    data object SyncAll : AccountsAction
    data class SyncNow(val itemId: String) : AccountsAction
    data class FixConnection(val itemId: String) : AccountsAction
    data object LinkAnother : AccountsAction
    data object PlaidLaunched : AccountsAction
    data class PlaidFinished(val outcome: com.qualityspend.app.core.plaid.PlaidLinkOutcome) : AccountsAction
    data object ToggleDevices : AccountsAction
    data class RequestSignOut(val target: SignOutTarget) : AccountsAction
    data object ConfirmSignOut : AccountsAction
    data object DismissSignOut : AccountsAction
    data object MessageShown : AccountsAction
    /** "Show in QualitySpend" switch. */
    data class SetAccountShown(val accountId: String, val shown: Boolean) : AccountsAction
    data object Retry : AccountsAction
}

/** "Credit card", "Checking": Plaid's subtype (or type), sentence case. */
private fun Account.typeLabel(): String = (subtype ?: type).replaceFirstChar { it.uppercase() }

fun Account.toRowModel(shownCount: Int): AccountRowModel {
    val locked = !hidden && shownCount <= 1
    return AccountRowModel(
        id = id,
        title = displayName,
        typeLabel = typeLabel(),
        shown = !hidden,
        canToggle = !locked,
        accessibilityLabel = "Show $displayName in QualitySpend",
        stateDescription = if (locked) "On. Can't turn off: at least one account must stay in QualitySpend" else null,
    )
}

/** How many accounts across every connection are shown in QualitySpend. */
fun List<Connection>.shownAccountCount(): Int = sumOf { c -> c.accounts.count { !it.hidden } }

/** Pure mapping from repository state to UI models; shared by the ViewModel, previews and snapshot tests. */
fun Connection.toCardModel(now: Instant, shownCount: Int = accounts.count { !it.hidden }): ConnectionCardModel {
    val rows = accounts.map { it.toRowModel(shownCount) }
    val account = accounts.firstOrNull()
    val title = account?.displayName ?: institutionName ?: "Bank account"
    val institution = institutionName ?: "Bank"
    val more = if (accounts.size > 1) " · ${accounts.size} accounts" else ""
    return when (status) {
        ConnectionStatus.Connected -> ConnectionCardModel(
            id = id,
            title = title,
            subtitle = "$institution · via Plaid$more",
            state = ConnectionState.Connected,
            detail = when {
                historyPending -> "Syncing your history. This can take a few minutes."
                lastSyncedAt != null -> "Last synced ${Formatters.ago(lastSyncedAt!!, now)} · updates arrive automatically"
                else -> "Updates arrive automatically"
            },
            syncLabel = "Sync now: check $title for new transactions",
            accounts = rows,
        )
        ConnectionStatus.NeedsReauth -> ConnectionCardModel(
            id = id,
            title = title,
            subtitle = "$institution · via Plaid$more",
            state = ConnectionState.NeedsReauth,
            detail = "Syncing is paused. Fix opens Plaid to sign in again; every device resumes.",
            syncLabel = "Sync now: check $title for new transactions",
            accounts = rows,
        )
    }
}

fun Device.toRowModel(now: Instant) = DeviceRowModel(id, displayName, deviceSubtitle(this, now), current)

/** Builds the screen state from repository values plus the screen's own local state. */
fun accountsUiState(
    connections: Loadable<List<Connection>>,
    devices: Loadable<List<Device>>,
    rules: Loadable<List<Rule>>,
    categories: Loadable<List<Category>>,
    now: Instant,
    local: AccountsUiState = AccountsUiState(),
): AccountsUiState {
    val list = connections.value
    val shownCount = list.orEmpty().shownAccountCount()
    return local.copy(
        // The card that needs action first, then server order (oldest link first).
        connections = list.orEmpty()
            .sortedBy { if (it.status == ConnectionStatus.NeedsReauth) 0 else 1 }
            .map { it.toCardModel(now, shownCount) },
        needsAttention = list.orEmpty().any { it.status == ConnectionStatus.NeedsReauth },
        loading = list == null && connections.error == null,
        error = if (list == null) connections.error?.readMessage else null,
        staleError = if (list != null) connections.error?.readMessage else null,
        rulesCount = rules.value?.size,
        categoriesCount = categories.value?.size,
        // Current device first, then most recently active.
        devices = devices.value.orEmpty()
            .sortedWith(compareByDescending<Device> { it.current }.thenByDescending { it.lastActiveAt })
            .map { it.toRowModel(now) },
    )
}
