package com.qualityspend.app.feature.accounts

import com.qualityspend.app.navigation.LocalSnackbarHostState

import androidx.compose.material3.SnackbarHostState

import androidx.compose.runtime.CompositionLocalProvider

import androidx.compose.runtime.remember

import com.qualityspend.shared.display.AccountsPeek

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
import androidx.compose.ui.text.style.TextAlign
import com.qualityspend.shared.display.AccountsDisplay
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
import com.qualityspend.app.ui.designsystem.components.BankLogoTile
import com.qualityspend.app.ui.designsystem.components.BankTileSize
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
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.shared.display.DeviceEntry
import com.qualityspend.shared.display.DeviceRowDisplay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.koin.compose.viewmodel.koinViewModel
import com.qualityspend.app.feature.common.BanksStatusLine
import com.qualityspend.app.feature.common.OwnerFixesNote
import com.qualityspend.app.feature.common.SyncRow
import com.qualityspend.shared.display.BanksSummary
import com.qualityspend.shared.display.BanksTone
import com.qualityspend.shared.display.NotificationSettingsDisplay
import com.qualityspend.app.feature.notifications.NotificationsAction
import com.qualityspend.app.feature.notifications.NotificationsHost
import com.qualityspend.app.feature.notifications.NotificationsViewModel
import com.qualityspend.app.feature.devoptions.DevOptionsAction
import com.qualityspend.app.feature.devoptions.DevOptionsViewModel
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.openScreenLockSettings
import com.qualityspend.app.core.welcome.WelcomeRequests
import com.qualityspend.shared.display.AppLockMethod
import com.qualityspend.shared.display.AppLockText
import androidx.compose.ui.platform.LocalContext
import com.qualityspend.shared.display.DevOptionsUnlock
import android.os.SystemClock
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.koin.compose.koinInject

