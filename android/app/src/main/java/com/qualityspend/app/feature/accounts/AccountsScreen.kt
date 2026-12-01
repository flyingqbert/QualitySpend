package com.qualityspend.app.feature.accounts

import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import com.qualityspend.app.feature.common.MessageEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LinkBankCard
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonCard
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.AccountBalanceDisplay
import com.qualityspend.shared.display.BreakdownLineKind
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.ui.designsystem.components.OverByText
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
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(AccountsAction.PlaidFinished(it)) }

    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(AccountsAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    MessageEffect(state.message, onShown = { vm.onAction(AccountsAction.MessageShown) })
    AccountsScreen(state, vm::onAction, onOpenRules, onOpenCategories, devTools = BuildConfig.DEV_AUTH_ENABLED)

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
) {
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

/** "Accounts in QualitySpend": a summary, one balance row per active account, and the Manage button. */
@Composable
internal fun AccountsInQualitySpendCard(state: AccountsUiState, onManage: () -> Unit, modifier: Modifier = Modifier, onOpenAccount: ((String) -> Unit)? = null) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.accounts_in_app), style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.semantics { heading() })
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
                stringResource(R.string.accounts_manage), onManage, Modifier.fillMaxWidth(), accessibilityLabel = state.manageAccountsLabel,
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
    val stacked = isLargeFontScale()
    val amountStyle = QsTheme.type.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TabularNumbers)
    val one = @Composable { text: String, style: TextStyle, color: Color, m: Modifier ->
        Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = m)
    }
    val detailColor = if (model.overLimit || model.freeOver) c.warning else c.muted
    val goals = model.setAsideText != null
    // "Credit card · Not in Overview" when the account isn't counted there.
    val typeLine = if (model.notInOverview) stringResource(R.string.accounts_not_in_overview, model.typeLabel) else model.typeLabel
    val settingsLabel = stringResource(R.string.accounts_account_settings)
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = settingsLabel, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = model.accessibilityLabel
                if (onClick != null) {
                    role = Role.Button
                    onClick(label = settingsLabel) { onClick(); true }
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
            // Height stand-in: the tallest row (title, amount, bar, type, detail). A row with goals puts its set-aside
            // amount on the detail line (medium weight), so every row is the same height.
            val lastLine = if (goals) QsTheme.type.captionMedium else QsTheme.type.caption
            Column(Modifier.alpha(0f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stacked) {
                    one("A", QsTheme.type.bodyMedium, c.ink, Modifier)
                    one("A", amountStyle, c.ink, Modifier)
                    Box(Modifier.height(6.dp))
                    one("A", QsTheme.type.caption, c.ink, Modifier)
                    one("A", lastLine, c.ink, Modifier)
                } else {
                    Row { one("A", QsTheme.type.bodyMedium, c.ink, Modifier); one("A", amountStyle, c.ink, Modifier) }
                    Box(Modifier.height(6.dp))
                    one("A", lastLine, c.ink, Modifier)
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val amount = model.balanceText ?: stringResource(R.string.accounts_no_balance)
                val amountColor = if (model.balanceText == null) c.muted else c.ink
                // A row with goals drops the type line (its name says checking or savings): "Not in Overview" is an
                // icon by the name instead (TalkBack reads it from the row's label).
                val title = @Composable { m: Modifier ->
                    if (goals && model.notInOverview) {
                        Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            one(model.title, QsTheme.type.bodyMedium, c.ink, Modifier.weight(1f, fill = false))
                            Icon(FeatureIcons.EyeOff, contentDescription = null, tint = c.muted, modifier = Modifier.size(with(LocalDensity.current) { 14.sp.toDp() }))
                        }
                    } else {
                        one(model.title, QsTheme.type.bodyMedium, c.ink, m)
                    }
                }
                if (stacked) {
                    title(Modifier)
                    one(amount, amountStyle, amountColor, Modifier)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        title(Modifier.weight(1f))
                        one(amount, amountStyle, amountColor, Modifier)
                    }
                }
                model.creditUsed?.let { used ->
                    BudgetProgressBar(
                        progress = used, over = model.overLimit, label = stringResource(R.string.accounts_credit_used, model.title),
                        stateDescription = model.detailText ?: "",
                    )
                }
                // Free to spend below $0: warning icon + words, never color alone (like OverByText).
                val detail = @Composable { text: String ->
                    if (model.freeOver) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(14.dp))
                            one(text, QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), c.warning, Modifier)
                        }
                    } else {
                        one(text, QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), detailColor, Modifier)
                    }
                }
                // Savings goals: the piggy bank in accent marks it; the words stay ink (accent text reads as a link).
                val setAside = @Composable { text: String, m: Modifier ->
                    Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Sized in sp, so it grows with the words at large text.
                        Icon(FeatureIcons.Savings, contentDescription = null, tint = c.accent, modifier = Modifier.size(with(LocalDensity.current) { 16.sp.toDp() }))
                        one(text, QsTheme.type.captionMedium.copy(fontFeatureSettings = TabularNumbers), c.ink, Modifier)
                    }
                }
                val setAsideText = model.setAsideText
                when {
                    // "$20.00 set aside · $5,088.99 free": one line (two when stacked) instead of type, detail and set aside.
                    setAsideText != null -> if (stacked) {
                        setAside(setAsideText, Modifier)
                        model.detailText?.let { detail(it) }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            setAside(setAsideText, Modifier.weight(1f))
                            model.detailText?.let { detail(it) }
                        }
                    }
                    stacked -> {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier)
                        model.detailText?.let { detail(it) }
                    }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        one(typeLine, QsTheme.type.caption, c.muted, Modifier.weight(1f))
                        model.detailText?.let { detail(it) }
                    }
                }
            }
        }
        if (onClick != null) Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
    }
}

