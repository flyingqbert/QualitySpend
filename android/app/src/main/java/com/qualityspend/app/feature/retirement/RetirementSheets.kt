package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Whichever Retirement sheet is open (one at a time). Tap-save editors (birth, stop month, withdrawal age, years) save
 * on each tap; typed ones (balance, name, pay, a typed tax rate) have Save. [asSheet] = false renders inline for
 * previews and Paparazzi.
 */
@Composable
fun RetirementSheetContent(sheet: RetirementSheetUi, onAction: (RetirementAction) -> Unit, asSheet: Boolean = true) {
    val close = { onAction(RetirementAction.CloseSheet) }
    when (sheet) {
        is RetirementSheetUi.Balance -> FeatureSheet(
            title = sheet.title.asString(),
            subtitle = sheet.subtitle.asString(),
            onDismiss = close,
            asSheet = asSheet,
            footer = { SaveButton { onAction(RetirementAction.SaveBalance) } },
        ) {
            Text(stringResource(R.string.retirement_balance_label), style = QsTheme.type.caption, color = QsTheme.colors.muted)
            // Fewest taps: the keypad is up as soon as the sheet opens.
            RetirementBalanceField(
                sheet.text, { onAction(RetirementAction.BalanceText(it)) }, sheet.error,
                onDone = { onAction(RetirementAction.SaveBalance) }, showFocused = !asSheet, autoFocus = asSheet,
            )
        }

        is RetirementSheetUi.Settings -> FeatureSheet(title = sheet.title.asString(), onDismiss = close, asSheet = asSheet) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QsListCard(sheet.rows) { row ->
                    val title = row.title.asString()
                    val value = row.value.asString()
                    // Hide balances: the Balance / Pay rows have a spoken value from shared ("hidden", never the bullets).
                    val spoken = row.spokenValue?.asString()
                    NavigationRow(
                        title = title,
                        subtitle = value,
                        onClick = { onAction(RetirementAction.OpenField(sheet.personId, row.field)) },
                        modifier = if (spoken != null) Modifier.semantics { contentDescription = "$title, $spoken" } else Modifier,
                    )
                }
                QsListCard {
                    NavigationRow(
                        title = stringResource(R.string.retirement_delete_person),
                        onClick = { onAction(RetirementAction.AskDelete) },
                        destructive = true,
                        showChevron = false,
                    )
                }
            }
        }

        is RetirementSheetUi.Name -> FeatureSheet(
            title = stringResource(R.string.retirement_name),
            onDismiss = close,
            asSheet = asSheet,
            footer = { SaveButton { onAction(RetirementAction.SaveName) } },
        ) {
            RetirementNameField(sheet.text, { onAction(RetirementAction.NameText(it)) }, sheet.error, onDone = { onAction(RetirementAction.SaveName) })
        }

        is RetirementSheetUi.Birth -> FeatureSheet(title = sheet.title.asString(), subtitle = sheet.subtitle.asString(), onDismiss = close, asSheet = asSheet) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RetirementBirthField(sheet.selected, sheet.earliest, sheet.latest, { onAction(RetirementAction.PickBirth(it)) })
                sheet.fix?.let { RetirementWithdrawalFix(it.text, it.button, { onAction(RetirementAction.FixWithdrawalAge) }) }
            }
        }

        is RetirementSheetUi.Pay -> FeatureSheet(
            title = stringResource(R.string.retirement_pay),
            onDismiss = close,
            asSheet = asSheet,
            footer = { SaveButton { onAction(RetirementAction.SavePay) } },
        ) {
            RetirementPayFields(sheet.form, sheet.summary, { onAction(RetirementAction.PayChange(it)) }, Modifier.verticalScroll(rememberScrollState()))
        }

        is RetirementSheetUi.Stop -> FeatureSheet(title = sheet.title.asString(), subtitle = sheet.subtitle.asString(), onDismiss = close, asSheet = asSheet) {
            RetirementStopField(
                selected = sheet.selected,
                earliest = sheet.earliest,
                latest = sheet.latest,
                shownYear = sheet.shownYear,
                latestText = sheet.latestText.asString(),
                workLongerText = sheet.workLongerText?.asString(),
                onPick = { onAction(RetirementAction.PickStop(it)) },
                onWorkLonger = { onAction(RetirementAction.WorkLonger) },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }

        is RetirementSheetUi.WithdrawalAge -> FeatureSheet(
            title = stringResource(R.string.retirement_withdrawals_start_at),
            subtitle = stringResource(R.string.retirement_tapping_saves),
            onDismiss = close,
            asSheet = asSheet,
        ) {
            RetirementWithdrawalAgeField(
                sheet.age, sheet.startText.asString(), sheet.canDecrease, sheet.canIncrease, { onAction(RetirementAction.StepWithdrawalAge(it)) },
            )
            Text(sheet.footer.asString(), style = QsTheme.type.caption, color = QsTheme.colors.muted)
        }

        is RetirementSheetUi.Years -> FeatureSheet(
            title = stringResource(R.string.retirement_money_lasts),
            subtitle = stringResource(R.string.retirement_tapping_saves),
            onDismiss = close,
            asSheet = asSheet,
        ) {
            RetirementYearsField(
                sheet.years, sheet.presets, sheet.untilText.asString(), sheet.canDecrease, sheet.canIncrease, { onAction(RetirementAction.SetYears(it)) },
            )
        }

        is RetirementSheetUi.Tax -> TaxSheet(sheet, onAction, asSheet)

        is RetirementSheetUi.TaxOther -> FeatureSheet(
            title = stringResource(R.string.retirement_tax_title),
            subtitle = stringResource(R.string.retirement_tax_subtitle),
            onDismiss = close,
            asSheet = asSheet,
            footer = { SaveButton { onAction(RetirementAction.SaveTax) } },
        ) {
            QsTextField(
                value = sheet.text,
                onValueChange = { onAction(RetirementAction.TaxText(it)) },
                label = stringResource(R.string.retirement_tax_field),
                numeric = true,
                showLabel = false,
                error = sheet.error?.asString(),
                onImeAction = { onAction(RetirementAction.SaveTax) },
                showFocused = !asSheet,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaxSheet(sheet: RetirementSheetUi.Tax, onAction: (RetirementAction) -> Unit, asSheet: Boolean) {
    FeatureSheet(
        title = stringResource(R.string.retirement_tax_title),
        subtitle = stringResource(R.string.retirement_tax_subtitle),
        onDismiss = { onAction(RetirementAction.CloseSheet) },
        asSheet = asSheet,
    ) {
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sheet.presets.forEach { o ->
                QsFilterChip(o.text, selected = o.selected, onClick = { onAction(RetirementAction.PickTax(o.bp)) }, role = Role.RadioButton)
            }
            QsFilterChip(
                if (sheet.otherSelected) sheet.otherText else stringResource(R.string.retirement_tax_other),
                selected = sheet.otherSelected,
                onClick = { onAction(RetirementAction.TaxOther) },
                role = Role.RadioButton,
            )
        }
    }
}

@Composable
private fun SaveButton(onClick: () -> Unit) {
    QsPrimaryButton(stringResource(R.string.common_save), onClick, Modifier.fillMaxWidth())
}

/** "Delete Matt?" with the household consequence; the only danger-colored control. */
@Composable
fun RetirementDeleteDialog(model: DeleteModel, onAction: (RetirementAction) -> Unit, inline: Boolean = false) {
    QsConfirmDialog(
        title = model.title.asString(),
        body = model.body.asString(),
        confirmLabel = stringResource(R.string.retirement_delete),
        onConfirm = { onAction(RetirementAction.ConfirmDelete) },
        onDismiss = { onAction(RetirementAction.DismissDelete) },
        dismissLabel = stringResource(R.string.common_cancel),
        destructive = true,
        inline = inline,
    )
}