/** Stateful entry point: ViewModel, Plaid launcher, snackbar, dialogs. */
@Composable
fun AccountsRoute(
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenFamily: () -> Unit = {},
    onOpenDevOptions: () -> Unit = {},
    vm: AccountsViewModel = koinViewModel(),
    notifications: NotificationsViewModel = koinViewModel(),
    devOptions: DevOptionsViewModel = koinViewModel(),
    welcome: WelcomeRequests = koinInject(),
    lock: AppLockController = koinInject(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val notificationsState by notifications.state.collectAsStateWithLifecycle()
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(AccountsAction.PlaidFinished(it)) }

    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(AccountsAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    // With an account's settings open, messages about it (and its Undo) show over the sheet.
    val sheetSnackbar = remember { SnackbarHostState() }
    val host = if (state.accountSettings != null) sheetSnackbar else LocalSnackbarHostState.current
    CompositionLocalProvider(LocalSnackbarHostState provides host) {
        MessageEffect(state.message, onShown = { vm.onAction(AccountsAction.MessageShown) }, onUndo = { vm.onAction(AccountsAction.Undo(it)) })
    }
    // Developer options: always on debug builds; on the production app after 7 taps on the version line (this device).
    val devState by devOptions.state.collectAsStateWithLifecycle()
    val debugBuild = BuildConfig.DEV_AUTH_ENABLED
    MessageEffect(devState.message, onShown = { devOptions.onAction(DevOptionsAction.MessageShown) })
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { devOptions.onAction(DevOptionsAction.ResetTaps) }
    val lockState by lock.state.collectAsStateWithLifecycle()
    val needsScreenLock by lock.needsScreenLock.collectAsStateWithLifecycle()
    AccountsScreen(
        state, vm::onAction, onOpenRules, onOpenCategories, onOpenFamily = onOpenFamily,
        versionText = AccountsDisplay.versionText(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()),
        appLock = lockState.on,
        onSetAppLock = lock::setOn,
        notificationsTrailing = notificationsState.entryTrailing,
        onOpenNotifications = { notifications.onAction(NotificationsAction.Open) },
        onOpenGettingStarted = welcome::replay,
        devOptions = DevOptionsUnlock.visible(debugBuild, devState.optedIn),
        onOpenDevOptions = onOpenDevOptions,
        onVersionTap = if (debugBuild) null else ({ devOptions.onAction(DevOptionsAction.VersionTapped(SystemClock.uptimeMillis())) }),
    )
    NotificationsHost(notifications)

    if (state.manageAccountsOpen) ManageAccountsSheet(state, vm::onAction)
    state.deleteAccount?.let { DeleteAccountSheet(it, vm::onAction) }
    // The alert's off-for-you Turn on saves the person's own switch here and asks for the OS permission once (Notifications' VM).
    val onSheetAction: (AccountsAction) -> Unit = { a ->
        if (a is AccountsAction.TurnOnBalanceAlerts) notifications.onAction(NotificationsAction.SwitchTurnedOnElsewhere)
        vm.onAction(a)
    }
    state.accountSettings?.let {
        AccountSettingsSheet(
            it, onSheetAction, countsToward = state.countsToward, countsTowardOpen = state.countsTowardOpen, snackbar = sheetSnackbar,
        )
    }

    state.confirmSignOut?.let { SignOutConfirmDialog(it, vm::onAction) }
    val context = LocalContext.current
    if (needsScreenLock) {
        NeedsScreenLockDialog(
            onOpenSettings = {
                lock.needsScreenLockDismissed()
                openScreenLockSettings(context)
            },
            onDismiss = lock::needsScreenLockDismissed,
        )
    }
}

/** App lock's switch was tapped on a phone without a screen lock. [inline]: as in [SignOutConfirmDialog]. */
@Composable
internal fun NeedsScreenLockDialog(onOpenSettings: () -> Unit, onDismiss: () -> Unit, inline: Boolean = false) = QsConfirmDialog(
    title = AppLockText.needsTitle(AppLockMethod.Android),
    body = AppLockText.needsBody(AppLockMethod.Android),
    confirmLabel = AppLockText.OPEN_SETTINGS,
    onConfirm = onOpenSettings,
    onDismiss = onDismiss,
    dismissLabel = AppLockText.CANCEL,
    inline = inline,
)

/** Every sign-out asks first. [inline]: drawn in place (Paparazzi) instead of as a dialog window. */
@Composable
internal fun SignOutConfirmDialog(target: SignOutTarget, onAction: (AccountsAction) -> Unit, inline: Boolean = false) {
    val (title, body) = when (target) {
        SignOutTarget.ThisDevice -> stringResource(R.string.accounts_sign_out_this_title) to stringResource(R.string.accounts_sign_out_this_body)
        is SignOutTarget.OtherDevice -> stringResource(R.string.accounts_sign_out_other_title, target.name) to stringResource(R.string.accounts_sign_out_other_body)
        is SignOutTarget.Platform -> target.bulk.confirmTitle to stringResource(R.string.accounts_sign_out_group_body)
    }
    QsConfirmDialog(
        title = title,
        body = body,
        confirmLabel = stringResource(R.string.accounts_sign_out),
        onConfirm = { onAction(AccountsAction.ConfirmSignOut) },
        onDismiss = { onAction(AccountsAction.DismissSignOut) },
        inline = inline,
    )
}

/** m-accounts. Stateless: previews and Paparazzi render this. */
@Composable
fun AccountsScreen(
    state: AccountsUiState,
    onAction: (AccountsAction) -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFamily: () -> Unit = {},
    /** "Version 0.1.0 (292)", the screen's last line; null leaves it out. */
    versionText: String? = null,
    /** App lock on this phone; null until read. */
    appLock: Boolean? = false,
    onSetAppLock: (Boolean) -> Unit = {},
    /** The Notifications row's trailing: "Off" when this phone can't show any of them, else null. */
    notificationsTrailing: String? = null,
    onOpenNotifications: () -> Unit = {},
    /** Replays Getting started over this screen. */
    onOpenGettingStarted: () -> Unit = {},
    /** The Developer options row, last in the settings card (debug builds, or opted in on this device). */
    devOptions: Boolean = false,
    onOpenDevOptions: () -> Unit = {},
    /** A tap on the version line (production builds count 7 to turn Developer options on); null: not counted. */
    onVersionTap: (() -> Unit)? = null,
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
                        val banks = state.banks
                        if (banks != null) {
                            BanksCard(state, banks, onAction, ownerName)
                        } else {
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
                        }
                        val editable = state.canEditAccountSettings
                        AccountsInQualitySpendSection(
                            state,
                            onManage = if (editable) ({ onAction(AccountsAction.OpenManageAccounts) }) else null,
                            // The section's title floats on the ground: 24dp above and below it, 12dp inside.
                            modifier = Modifier.padding(top = 12.dp),
                            // A member opens 529 rows only, to read their projection.
                            onOpenAccount = if (editable || state.plan529AccountIds.isNotEmpty()) ({ onAction(AccountsAction.OpenAccountSettings(it)) }) else null,
                            canOpen = { editable || it in state.plan529AccountIds },
                            onTogglePeek = { onAction(AccountsAction.TogglePeek(AccountsPeek.Row(it), peekMillis)) },
                            onToggleGroup = { onAction(AccountsAction.ToggleAccountGroup(it)) },
                            revealAccountId = state.revealAccountId,
                            onRevealed = { onAction(AccountsAction.AccountRevealed) },
                        )
                        if (state.isMember) InfoNote(stringResource(R.string.family_owner_manages_banks, ownerName), QsIcons.People)
                    }
                }
                val showsLinkAnother = state.connections.isNotEmpty() && state.canManageBanks
                if (showsLinkAnother) {
                    LinkAnotherAccount(preparing = linkingNew, onClick = { onAction(AccountsAction.LinkAnother) }, modifier = Modifier.padding(top = 12.dp))
                }
                SettingsCard(
                    state, onAction, onOpenRules, onOpenCategories, onOpenFamily, notificationsTrailing, onOpenNotifications,
                    onOpenGettingStarted = onOpenGettingStarted, onOpenDevOptions = onOpenDevOptions.takeIf { devOptions },
                    appLock = appLock, onSetAppLock = onSetAppLock,
                    // Right after the account section (a member has no Link button between them): the section's 24dp.
                    modifier = if (state.connections.isNotEmpty() && !showsLinkAnother) Modifier.padding(top = 12.dp) else Modifier,
                )
                DeleteAccountCard(onOpen = { onAction(AccountsAction.OpenDeleteAccount) })
                versionText?.let {
                    Text(
                        it,
                        // A hidden gesture on purpose: not announced as a button (design/onboarding/plan.md §9).
                        Modifier.fillMaxWidth().padding(top = 4.dp)
                            .then(if (onVersionTap != null) Modifier.pointerInput(onVersionTap) { detectTapGestures { onVersionTap() } } else Modifier),
                        style = QsTheme.type.caption,
                        color = QsTheme.colors.muted,
                        textAlign = TextAlign.Center,
                    )
                }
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
    QsCard { ConnectionCardContent(model, syncing, fixing, onSync, onFix, ownerName) }
}