/**
 * One account's settings, from tapping its row: Count in Overview & budgets and (cards and credit lines)
 * a typed-in credit limit. Show in QualitySpend lives in Manage Plaid accounts. Switches apply at once; the limit saves with
 * Save or the keyboard's Done. [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun AccountSettingsSheet(model: AccountSettingsModel, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val close = { onAction(AccountsAction.CloseAccountSettings) }
    FeatureSheet(
        title = model.title,
        onDismiss = close,
        subtitle = model.typeLabel,
        asSheet = asSheet,
        footer = { QsPrimaryButton(stringResource(R.string.accounts_done), close, Modifier.fillMaxWidth(), size = QsButtonSize.Medium) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            model.breakdown?.let { SetAsideBreakdownCard(it) }
            QsListCard {
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_count_in_overview),
                    checked = model.shown && model.inOverview,
                    onCheckedChange = { onAction(AccountsAction.SetAccountInOverview(model.accountId, it)) },
                    description = stringResource(R.string.accounts_count_in_overview_desc),
                    enabled = model.shown,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (model.canSetLimit) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QsTextField(
                        value = model.form.limitText,
                        onValueChange = { onAction(AccountsAction.EditCreditLimit(it)) },
                        label = stringResource(R.string.accounts_credit_limit),
                        placeholder = model.bankLimit?.removePrefix("$") ?: "5,000.00",
                        prefix = "$",
                        numeric = true,
                        error = model.form.limitError,
                        onImeAction = { if (model.limitChanged) onAction(AccountsAction.SaveCreditLimit) },
                    )
                    HelperText(
                        model.bankLimit?.let { stringResource(R.string.accounts_credit_limit_bank, it) }
                            ?: stringResource(R.string.accounts_credit_limit_none),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        QsSecondaryButton(
                            stringResource(R.string.accounts_save_limit), { onAction(AccountsAction.SaveCreditLimit) },
                            enabled = model.limitChanged && model.form.limitText.isNotBlank(),
                            loading = model.form.savingLimit, loadingText = stringResource(R.string.accounts_saving), size = QsButtonSize.Small,
                        )
                        if (model.savedLimit != null) {
                            QsTextButton(stringResource(R.string.accounts_remove_limit), { onAction(AccountsAction.ClearCreditLimit) }, muted = true)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The account row's balance, then what's taken off it (pending, each savings goal: muted, amounts in
 * parentheses), a hairline, then **Free to spend**: the lines add up. Below $0 it uses the warning style,
 * with an icon and words. One TalkBack stop.
 */
