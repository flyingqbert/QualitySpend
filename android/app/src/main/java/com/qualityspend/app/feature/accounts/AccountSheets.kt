package com.qualityspend.app.feature.accounts

import com.qualityspend.shared.display.AccountsPeek

import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.rememberPeekMillis
import com.qualityspend.app.ui.designsystem.components.PeekButton
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.qualityspend.shared.display.HiddenAmounts
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.CountUpText
import com.qualityspend.shared.display.formatSigned
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.display.BreakdownLineKind
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.OptionRow
import com.qualityspend.app.ui.designsystem.components.QsCheckboxRow
import com.qualityspend.shared.display.RetirementCountsToward
import com.qualityspend.shared.display.BalanceAlertList
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.SnackbarHostState

/**
 * One account's settings, from tapping its row: Count in Overview & budgets and (cards and credit lines)
 * a typed-in credit limit. Show in QualitySpend lives in Manage Plaid accounts. Switches apply at once; the limit saves with
 * Save or the keyboard's Done. 529 accounts start with their Projection ([ProjectionSection]); its draw start grid replaces
 * the sheet while it's open. A family member's 529 sheet ([AccountSettingsModel.readOnly]) shows the projection only:
 * no switches at all. The owner's balance alert row ([BalanceAlertItem]: under the credit limit for cards, after the
 * switches for checking and savings) swaps in its level list ([BalanceAlertListSheet]) the same way.
 * [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun AccountSettingsSheet(
    model: AccountSettingsModel,
    onAction: (AccountsAction) -> Unit,
    asSheet: Boolean = true,
    /** "Counts toward retirement" (eligible accounts while Retirement has someone); null hides the row. */
    countsToward: RetirementCountsToward? = null,
    /** Its pick-one sheet replaces this one until a tap picks (or it closes). */
    countsTowardOpen: Boolean = false,
    /** Messages about what this sheet did (a pick's "Roth IRA ••0912 moved to Kelly." with Undo) show over it. */
    snackbar: SnackbarHostState? = null,
    /** The open Near-limit level list (replaces the sheet's content), or null. */
    nearLimitList: BalanceAlertList<Int>? = null,
    /** The open Low balance level list, or null. */
    lowBalanceList: BalanceAlertList<Long>? = null,
    /** The level list's start (snapshots); null scrolls the selected level into view. */
    alertListScroll: Int? = null,
) {
    model.plan529?.section?.editor?.let { editor ->
        DrawStartSheet(model.title, editor, onAction, asSheet)
        return
    }
    if (countsToward != null && countsTowardOpen) {
        CountsTowardSheet(countsToward, onAction, asSheet)
        return
    }
    nearLimitList?.let { list ->
        BalanceAlertListSheet(list, { onAction(AccountsAction.PickNearLimit(it)) }, onAction, asSheet, snackbar, alertListScroll)
        return
    }
    lowBalanceList?.let { list ->
        BalanceAlertListSheet(list, { onAction(AccountsAction.PickLowBalance(it)) }, onAction, asSheet, snackbar, alertListScroll)
        return
    }
    val close = { onAction(AccountsAction.CloseAccountSettings) }
    FeatureSheet(
        title = model.title,
        onDismiss = close,
        subtitle = model.typeLabel,
        asSheet = asSheet,
        snackbar = snackbar,
        footer = { QsPrimaryButton(stringResource(R.string.accounts_done), close, Modifier.fillMaxWidth(), size = QsButtonSize.Medium) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val peekMillis = rememberPeekMillis()
            model.plan529?.let { plan ->
                ProjectionSection(plan, onAction, onTogglePeek = { onAction(AccountsAction.TogglePeek(AccountsPeek.Projection(model.accountId), peekMillis)) })
            }
            model.breakdown?.let { b ->
                SetAsideBreakdownCard(b, onTogglePeek = { onAction(AccountsAction.TogglePeek(AccountsPeek.Breakdown(model.accountId), peekMillis)) })
            }
            // A member changes nothing here (projection.md §9.4): not even a disabled switch.
            if (model.readOnly) return@Column
            QsListCard {
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_count_in_overview),
                    checked = model.shown && model.inOverview,
                    onCheckedChange = { onAction(AccountsAction.SetAccountInOverview(model.accountId, it)) },
                    description = stringResource(R.string.accounts_count_in_overview_desc),
                    enabled = model.shown,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
                if (model.canReversePending) {
                    QsDivider()
                    QsLabeledSwitch(
                        label = stringResource(R.string.accounts_pending_reversed),
                        checked = model.pendingReversed,
                        onCheckedChange = { onAction(AccountsAction.SetPendingReversed(model.accountId, it)) },
                        description = stringResource(R.string.accounts_pending_reversed_desc),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            // Checking and savings: right after the switches (cards: under the credit limit, which it depends on).
            if (!model.canSetLimit) model.balanceAlert?.let { BalanceAlertItem(it, onAction) }
            countsToward?.let { ct ->
                QsListCard {
                    if (ct.canChange) {
                        NavigationRow(title = ct.title, subtitle = ct.subtitle, onClick = { onAction(AccountsAction.OpenCountsToward) })
                    } else {
                        // Read-only (a member): the person, no chevron, doesn't open.
                        QsCheckboxRow(ct.title, checked = false, onCheckedChange = null, description = ct.subtitle, inCard = true)
                    }
                }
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
                model.balanceAlert?.let { BalanceAlertItem(it, onAction) }
            }
        }
    }
}

/**
 * "Counts toward retirement" (design/retirement-balances §3.5): the people as plain names (no person squares: their
 * colors are Retirement's own) and "Not counted". A tap saves and goes back to the account's sheet; no Done.
 */
@Composable
internal fun CountsTowardSheet(model: RetirementCountsToward, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = model.sheetTitle,
        subtitle = model.sheetSubtitle,
        onDismiss = { onAction(AccountsAction.CloseCountsToward) },
        asSheet = asSheet,
    ) {
        QsListCard(model.options, Modifier.selectableGroup()) { option ->
            OptionRow(option.label, selected = option.selected, onClick = { onAction(AccountsAction.PickCountsToward(option.personId)) })
        }
    }
}

/** Without Hide balances (snapshots of the plain card). */
@Composable
internal fun SetAsideBreakdownCard(b: SetAsideBreakdown, modifier: Modifier = Modifier) =
    SetAsideBreakdownCard(Hideable(b, hidden = false, peekable = false), onTogglePeek = {}, modifier)

/**
 * The account row's balance, then what's taken off it (pending, each savings goal: muted, amounts in
 * parentheses), a hairline, then **Free to spend**: the lines add up. Below $0 it uses the warning style,
 * with an icon and words. One TalkBack stop, plus (Hide balances on) the Eye on the Balance line: "Show amounts".
 */
@Composable
internal fun SetAsideBreakdownCard(item: Hideable<SetAsideBreakdown>, onTogglePeek: () -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val b = item.value
    val peeked = item.peekable && !item.hidden
    val amount = QsTheme.type.body.copy(fontFeatureSettings = TabularNumbers)
    QsCard(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = b.accessibilityText
            // The real sentence is announced once on peek; masking again is silent.
            if (peeked) liveRegion = LiveRegionMode.Polite
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            b.lines.forEachIndexed { i, line ->
                val muted = line.kind != BreakdownLineKind.Balance
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(line.label, style = QsTheme.type.body, color = if (muted) c.muted else c.ink, modifier = Modifier.weight(1f))
                    Text(line.amountText, style = amount, color = if (muted) c.muted else c.ink)
                    // The group's one Eye, trailing on the Balance line, drawn into the card's padding; the other lines
                    // keep the same trailing space so the amounts stay in one column.
                    if (item.peekable) {
                        if (i == 0) {
                            PeekButton(
                                hidden = item.hidden,
                                label = stringResource(if (item.hidden) R.string.peek_show_amounts else R.string.peek_hide_amounts),
                                onClick = onTogglePeek,
                                modifier = Modifier.offset(x = 12.dp),
                            )
                        } else {
                            Spacer(Modifier.width(48.dp))
                        }
                    }
                }
            }
            QsDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(b.freeLabel, style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.weight(1f))
                val free = b.free
                val masked = b.freeText == HiddenAmounts.TEXT
                if (free == null && !masked) {
                    Text(b.freeText, style = QsTheme.type.body, color = c.muted)
                } else if (free == null || item.peekable) {
                    // Masked or peekable: the amount (or token) in its own style, no count-up on a peek.
                    Text(b.freeText, style = QsTheme.type.bodyStrong.copy(fontFeatureSettings = TabularNumbers), color = if (b.over) c.warning else c.ink)
                } else {
                    // Counts to the amount when the card shows and when it changes.
                    CountUpText(
                        free,
                        b.freeText,
                        format = { it.formatSigned() },
                        style = QsTheme.type.bodyStrong.copy(fontFeatureSettings = TabularNumbers),
                        color = if (b.over) c.warning else c.ink,
                    )
                }
                if (item.peekable) Spacer(Modifier.width(48.dp))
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