/**
 * Banks with 2+ connections: one card. Its header (the shared [BanksSummary]: bank tile, "3 banks connected", status
 * line) opens in place to every bank's [ConnectionCardContent]; collapsed, the banks needing re-auth stay pinned under
 * it, each with its own Fix (a member: none, and the owner-fixes note once). While any bank is Connected, "Sync all
 * banks" sits under the header, collapsed or expanded; each bank keeps its own Sync now.
 */
@Composable
private fun BanksCard(state: AccountsUiState, banks: BanksSummary, onAction: (AccountsAction) -> Unit, ownerName: String) {
    val c = QsTheme.colors
    QsListCard {
        ExpandableNavigationRow(
            title = banks.title,
            expanded = state.banksExpanded,
            onToggle = { onAction(AccountsAction.ToggleBanks) },
            leading = {
                if (banks.tone == BanksTone.Attention) {
                    IconTile(background = c.warningSoft, border = null) {
                        Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(22.dp))
                    }
                } else {
                    IconTile { Icon(QsIcons.Accounts, contentDescription = null, tint = c.ink, modifier = Modifier.size(22.dp)) }
                }
            },
            supporting = { BanksStatusLine(banks, compact = false, modifier = Modifier.padding(top = 2.dp)) },
            accessibilityLabel = banks.accessibilityLabel,
            liveRegion = true,
            below = if (banks.showSyncAll) ({
                QsDivider()
                Column(Modifier.padding(16.dp)) {
                    QsSecondaryButton(
                        stringResource(R.string.accounts_sync_all), { onAction(AccountsAction.SyncAll) }, Modifier.fillMaxWidth(),
                        icon = QsIcons.Sync, loading = state.syncingAll, loadingText = stringResource(R.string.accounts_sync_all_loading),
                    )
                }
            }) else null,
        ) {
            state.connections.forEach { model ->
                QsDivider()
                Column(Modifier.padding(16.dp)) {
                    ConnectionCardContent(
                        model,
                        syncing = state.syncingItemId == model.id || state.syncingAll,
                        fixing = state.preparingLinkFor == LinkTarget.Fix(model.id),
                        onSync = { onAction(AccountsAction.SyncNow(model.id)) },
                        onFix = if (banks.showFix) ({ onAction(AccountsAction.FixConnection(model.id)) }) else null,
                        ownerName = ownerName,
                    )
                }
            }
        }
        if (!state.banksExpanded && banks.pinned.isNotEmpty()) {
            banks.pinned.forEach { bank ->
                QsDivider()
                SyncRow(
                    title = bank.title,
                    state = ConnectionState.NeedsReauth,
                    detail = null,
                    fixing = state.preparingLinkFor == LinkTarget.Fix(bank.id),
                    onFix = if (banks.showFix) ({ onAction(AccountsAction.FixConnection(bank.id)) }) else null,
                    fixLabel = bank.fixLabel,
                    onOpen = null,
                    pinned = true,
                    showSyncPaused = true,
                    logo = bank.logo,
                )
            }
            if (banks.ownerNoteCount > 0) {
                QsDivider()
                OwnerFixesNote(banks.ownerNoteCount, ownerName)
            }
        }
    }
}

