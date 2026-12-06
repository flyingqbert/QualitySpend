package com.qualityspend.app.feature.accounts

import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.rememberAmountPeek
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonCard
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: ViewModel, Plaid launcher, snackbar, dialogs. */
@Composable
fun AccountsRoute(
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenFamily: () -> Unit = {},
    vm: AccountsViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(AccountsAction.PlaidFinished(it)) }

    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(AccountsAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    MessageEffect(state.message, onShown = { vm.onAction(AccountsAction.MessageShown) })
    AccountsScreen(state, vm::onAction, onOpenRules, onOpenCategories, devTools = BuildConfig.DEV_AUTH_ENABLED, onOpenFamily = onOpenFamily)

    if (state.manageAccountsOpen) ManageAccountsSheet(state, vm::onAction)
    state.devReset?.let { DevResetSheet(it, vm::onAction) }
    state.deleteAccount?.let { DeleteAccountSheet(it, vm::onAction) }
    state.accountSettings?.let { AccountSettingsSheet(it, vm::onAction) }

    when (val target = state.confirmSignOut) {
        SignOutTarget.ThisDevice -> QsConfirmDialog(
            title = stringResource(R.string.accounts_sign_out_this_title),
            body = stringResource(R.string.accounts_sign_out_this_body),
            confirmLabel = stringResource(R.string.accounts_sign_out),
            onConfirm = { vm.onAction(AccountsAction.ConfirmSignOut) },
            onDismiss = { vm.onAction(AccountsAction.DismissSignOut) },
        )
        is SignOutTarget.OtherDevice -> QsConfirmDialog(
            title = stringResource(R.string.accounts_sign_out_other_title, target.name),
            body = stringResource(R.string.accounts_sign_out_other_body),
            confirmLabel = stringResource(R.string.accounts_sign_out),
            onConfirm = { vm.onAction(AccountsAction.ConfirmSignOut) },
            onDismiss = { vm.onAction(AccountsAction.DismissSignOut) },
        )
        null -> Unit
    }
}