@Composable
internal fun SetAsideBreakdownCard(b: SetAsideBreakdown, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val amount = QsTheme.type.body.copy(fontFeatureSettings = TabularNumbers)
    QsCard(modifier.semantics(mergeDescendants = true) { contentDescription = b.accessibilityText }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            b.lines.forEach { line ->
                val muted = line.kind != BreakdownLineKind.Balance
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(line.label, style = QsTheme.type.body, color = if (muted) c.muted else c.ink, modifier = Modifier.weight(1f))
                    Text(line.amountText, style = amount, color = if (muted) c.muted else c.ink)
                }
            }
            QsDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(b.freeLabel, style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.weight(1f))
                Text(
                    b.freeText,
                    style = if (b.free == null) QsTheme.type.body else QsTheme.type.bodyStrong.copy(fontFeatureSettings = TabularNumbers),
                    color = when {
                        b.over -> c.warning
                        b.free == null -> c.muted
                        else -> c.ink
                    },
                )
            }
            b.overText?.let { OverByText(it, maxLines = Int.MAX_VALUE) }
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
    FeatureSheet(
        title = stringResource(R.string.accounts_manage),
        onDismiss = close,
        subtitle = state.activeAccountsSummary,
        asSheet = asSheet,
        footer = {
            Text(
                stringResource(R.string.accounts_manage_note),
                style = QsTheme.type.caption,
                color = c.muted,
            )
            QsPrimaryButton(stringResource(R.string.accounts_done), close, Modifier.fillMaxWidth().padding(top = 6.dp), size = QsButtonSize.Medium)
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

/** Last on the screen, in its own card so it isn't hit while reaching for "Sign out of this device". */
@Composable
internal fun DeleteAccountCard(onOpen: () -> Unit) {
    QsListCard(Modifier.padding(top = 12.dp)) {
        NavigationRow(stringResource(R.string.accounts_delete_account), onOpen, icon = QsIcons.Trash, showChevron = false, destructive = true)
    }
}

/**
 * Delete account: what goes, that it can't be undone, one danger-colored button.
 * [asSheet] = false renders it inline for snapshots.
 */
@Composable
fun DeleteAccountSheet(form: DeleteAccountForm, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(
        title = stringResource(R.string.accounts_delete_title),
        onDismiss = { onAction(AccountsAction.CloseDeleteAccount) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.accounts_delete_confirm),
                { onAction(AccountsAction.ConfirmDeleteAccount) },
                Modifier.fillMaxWidth(),
                icon = QsIcons.Trash,
                loading = form.deleting,
                loadingText = stringResource(R.string.accounts_delete_loading),
                size = QsButtonSize.Medium,
                destructive = true,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.accounts_delete_body), style = QsTheme.type.small, color = c.ink)
            Text(stringResource(R.string.accounts_delete_after), style = QsTheme.type.small, color = c.muted)
        }
    }
}

/** Debug builds only: start over from a clean sync. */
@Composable
internal fun DevToolsSection(onOpen: () -> Unit) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader(stringResource(R.string.accounts_debug_build))
        QsSecondaryButton(stringResource(R.string.accounts_dev_reset_open), onOpen, Modifier.fillMaxWidth(), icon = QsIcons.Trash)
        HelperText(stringResource(R.string.accounts_dev_reset_help))
    }
}

/**
 * Debug builds only: delete every transaction (optionally every rule and label) and re-sync.
 * [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun DevResetSheet(form: DevResetForm, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(
        title = stringResource(R.string.accounts_dev_reset_title),
        onDismiss = { onAction(AccountsAction.CloseDevReset) },
        subtitle = stringResource(R.string.accounts_dev_reset_subtitle),
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.accounts_dev_reset_confirm),
                { onAction(AccountsAction.ConfirmDevReset) },
                Modifier.fillMaxWidth(),
                icon = QsIcons.Trash,
                loading = form.running,
                loadingText = stringResource(R.string.accounts_dev_reset_loading),
                size = QsButtonSize.Medium,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.accounts_dev_reset_body),
                style = QsTheme.type.small,
                color = c.ink,
            )
            QsListCard {
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_dev_reset_rules),
                    checked = form.removeRules,
                    onCheckedChange = { onAction(AccountsAction.EditDevReset(form.copy(removeRules = it))) },
                    description = stringResource(R.string.accounts_dev_reset_rules_desc),
                    enabled = !form.running,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                QsDivider()
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_dev_reset_labels),
                    checked = form.removeLabels,
                    onCheckedChange = { onAction(AccountsAction.EditDevReset(form.copy(removeLabels = it))) },
                    description = stringResource(R.string.accounts_dev_reset_labels_desc),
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
            stringResource(R.string.accounts_link_another), onClick, Modifier.fillMaxWidth(), icon = QsIcons.Plus, emphasis = true, loading = preparing,
            loadingText = stringResource(R.string.accounts_opening_plaid),
        )
        InfoNote(stringResource(R.string.accounts_link_note), QsIcons.Devices)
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
        NavigationRow(stringResource(R.string.accounts_rules), onOpenRules, icon = QsIcons.Rules, trailing = state.rulesCount?.toString())
        QsDivider()
        NavigationRow(stringResource(R.string.accounts_manage_categories), onOpenCategories, icon = QsIcons.Categories, trailing = state.categoriesCount?.toString())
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
