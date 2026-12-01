package com.qualityspend.app.feature.accounts

import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.BuildConfig
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.STACK_AT_FONT_SCALE
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.display.AccountBalanceDisplay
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
import androidx.compose.ui.draw.rotate
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.navigation.LocalSnackbarHostState
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.QsBottomSheet
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.SkeletonCard
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: ViewModel, Plaid launcher, snackbar, dialogs. */
@Composable
fun AccountsRoute(
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
    vm: AccountsViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbarHostState.current
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(AccountsAction.PlaidFinished(it)) }

    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(AccountsAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            vm.onAction(AccountsAction.MessageShown)
            snackbar.showSnackbar(it)
        }
    }
    AccountsScreen(state, vm::onAction, onOpenRules, onOpenCategories, devTools = BuildConfig.DEV_AUTH_ENABLED)

    if (state.manageAccountsOpen) ManageAccountsSheet(state, vm::onAction)
    state.devReset?.let { DevResetSheet(it, vm::onAction) }
    state.accountSettings?.let { AccountSettingsSheet(it, vm::onAction) }

    when (val target = state.confirmSignOut) {
        SignOutTarget.ThisDevice -> QsConfirmDialog(
            title = "Sign out of this device?",
            body = "Your other devices stay signed in. Your bank stays linked.",
            confirmLabel = "Sign out",
            onConfirm = { vm.onAction(AccountsAction.ConfirmSignOut) },
            onDismiss = { vm.onAction(AccountsAction.DismissSignOut) },
        )
        is SignOutTarget.OtherDevice -> QsConfirmDialog(
            title = "Sign out ${target.name}?",
            body = "It will need to sign in again. Nothing else changes.",
            confirmLabel = "Sign out",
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
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar("Accounts")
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
                        LinkBankCard(onLink = { onAction(AccountsAction.LinkAnother) }, preparing = linkingNew)
                    }
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(AccountsAction.Retry) }) }
                        state.connections.forEach { c ->
                            ConnectionCard(
                                model = c,
                                syncing = state.syncingItemId == c.id || state.syncingAll,
                                fixing = state.preparingLinkFor == LinkTarget.Fix(c.id),
                                onSync = { onAction(AccountsAction.SyncNow(c.id)) },
                                onFix = { onAction(AccountsAction.FixConnection(c.id)) },
                            )
                        }
                        AccountsInQualitySpendCard(state, onManage = { onAction(AccountsAction.OpenManageAccounts) }, onOpenAccount = { onAction(AccountsAction.OpenAccountSettings(it)) })
                    }
                }
                if (state.connections.isNotEmpty()) {
                    LinkAnotherAccount(preparing = linkingNew, onClick = { onAction(AccountsAction.LinkAnother) })
                }
                SettingsCard(state, onAction, onOpenRules, onOpenCategories)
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
    onFix: () -> Unit,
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
            if (reauth) {
                QsPrimaryButton(
                    "Fix connection", onFix, Modifier.fillMaxWidth(), size = QsButtonSize.Medium, loading = fixing,
                    accessibilityLabel = "Fix connection for ${model.title}", loadingText = "Opening Plaid…",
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
                        Text(if (syncing) "Syncing now…" else model.detail, style = QsTheme.type.caption, color = c.muted)
                    }
                }
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        status(Modifier.fillMaxWidth())
                        QsSecondaryButton(
                            "Sync now", onSync, Modifier.fillMaxWidth(), icon = QsIcons.Sync, loading = syncing,
                            accessibilityLabel = model.syncLabel, loadingText = "Syncing…",
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        status(Modifier.weight(1f))
                        QsSecondaryButton(
                            "Sync now", onSync, Modifier.widthIn(min = 124.dp), size = QsButtonSize.Small, icon = QsIcons.Sync,
                            loading = syncing, accessibilityLabel = model.syncLabel, loadingText = "Syncing…",
                        )
                    }
                }
            }
        }
    }
}