/** m-accounts. Stateless: previews and Paparazzi render this. */
@Composable
fun AccountsScreen(
    state: AccountsUiState,
    onAction: (AccountsAction) -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    modifier: Modifier = Modifier,
    /** Debug builds (local backend): show "Remove all transactions" at the bottom. */
    devTools: Boolean = false,
    onOpenFamily: () -> Unit = {},
) {
    val ownerName = state.familyOwnerName ?: stringResource(R.string.family_owner_fallback)
    // Hide balances: a peek ends when this screen stops (background, rotation, navigating on).
    val peekMillis = rememberAmountPeek { onAction(AccountsAction.MaskAll) }
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.accounts_title))
        SyncRefreshBox(syncing = state.syncingAll, onSync = { onAction(AccountsAction.SyncAll) }, modifier = Modifier.weight(1f)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val linkingNew = state.preparingLinkFor == LinkTarget.NewAccount
                when {
                    state.loading -> SkeletonCard()
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(AccountsAction.Retry) })
                    state.connections.isEmpty() -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(AccountsAction.Retry) }) }
                        when {
                            state.canManageBanks -> LinkBankCard(onLink = { onAction(AccountsAction.LinkAnother) }, preparing = linkingNew)
                            // A member: the owner links banks for the family.
                            state.isMember -> EmptyState(
                                stringResource(R.string.family_no_bank_title), stringResource(R.string.family_no_bank_body, ownerName), icon = QsIcons.Bank,
                            )
                        }
                    }
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(AccountsAction.Retry) }) }
                        state.connections.forEach { c ->
                            ConnectionCard(
                                model = c,
                                syncing = state.syncingItemId == c.id || state.syncingAll,
                                fixing = state.preparingLinkFor == LinkTarget.Fix(c.id),
                                onSync = { onAction(AccountsAction.SyncNow(c.id)) },
                                onFix = if (state.canManageBanks) ({ onAction(AccountsAction.FixConnection(c.id)) }) else null,
                                ownerName = ownerName,
                            )
                        }
                        val editable = state.canEditAccountSettings
                        AccountsInQualitySpendCard(
                            state,
                            onManage = if (editable) ({ onAction(AccountsAction.OpenManageAccounts) }) else null,
                            onOpenAccount = if (editable) ({ onAction(AccountsAction.OpenAccountSettings(it)) }) else null,
                            onTogglePeek = { onAction(AccountsAction.TogglePeek(AccountsPeek.Row(it), peekMillis)) },
                        )
                        if (state.isMember) InfoNote(stringResource(R.string.family_owner_manages_banks, ownerName), QsIcons.People)
                    }
                }
                if (state.connections.isNotEmpty() && state.canManageBanks) {
                    LinkAnotherAccount(preparing = linkingNew, onClick = { onAction(AccountsAction.LinkAnother) })
                }
                SettingsCard(state, onAction, onOpenRules, onOpenCategories, onOpenFamily)
                DeleteAccountCard(onOpen = { onAction(AccountsAction.OpenDeleteAccount) })
                if (devTools) DevToolsSection(onOpen = { onAction(AccountsAction.OpenDevReset) })
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    model: ConnectionCardModel,
    syncing: Boolean,
    fixing: Boolean,
    onSync: () -> Unit,
    /** Null for a family member: the owner reconnects banks. */
    onFix: (() -> Unit)?,
    ownerName: String = "",
) {
    val c = QsTheme.colors
    val reauth = model.state == ConnectionState.NeedsReauth
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                if (reauth) {
                    IconTile(background = c.warningSoft, border = null) {
                        Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(22.dp))
                    }
                } else {
                    IconTile { Icon(QsIcons.Accounts, contentDescription = null, tint = c.ink, modifier = Modifier.size(22.dp)) }
                }
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(model.title, style = QsTheme.type.bodyStrong, color = c.ink)
                    Text(model.subtitle, style = QsTheme.type.caption, color = c.muted)
                    if (reauth) {
                        ConnectionStatusText(ConnectionState.NeedsReauth, Modifier.padding(top = 2.dp))
                        Text(model.detail, style = QsTheme.type.caption, color = c.muted, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            if (reauth && onFix == null) {
                Text(stringResource(R.string.family_owner_fixes, ownerName), style = QsTheme.type.caption, color = c.ink)
            } else if (reauth && onFix != null) {
                QsPrimaryButton(
                    stringResource(R.string.accounts_fix_connection), onFix, Modifier.fillMaxWidth(), size = QsButtonSize.Medium, loading = fixing,
                    accessibilityLabel = stringResource(R.string.accounts_fix_connection_for, model.title), loadingText = stringResource(R.string.accounts_opening_plaid),
                )
            } else {
                // Large font: stack status and a full-width button instead of squeezing the status line.
                val stacked = isLargeFontScale()
                val status = @Composable { m: Modifier ->
                    Column(
                        m.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ConnectionStatusText(ConnectionState.Connected)
                        Text(if (syncing) stringResource(R.string.accounts_syncing_now) else model.detail, style = QsTheme.type.caption, color = c.muted)
                    }
                }
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        status(Modifier.fillMaxWidth())
                        QsSecondaryButton(
                            stringResource(R.string.accounts_sync_now), onSync, Modifier.fillMaxWidth(), icon = QsIcons.Sync, loading = syncing,
                            accessibilityLabel = model.syncLabel, loadingText = stringResource(R.string.accounts_syncing),
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        status(Modifier.weight(1f))
                        QsSecondaryButton(
                            stringResource(R.string.accounts_sync_now), onSync, Modifier.widthIn(min = 124.dp), size = QsButtonSize.Small, icon = QsIcons.Sync,
                            loading = syncing, accessibilityLabel = model.syncLabel, loadingText = stringResource(R.string.accounts_syncing),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkAnotherAccount(preparing: Boolean, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        QsSecondaryButton(
            stringResource(R.string.accounts_link_another), onClick, Modifier.fillMaxWidth(), icon = QsIcons.Plus, emphasis = true, loading = preparing,
            loadingText = stringResource(R.string.accounts_opening_plaid),
        )
        InfoNote(stringResource(R.string.accounts_link_note), QsIcons.Devices)
    }
}

@Composable
internal fun SettingsCard(
    state: AccountsUiState,
    onAction: (AccountsAction) -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenFamily: () -> Unit,
) {
    val c = QsTheme.colors
    QsListCard {
        // Per device; works in every Accounts state (applies at once, no confirmation).
        QsLabeledSwitch(
            label = stringResource(R.string.accounts_hide_balances),
            checked = state.hideBalances == true,
            onCheckedChange = { onAction(AccountsAction.SetHideBalances(it)) },
            description = stringResource(R.string.accounts_hide_balances_desc),
            enabled = state.hideBalances != null,
            icon = QsIcons.EyeOff,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        )
        QsDivider()
        NavigationRow(stringResource(R.string.accounts_rules), onOpenRules, icon = QsIcons.Rules, trailing = state.rulesCount?.toString())
        QsDivider()
        NavigationRow(stringResource(R.string.accounts_manage_categories), onOpenCategories, icon = QsIcons.Categories, trailing = state.categoriesCount?.toString())
        QsDivider()
        NavigationRow(
            stringResource(R.string.family_row), onOpenFamily, icon = QsIcons.People,
            trailing = state.familyPeople?.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.family_row_people, it, it) },
        )
        QsDivider()
        ExpandableNavigationRow(
            title = stringResource(R.string.accounts_devices),
            expanded = state.devicesExpanded,
            onToggle = { onAction(AccountsAction.ToggleDevices) },
            icon = QsIcons.Devices,
            trailing = state.devices.takeIf { it.isNotEmpty() }?.size?.toString(),
        ) {
            Column(Modifier.padding(start = 48.dp, end = 8.dp, bottom = 8.dp)) {
                state.devices.forEachIndexed { i, d ->
                    // The current device has no button here: "Sign out of this device" is right below.
                    DeviceRow(d, onSignOut = if (d.current) null else ({ onAction(AccountsAction.RequestSignOut(SignOutTarget.OtherDevice(d.id, d.name))) }))
                    if (i < state.devices.lastIndex) QsDivider()
                }
            }
        }
        QsDivider()
        NavigationRow(
            stringResource(R.string.accounts_sign_out_this),
            { onAction(AccountsAction.RequestSignOut(SignOutTarget.ThisDevice)) },
            icon = QsIcons.SignOut,
            showChevron = false,
        )
    }
}

@Composable
private fun DeviceRow(model: DeviceRowModel, onSignOut: (() -> Unit)?) {
    val c = QsTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.Center) {
            Text(model.name, style = QsTheme.type.label, color = c.ink)
            Text(model.subtitle, style = QsTheme.type.caption, color = c.muted)
        }
        if (onSignOut != null) {
            QsSecondaryButton(stringResource(R.string.accounts_sign_out), onSignOut, size = QsButtonSize.Small, accessibilityLabel = stringResource(R.string.accounts_sign_out_device, model.name))
        }
    }
}

/** Preview state from the shared fake data (same values the Paparazzi snapshots use). */
fun previewAccountsState(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    devicesExpanded: Boolean? = null,
): AccountsUiState = accountsUiState(
    connections = Loadable(data.connections),
    devices = Loadable(data.devices),
    rules = Loadable(data.rules),
    categories = Loadable(data.categories),
    hideBalances = false,
    now = data.now,
    local = AccountsUiState(devicesExpandedOverride = devicesExpanded),
)

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AccountsPreview() {
    QualitySpendTheme { AccountsScreen(previewAccountsState(devicesExpanded = true), {}, {}, {}) }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AccountsDarkPreview() {
    QualitySpendTheme(darkTheme = true) { AccountsScreen(previewAccountsState(), {}, {}, {}) }
}