/** One bank's body: today's Accounts card without its card (on its own, or inside the banks summary). */
@Composable
private fun ConnectionCardContent(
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            if (reauth) {
                IconTile(background = c.warningSoft, border = null) {
                    Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(22.dp))
                }
            } else {
                // The bank's logo when there is one; today's bank tile otherwise (same 40dp footprint).
                BankLogoTile(model.logo, BankTileSize.Card) {
                    IconTile { Icon(QsIcons.Accounts, contentDescription = null, tint = c.ink, modifier = Modifier.size(22.dp)) }
                }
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

@Composable
private fun LinkAnotherAccount(preparing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
    notificationsTrailing: String? = null,
    onOpenNotifications: () -> Unit = {},
    onOpenGettingStarted: () -> Unit = {},
    /** Null: no Developer options row. */
    onOpenDevOptions: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    appLock: Boolean? = false,
    onSetAppLock: (Boolean) -> Unit = {},
) {
    val c = QsTheme.colors
    QsListCard(modifier) {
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
        // Per device. The system prompt comes first, and the switch moves only once it's verified.
        QsLabeledSwitch(
            label = AppLockText.TITLE,
            checked = appLock == true,
            onCheckedChange = onSetAppLock,
            description = AppLockText.switchDescription(AppLockMethod.Android),
            enabled = appLock != null,
            icon = QsIcons.Lock,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        )
        QsDivider()
        // Per person (the server's settings) and per phone (the permission): opens the notifications sheet.
        NavigationRow(NotificationSettingsDisplay.ENTRY_TITLE, onOpenNotifications, icon = QsIcons.Bell, trailing = notificationsTrailing)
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
        // Help, not an account action: replays the first-run walkthrough over this screen.
        NavigationRow(stringResource(R.string.accounts_getting_started), onOpenGettingStarted, icon = QsIcons.Info)
        QsDivider()
        DevicesSection(state, onAction)
        QsDivider()
        NavigationRow(
            stringResource(R.string.accounts_sign_out_this),
            { onAction(AccountsAction.RequestSignOut(SignOutTarget.ThisDevice)) },
            icon = QsIcons.SignOut,
            showChevron = false,
        )
        if (onOpenDevOptions != null) {
            QsDivider()
            NavigationRow(stringResource(R.string.dev_options_title), onOpenDevOptions, icon = QsIcons.Settings)
        }
    }
}

/** Settings card's "Signed-in devices" row and, open, its devices (count = every device shown, this one included). */
@Composable
internal fun DevicesSection(state: AccountsUiState, onAction: (AccountsAction) -> Unit) {
    ExpandableNavigationRow(
        title = stringResource(R.string.accounts_devices),
        expanded = state.devicesExpanded,
        onToggle = { onAction(AccountsAction.ToggleDevices) },
        icon = QsIcons.Devices,
        trailing = state.devices?.total?.takeIf { it > 0 }?.toString(),
    ) {
        DevicesExpansion(state, onAction)
    }
}

/** Device rows start under the header's title. */
private val DeviceInset = 48.dp

/**
 * "Signed-in devices" expanded (design/signed-in-devices/grouping.md §2): this device first, then single devices and
 * platform groups newest first, then the 60-day note.
 */
@Composable
private fun DevicesExpansion(state: AccountsUiState, onAction: (AccountsAction) -> Unit) {
    val list = state.devices
    // Rows inside an open group sit deeper (64dp); at 1.5× they line up with the group header to keep width.
    val nested = if (isLargeFontScale()) DeviceInset else 64.dp
    fun request(target: SignOutTarget) = onAction(AccountsAction.RequestSignOut(target))
    Column(Modifier.fillMaxWidth()) {
        state.devicesError?.let {
            InlineErrorBanner(it, Modifier.padding(start = DeviceInset, end = 12.dp, top = 4.dp, bottom = 8.dp), onRetry = { onAction(AccountsAction.RetryDevices) })
        }
        if (list == null) {
            if (state.devicesLoading) SkeletonList(rows = 2, modifier = Modifier.padding(start = DeviceInset, end = 12.dp, bottom = 12.dp))
            return@Column
        }
        list.current?.let {
            // No button: "Sign out of this device" is the card's last row.
            DeviceRow(it, indent = DeviceInset, onSignOut = null)
            QsDivider(startIndent = DeviceInset)
        }
        list.entries.forEach { entry ->
            when (entry) {
                is DeviceEntry.Single -> DeviceRow(entry.row, indent = DeviceInset, onSignOut = { request(SignOutTarget.OtherDevice(entry.row.id, entry.row.name)) })
                is DeviceEntry.Group -> ExpandableNavigationRow(
                    title = entry.title,
                    subtitle = entry.subtitle,
                    expanded = entry.platform in state.expandedDeviceGroups,
                    onToggle = { onAction(AccountsAction.ToggleDeviceGroup(entry.platform)) },
                    contentPadding = PaddingValues(start = DeviceInset, end = 12.dp),
                ) {
                    entry.rows.forEach { row ->
                        DeviceRow(row, indent = nested, onSignOut = { request(SignOutTarget.OtherDevice(row.id, row.name)) })
                        QsDivider(startIndent = nested)
                    }
                    // NavigationRow pads its icon 16dp in; this puts the icon at the rows' inset.
                    NavigationRow(
                        entry.signOutAll.rowLabel,
                        { request(SignOutTarget.Platform(entry.signOutAll)) },
                        modifier = Modifier.padding(start = nested - 16.dp),
                        icon = QsIcons.SignOut,
                        showChevron = false,
                    )
                }
            }
            QsDivider(startIndent = DeviceInset)
        }
        HelperText(
            stringResource(R.string.accounts_devices_idle_note, DevicePolicy.IDLE_DAYS),
            Modifier.padding(start = DeviceInset - 4.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        )
    }
}

/**
 * One device: name and "iOS · active 3 hours ago", and Sign out unless it's this device. TalkBack reads the text as
 * one item; the button says which device ([DeviceRowDisplay.signOutLabel], with its activity when names can repeat).
 * At 1.5× the button moves under the text, start-aligned.
 */
@Composable
private fun DeviceRow(row: DeviceRowDisplay, indent: Dp, onSignOut: (() -> Unit)?) {
    val c = QsTheme.colors
    val text = @Composable { m: Modifier ->
        Column(m.heightIn(min = 48.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.Center) {
            Text(row.name, style = QsTheme.type.label, color = c.ink)
            Text(row.subtitle, style = QsTheme.type.caption, color = c.muted)
        }
    }
    val button = @Composable {
        if (onSignOut != null) {
            QsSecondaryButton(stringResource(R.string.accounts_sign_out), onSignOut, size = QsButtonSize.Small, accessibilityLabel = row.signOutLabel)
        }
    }
    val padding = Modifier.fillMaxWidth().padding(start = indent, end = 8.dp, top = 4.dp, bottom = 4.dp)
    if (isLargeFontScale() && onSignOut != null) {
        Column(padding) {
            text(Modifier.fillMaxWidth())
            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { button() }
        }
    } else {
        Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            text(Modifier.weight(1f))
            button()
        }
    }
}

/** Preview state from the shared fake data (same values the Paparazzi snapshots use). */
fun previewAccountsState(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    devicesExpanded: Boolean? = null,
    /** 2+ banks: the summary open. */
    banksExpanded: Boolean = false,
    /** A family member (Kelly; owner "Matt"): no Fix, the owner-fixes notes. */
    member: Boolean = false,
    /** Pull to refresh in progress (every bank syncing). */
    syncingAll: Boolean = false,
    /** The banks shown (default: [data]'s). */
    connections: List<com.qualityspend.shared.model.Connection> = data.connections,
): AccountsUiState = accountsUiState(
    connections = Loadable(connections),
    devices = Loadable(data.devices),
    rules = Loadable(data.rules),
    categories = Loadable(data.categories),
    hideBalances = false,
    now = data.now,
    local = AccountsUiState(devicesExpandedOverride = devicesExpanded),
).copy(
    banksExpanded = banksExpanded,
    syncingAll = syncingAll,
    canManageBanks = !member,
    canEditAccountSettings = !member,
    isMember = member,
    familyOwnerName = if (member) "Matt" else null,
).withBanks(connections, data.now)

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
