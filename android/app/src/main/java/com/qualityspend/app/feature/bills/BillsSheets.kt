package com.qualityspend.app.feature.bills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.NewLabelSheet
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.BILL_LABEL_MAX
import com.qualityspend.shared.display.BillLabelChoices
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.model.BillKind

/**
 * Bills' one open sheet: what opened over the card's sheet, else the card's, else the walkthrough the first time.
 * [snackbar] shows messages over it. [asSheet] false: inline, for snapshots.
 */
@Composable
fun BillsSheets(state: BillsUiState, onAction: (BillsAction) -> Unit, asSheet: Boolean = true, snackbar: SnackbarHostState? = null) {
    val sheet = state.sheet
    when (val over = state.over) {
        BillsOver.LabelPicker -> if (sheet != null && state.labelChoices != null) LabelPickerSheet(sheet, state.labelChoices, onAction, asSheet, snackbar)
        is BillsOver.NewLabel -> NewLabelSheet(
            over.text,
            onText = { onAction(BillsAction.EditNewLabel(it)) },
            onSave = { onAction(BillsAction.SaveNewLabel) },
            onDismiss = { onAction(BillsAction.DismissOver) },
            asSheet = asSheet,
            saving = sheet?.labelSave != null,
            savingText = stringResource(R.string.bills_creating),
            snackbar = snackbar,
            maxLength = BILL_LABEL_MAX,
        )
        is BillsOver.Rename -> RenameSheet(over, onAction, asSheet, snackbar)
        is BillsOver.Add -> AddSheet(over, onAction, asSheet, snackbar)
        is BillsOver.Hint -> HintSheet(over.about, state.sections.hintShowSuggestions, onAction, asSheet)
        BillsOver.Guide -> BillsGuide({ onAction(BillsAction.CloseGuide) }, asSheet)
        null -> when {
            sheet?.setup != null && state.labelChoices != null -> SetupSheet(sheet, state.labelChoices, onAction, asSheet, snackbar)
            sheet != null -> BillSheet(sheet, onAction, asSheet, snackbar)
            state.guideDue -> BillsGuide({ onAction(BillsAction.CloseGuide) }, asSheet)
        }
    }
}

/** Right after Add: pick the label that fills in the card. Choosing one saves it and closes the sheet. */
@Composable
private fun SetupSheet(sheet: BillSheetState, choices: BillLabelChoices, onAction: (BillsAction) -> Unit, asSheet: Boolean, snackbar: SnackbarHostState?) {
    FeatureSheet(
        title = sheet.name,
        subtitle = sheet.subtitle,
        onDismiss = { onAction(BillsAction.DismissSheet) },
        asSheet = asSheet,
        snackbar = snackbar,
        footer = {
            QsSecondaryButton(stringResource(R.string.bills_not_now), { onAction(BillsAction.DismissSheet) }, Modifier.fillMaxWidth())
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.bills_setup_help), style = QsTheme.type.small, color = QsTheme.colors.ink)
            BillLabelChoicesView(choices, sheet.labelSave, onAction)
        }
    }
}

/** The Label row of a card's sheet: the same choices, with "None" first. */
@Composable
private fun LabelPickerSheet(sheet: BillSheetState, choices: BillLabelChoices, onAction: (BillsAction) -> Unit, asSheet: Boolean, snackbar: SnackbarHostState?) {
    FeatureSheet(
        title = stringResource(R.string.bills_label_for, sheet.name),
        onDismiss = { onAction(BillsAction.DismissOver) },
        asSheet = asSheet,
        snackbar = snackbar,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (sheet.labelName != null) HelperText(stringResource(R.string.bills_label_change_help))
            BillLabelChoicesView(choices, sheet.labelSave, onAction, offerNone = true)
        }
    }
}

/** The Create or Use button over the person's labels. One that fills in another card is shown as in use. */
@Composable
private fun BillLabelChoicesView(choices: BillLabelChoices, saving: LabelSave?, onAction: (BillsAction) -> Unit, offerNone: Boolean = false) {
    choices.suggested?.let { s ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            QsPrimaryButton(
                s.button,
                onClick = { onAction(s.labelId?.let(BillsAction::PickLabel) ?: BillsAction.CreateLabel(s.name)) },
                loading = saving != null,
                loadingText = stringResource(if (saving == LabelSave.Saving) R.string.bills_saving else R.string.bills_creating),
                modifier = Modifier.fillMaxWidth(),
            )
            s.helper?.let { HelperText(it) }
        }
    }
    val inUse = stringResource(R.string.bills_label_in_use)
    // The one on the button isn't offered twice.
    val options = choices.options.filter { it.labelId != choices.suggested?.labelId }
    val taken = options.filter { it.inUse }.map { it.labelId }.toSet()
    val spoken = options.associate { it.labelId to it.accessibilityText }
    val none = PickerOption<String?>(null, stringResource(R.string.bills_no_label), selected = choices.options.none { it.current })
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (choices.suggested != null && options.isNotEmpty()) SectionHeader(stringResource(R.string.bills_labels_have))
        PickerList(
            (if (offerNone) listOf(none) else emptyList()) + options.map { PickerOption<String?>(it.labelId, it.name, selected = it.current, subtitle = it.subtitle) },
            onPick = { onAction(BillsAction.PickLabel(it.id)) },
            takenText = { if (it.id in taken) inUse else null },
            spoken = { spoken[it.id] },
            footer = {
                NavigationRow(
                    stringResource(R.string.bills_new_label), { onAction(BillsAction.OpenNewLabel) },
                    icon = QsIcons.Plus, accent = true, showChevron = false,
                )
            },
        )
    }
}