/** "Accounts in QualitySpend": a summary, one balance row per active account, and the Manage button. */
@Composable
internal fun AccountsInQualitySpendCard(state: AccountsUiState, onManage: () -> Unit, modifier: Modifier = Modifier, onOpenAccount: ((String) -> Unit)? = null) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Accounts in QualitySpend", style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.semantics { heading() })
                Text(state.activeAccountsSummary, style = QsTheme.type.label, color = c.ink)
            }
            if (state.activeAccounts.isNotEmpty()) {
                Column {
                    state.activeAccounts.forEach { a ->
                        QsDivider()
                        AccountBalanceRow(a, onClick = onOpenAccount?.let { open -> { open(a.id) } })
                    }
                    QsDivider()
                }
            }
            QsSecondaryButton(
                "Manage Plaid accounts", onManage, Modifier.fillMaxWidth(), accessibilityLabel = state.manageAccountsLabel,
            )
        }
    }
}

/**
 * One active account: name and balance, a credit-used bar for cards with a limit, then type and what's
 * available. Every row is the same height at every text size: an invisible stand-in with all the lines
 * (as a card has) sets the height, the visible lines are centred on it, and each line is a single line.
 */
@Composable
private fun AccountBalanceRow(model: AccountBalanceDisplay, onClick: (() -> Unit)? = null) {
    val c = QsTheme.colors
    val stacked = LocalDensity.current.fontScale >= STACK_AT_FONT_SCALE
    val amountStyle = QsTheme.type.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TabularNumbers)
    val one = @Composable { text: String, style: TextStyle, color: Color, m: Modifier ->
        Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    val detailColor = if (model.overLimit) c.warning else c.muted
    // "Credit card · Not in Overview" when the account isn't counted there.
    val typeLine = if (model.notInOverview) "${model.typeLabel} · Not in Overview" else model.typeLabel
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Account settings", onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = model.accessibilityLabel
                if (onClick != null) {
                    role = Role.Button
                    onClick(label = "Account settings") { onClick(); true }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Height stand-in: the tallest row (title, amount, bar, type, detail).
            Column(Modifier.alpha(0f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stacked) {
                    one("A", QsTheme.type.bodyMedium, c.ink, Modifier)
                    one("A", amountStyle, c.ink, Modifier)
                    Box(Modifier.height(6.dp))
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                } else {
                    Row { one("A", QsTheme.type.bodyMedium, c.ink, Modifier); one("A", amountStyle, c.ink, Modifier) }
                    Box(Modifier.height(6.dp))
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val amount = model.balanceText ?: "No balance"
                val amountColor = if (model.balanceText == null) c.muted else c.ink
                if (stacked) {
                    one(model.title, QsTheme.type.bodyMedium, c.ink, Modifier)
                    one(amount, amountStyle, amountColor, Modifier)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        one(model.title, QsTheme.type.bodyMedium, c.ink, Modifier.weight(1f))
                        one(amount, amountStyle, amountColor, Modifier)
                    }
                }
                model.creditUsed?.let { used ->
                    BudgetProgressBar(
                        progress = used, over = model.overLimit, label = "${model.title} credit used",
                        stateDescription = model.detailText ?: "",
                    )
                }
                if (stacked) {
                    one(typeLine, QsTheme.type.caption, c.muted, Modifier)
                    model.detailText?.let { one(it, QsTheme.type.caption, detailColor, Modifier) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier.weight(1f))
                        model.detailText?.let {
                            one(it, QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), detailColor, Modifier)
                        }
                    }
                }
            }
        }
        if (onClick != null) Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * One account's settings, from tapping its row: Show in QualitySpend, Count in Overview & budgets, and
 * (cards and credit lines) a typed-in credit limit. Switches apply at once; the limit saves with
 * Save or the keyboard's Done. [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun AccountSettingsSheet(model: AccountSettingsModel, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val close = { onAction(AccountsAction.CloseAccountSettings) }
    QsBottomSheet(
        title = model.title,
        onDismiss = close,
        subtitle = model.typeLabel,
        inline = !asSheet,
        footer = { QsPrimaryButton("Done", close, Modifier.fillMaxWidth(), size = QsButtonSize.Medium) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            QsListCard {
                QsLabeledSwitch(
                    label = "Show in QualitySpend",
                    checked = model.shown,
                    onCheckedChange = { onAction(AccountsAction.SetAccountShown(model.accountId, it)) },
                    description = "Off: keeps syncing but is left out everywhere",
                    enabled = model.canHide,
                    stateDescription = if (!model.canHide) "On. At least one account has to stay shown" else null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                QsDivider()
                QsLabeledSwitch(
                    label = "Count in Overview & budgets",
                    checked = model.shown && model.inOverview,
                    onCheckedChange = { onAction(AccountsAction.SetAccountInOverview(model.accountId, it)) },
                    description = "Off: still in Transactions and search, left out of Overview and budget totals",
                    enabled = model.shown,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            if (model.canSetLimit) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QsTextField(
                        value = model.form.limitText,
                        onValueChange = { onAction(AccountsAction.EditCreditLimit(it)) },
                        label = "Credit limit",
                        placeholder = model.bankLimit?.removePrefix("$") ?: "5,000.00",
                        prefix = "$",
                        numeric = true,
                        error = model.form.limitError,
                        onImeAction = { if (model.limitChanged) onAction(AccountsAction.SaveCreditLimit) },
                    )
                    HelperText(
                        model.bankLimit?.let { "Your bank reports $it. Enter a different limit to use yours instead." }
                            ?: "Your bank doesn't report a limit. Enter it to see how much credit is left.",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        QsSecondaryButton(
                            "Save limit", { onAction(AccountsAction.SaveCreditLimit) },
                            enabled = model.limitChanged && model.form.limitText.isNotBlank(),
                            loading = model.form.savingLimit, loadingText = "Saving…", size = QsButtonSize.Small,
                        )
                        if (model.savedLimit != null) {
                            QsTextButton("Remove limit", { onAction(AccountsAction.ClearCreditLimit) }, muted = true)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Manage Plaid accounts: every account, grouped by connection, with a switch each. Changes apply
 * right away (optimistic in the repository). [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun ManageAccountsSheet(state: AccountsUiState, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    val close = { onAction(AccountsAction.CloseManageAccounts) }
    QsBottomSheet(
        title = "Manage Plaid accounts",
        onDismiss = close,
        subtitle = state.activeAccountsSummary,
        inline = !asSheet,
        footer = {
            Text(
                "Hidden accounts keep syncing but are left out of transactions and budgets.",
                style = QsTheme.type.caption,
                color = c.muted,
            )
            QsPrimaryButton("Done", close, Modifier.fillMaxWidth().padding(top = 6.dp), size = QsButtonSize.Medium)
        },
    ) {
        // Tall lists scroll inside the sheet; the footer stays pinned.
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.connections.filter { it.accounts.isNotEmpty() }.forEach { conn ->
                Column {
                    Text(
                        conn.name,
                        style = QsTheme.type.label,
                        color = c.muted,
                        modifier = Modifier.padding(bottom = 2.dp).semantics { heading() },
                    )
                    conn.accounts.forEachIndexed { i, a ->
                        if (i > 0) QsDivider()
                        QsLabeledSwitch(
                            label = a.title,
                            description = a.typeLabel,
                            checked = a.shown,
                            onCheckedChange = { onAction(AccountsAction.SetAccountShown(a.id, it)) },
                            enabled = a.canToggle,
                            accessibilityLabel = a.accessibilityLabel,
                            stateDescription = a.stateDescription,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** Debug builds only: start over from a clean sync. */
@Composable
internal fun DevToolsSection(onOpen: () -> Unit) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader("Debug build")
        QsSecondaryButton("Remove all transactions…", onOpen, Modifier.fillMaxWidth(), icon = QsIcons.Trash)
        HelperText("Deletes them here and syncs your banks again from the start. Local backend only.")
    }
}

/**
 * Debug builds only: delete every transaction (optionally every rule and label) and re-sync.
 * [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun DevResetSheet(form: DevResetForm, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    QsBottomSheet(
        title = "Remove all transactions",
        onDismiss = { onAction(AccountsAction.CloseDevReset) },
        subtitle = "Debug build · local backend only",
        inline = !asSheet,
        footer = {
            QsPrimaryButton(
                "Remove and re-sync",
                { onAction(AccountsAction.ConfirmDevReset) },
                Modifier.fillMaxWidth(),
                icon = QsIcons.Trash,
                loading = form.running,
                loadingText = "Removing and re-syncing…",
                size = QsButtonSize.Medium,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Every transaction is deleted with its category, labels, note and splits. Then each bank syncs from " +
                    "the start, so rules and Plaid categorize them fresh. Bank connections, categories and budgets stay.",
                style = QsTheme.type.small,
                color = c.ink,
            )
            QsListCard {
                QsLabeledSwitch(
                    label = "Also remove all rules",
                    checked = form.removeRules,
                    onCheckedChange = { onAction(AccountsAction.EditDevReset(form.copy(removeRules = it))) },
                    description = "Every re-synced purchase lands in Needs review",
                    enabled = !form.running,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                QsDivider()
                QsLabeledSwitch(
                    label = "Also remove all labels",
                    checked = form.removeLabels,
                    onCheckedChange = { onAction(AccountsAction.EditDevReset(form.copy(removeLabels = it))) },
                    description = "Deletes the labels themselves, not just their use",
                    enabled = !form.running,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun LinkAnotherAccount(preparing: Boolean, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        QsSecondaryButton(
            "Link another account", onClick, Modifier.fillMaxWidth(), icon = QsIcons.Plus, emphasis = true, loading = preparing,
            loadingText = "Opening Plaid…",
        )
        InfoNote("Linked once for your whole account — your other devices see it automatically.", QsIcons.Devices)
    }
}

@Composable
private fun SettingsCard(
    state: AccountsUiState,
    onAction: (AccountsAction) -> Unit,
    onOpenRules: () -> Unit,
    onOpenCategories: () -> Unit,
) {
    val c = QsTheme.colors
    QsListCard {
        NavigationRow("Rules", onOpenRules, icon = QsIcons.Rules, trailing = state.rulesCount?.toString())
        QsDivider()
        NavigationRow("Manage categories", onOpenCategories, icon = QsIcons.Categories, trailing = state.categoriesCount?.toString())
        QsDivider()
        // Expandable "Signed-in devices" row.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = if (state.devicesExpanded) "Collapse" else "Expand") {
                    onAction(AccountsAction.ToggleDevices)
                }
                .semantics(mergeDescendants = true) { stateDescription = if (state.devicesExpanded) "Expanded" else "Collapsed" }
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(QsIcons.Devices, contentDescription = null, tint = c.ink, modifier = Modifier.size(20.dp))
            Text("Signed-in devices", style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
            if (state.devices.isNotEmpty()) Text(state.devices.size.toString(), style = QsTheme.type.caption, color = c.muted)
            Icon(
                QsIcons.ChevronDown, contentDescription = null, tint = c.muted,
                modifier = Modifier.size(18.dp).rotate(if (state.devicesExpanded) 180f else 0f),
            )
        }
        if (state.devicesExpanded) {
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
            "Sign out of this device",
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
            QsSecondaryButton("Sign out", onSignOut, size = QsButtonSize.Small, accessibilityLabel = "Sign out ${model.name}")
        }
    }
}

/** Preview state from the shared fake data (same values the Paparazzi snapshots use). */
fun previewAccountsState(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    devicesExpanded: Boolean? = null,
): AccountsUiState = accountsUiState(
    connections = com.qualityspend.shared.core.Loadable(data.connections),
    devices = com.qualityspend.shared.core.Loadable(data.devices),
    rules = com.qualityspend.shared.core.Loadable(data.rules),
    categories = com.qualityspend.shared.core.Loadable(data.categories),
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
