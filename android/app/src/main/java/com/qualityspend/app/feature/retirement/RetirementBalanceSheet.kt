package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsCheckboxRow
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.RetirementAccountSection
import com.qualityspend.shared.display.RetirementBalanceOrder
import com.qualityspend.shared.display.RetirementBalanceSheet
import com.qualityspend.shared.display.RetirementBalanceTotal
import com.qualityspend.shared.display.RetirementPausedView
import com.qualityspend.shared.display.RetirementSheetUi

/**
 * A person's Balance sheet (design/retirement-balances/plan.md §3.2), drawn from shared [RetirementBalanceSheet]:
 * - Typed: the field first with the keyboard up, the accounts to tick below it, Save.
 * - Released: the one-time note, then the accounts, then "Or type it in" (keyboard down).
 * - Linked: the read-only total, the accounts (ticks save; no Save).
 * - Paused: why (re-auth: the warning line, body and Fix), the prefilled field, "A newer sync replaces this.", the accounts.
 * - Member: no ticks (plain rows) and no Fix; the field and Save stay.
 * The editor always shows real amounts (Hide balances doesn't mask it). [snackbar] shows a tick's result over the sheet.
 */
@Composable
internal fun RetirementBalanceSheetContent(
    sheet: RetirementSheetUi.Balance,
    model: RetirementBalanceSheet?,
    onAction: (RetirementAction) -> Unit,
    asSheet: Boolean,
    fixPreparing: Boolean = false,
    snackbar: SnackbarHostState? = null,
) {
    val save = { onAction(RetirementAction.SaveBalance) }
    FeatureSheet(
        title = model?.title ?: sheet.title,
        subtitle = model?.subtitle ?: sheet.subtitle,
        onDismiss = { onAction(RetirementAction.CloseSheet) },
        asSheet = asSheet,
        snackbar = snackbar,
        footer = if (model?.showSave == false) null else {
            { QsPrimaryButton(stringResource(R.string.common_save), save, Modifier.fillMaxWidth()) }
        },
    ) {
        if (model == null) {
            // Not loaded yet: today's typed sheet.
            BalanceField(stringResource(R.string.retirement_balance_label), sheet, null, onAction, asSheet, focus = true)
            return@FeatureSheet
        }
        val toggle = { accountId: String, checked: Boolean -> onAction(RetirementAction.ToggleAccount(accountId, checked)) }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            model.note?.let { InfoNote(it, QsIcons.Info) }
            model.paused?.let { PausedBlock(it, fixPreparing) { onAction(RetirementAction.FixConnection(it.itemId)) } }
            val total = model.total
            val label = model.fieldLabel
            val field = @Composable {
                if (label != null) BalanceField(label, sheet, model.fieldHelper, onAction, asSheet, focus = model.focusField)
            }
            when {
                total != null -> {
                    RetirementTotalCard(total, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    RetirementAccountSections(model.sections, toggle)
                }
                model.order == RetirementBalanceOrder.AccountsFirst -> {
                    RetirementAccountSections(model.sections, toggle)
                    field()
                }
                else -> {
                    field()
                    RetirementAccountSections(model.sections, toggle)
                }
            }
            model.helper?.let { HelperText(it) }
        }
    }
}

@Composable
private fun BalanceField(
    label: String,
    sheet: RetirementSheetUi.Balance,
    helper: String?,
    onAction: (RetirementAction) -> Unit,
    asSheet: Boolean,
    focus: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel(label)
        // Fewest taps: the keypad is up as soon as a typed person's sheet opens; never over accounts that come first.
        RetirementBalanceField(
            sheet.text, { onAction(RetirementAction.BalanceText(it)) }, sheet.error,
            onDone = { onAction(RetirementAction.SaveBalance) }, showFocused = !asSheet && focus, autoFocus = asSheet && focus,
        )
        helper?.let { HelperText(it) }
    }
}

/**
 * Why a linked balance isn't syncing. Re-auth: the warning status line (icon + words; the only warning color here), the
 * muted body and, for the owner, "Fix Fidelity" (full width at 1.5×). Other reasons: one muted note.
 */
@Composable
private fun PausedBlock(paused: RetirementPausedView, preparing: Boolean, onFix: () -> Unit) {
    if (!paused.isReauth) {
        InfoNote(paused.title, if (paused.hiddenIcon) QsIcons.EyeOff else QsIcons.Info, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        return
    }
    QsCard(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ConnectionStatusText(ConnectionState.NeedsReauth, label = paused.title)
            paused.body?.let { Text(it, style = QsTheme.type.caption, color = QsTheme.colors.muted) }
            paused.fixLabel?.let { fix ->
                QsSecondaryButton(
                    fix, onFix,
                    modifier = Modifier.padding(top = 8.dp).then(if (isLargeFontScale()) Modifier.fillMaxWidth() else Modifier),
                    emphasis = true,
                    loading = preparing,
                    loadingText = stringResource(R.string.accounts_opening_plaid),
                )
            }
        }
    }
}

/** "Balance today / From 2 accounts   $1,007,700.58": read-only (Linked, and the wizard with ticks). Wraps at 1.5×. */
@Composable
internal fun RetirementTotalCard(total: RetirementBalanceTotal, modifier: Modifier = Modifier) {
    QsCard(modifier) {
        AtRow(total.label, total.detail, total.amount, total.spoken)
    }
}

/**
 * Each group's header and its accounts as checkbox rows with amounts ([onToggle] with the new state). A row that
 * isn't checkable (a member's) is plain; another person's account offers "Move to Matt" to TalkBack.
 */
@Composable
internal fun RetirementAccountSections(sections: List<RetirementAccountSection>, onToggle: (accountId: String, checked: Boolean) -> Unit) {
    sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionHeader(section.header)
            QsListCard(section.rows) { row ->
                QsCheckboxRow(
                    text = row.title,
                    checked = row.checked,
                    onCheckedChange = if (row.checkable) { checked -> onToggle(row.accountId, checked) } else null,
                    description = row.subtitle,
                    amount = row.amount,
                    inCard = true,
                    accessibilityLabel = row.spoken,
                    customActions = row.moveAction?.let { listOf(CustomAccessibilityAction(it) { onToggle(row.accountId, true); true }) }.orEmpty(),
                )
            }
        }
    }
}