@Composable
private fun FieldProblem.text(): String = when (this) {
    FieldProblem.BadName -> stringResource(R.string.bills_name_error)
    is FieldProblem.Server -> message
}

@Composable
private fun RenameSheet(form: BillsOver.Rename, onAction: (BillsAction) -> Unit, asSheet: Boolean, snackbar: SnackbarHostState?) {
    FeatureSheet(
        title = BillsText.renameTitle(form.cardName),
        onDismiss = { onAction(BillsAction.DismissOver) },
        asSheet = asSheet,
        snackbar = snackbar,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.bills_save), { onAction(BillsAction.SaveRename) },
                loading = form.saving, loadingText = stringResource(R.string.bills_saving), modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        QsTextField(
            value = form.text,
            onValueChange = { onAction(BillsAction.EditRename(it)) },
            label = stringResource(R.string.bills_name),
            capitalization = KeyboardCapitalization.Words,
            error = form.error?.text(),
            onImeAction = { onAction(BillsAction.SaveRename) },
            autoFocus = asSheet,
        )
    }
}

/** "Add a bill" (a name) and "Add withholding" (a name and this month's amount). */
@Composable
private fun AddSheet(form: BillsOver.Add, onAction: (BillsAction) -> Unit, asSheet: Boolean, snackbar: SnackbarHostState?) {
    val withholding = form.kind == BillKind.Withholding
    val save = { onAction(BillsAction.SaveAdd) }
    FeatureSheet(
        title = stringResource(if (withholding) R.string.bills_add_withholding else R.string.bills_add_bill),
        onDismiss = { onAction(BillsAction.DismissOver) },
        asSheet = asSheet,
        snackbar = snackbar,
        footer = {
            QsPrimaryButton(
                stringResource(if (withholding) R.string.bills_add else R.string.bills_add_bill_save), save,
                loading = form.saving, loadingText = stringResource(R.string.bills_adding), modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            QsTextField(
                value = form.name,
                onValueChange = { onAction(BillsAction.EditAddName(it)) },
                label = stringResource(if (withholding) R.string.bills_name else R.string.bills_bill_name),
                placeholder = stringResource(if (withholding) R.string.bills_withholding_placeholder else R.string.bills_bill_name_placeholder),
                capitalization = KeyboardCapitalization.Words,
                error = form.nameError?.text(),
                imeAction = if (withholding) ImeAction.Next else ImeAction.Done,
                onImeAction = { if (!withholding) save() },
                autoFocus = asSheet,
            )
            if (withholding) {
                QsTextField(
                    value = form.amount,
                    onValueChange = { onAction(BillsAction.EditAddAmount(it)) },
                    label = BillsText.amountField(form.month),
                    prefix = "$",
                    numeric = true,
                    error = if (form.amountError) stringResource(R.string.bills_amount_error) else null,
                    onImeAction = save,
                )
                HelperText(stringResource(R.string.bills_amount_help))
            }
        }
    }
}

/** What an ⓘ opens. The one for bill cards leads on to the walkthrough, and brings hidden suggestions back. */
@Composable
private fun HintSheet(about: BillsHint, canShowSuggestions: Boolean, onAction: (BillsAction) -> Unit, asSheet: Boolean) {
    val hint = BillsText.hint(about)
    FeatureSheet(title = hint.title, onDismiss = { onAction(BillsAction.DismissOver) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            hint.paragraphs.forEach { Text(it, style = QsTheme.type.small, color = QsTheme.colors.ink) }
            if (about == BillsHint.Cards) {
                QsListCard {
                    NavigationRow(BillsText.GUIDE_TITLE, { onAction(BillsAction.OpenGuide) }, icon = QsIcons.Note)
                    if (canShowSuggestions) {
                        QsDivider()
                        NavigationRow(stringResource(R.string.bills_show_suggestions), { onAction(BillsAction.ShowSuggestions) }, icon = QsIcons.Eye, showChevron = false)
                    }
                }
            }
        }
    }
}
