package com.qualityspend.app.feature.retirement.wizard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.shared.display.RetirementWizardContent
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.retirement.RetirementAccountSections
import com.qualityspend.app.feature.retirement.RetirementBalanceField
import com.qualityspend.app.feature.retirement.RetirementTotalCard
import com.qualityspend.shared.display.RetirementBalanceDisplay
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.app.feature.retirement.RetirementBirthField
import com.qualityspend.app.feature.retirement.RetirementNameField
import com.qualityspend.app.feature.retirement.RetirementPayFields
import com.qualityspend.app.feature.retirement.RetirementWithdrawalAgeField
import com.qualityspend.app.feature.retirement.RetirementWithdrawalFix
import com.qualityspend.app.feature.retirement.RetirementYearsField
import com.qualityspend.app.ui.designsystem.components.FieldError
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.MonthGridPicker
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsStepProgress
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import kotlinx.datetime.YearMonth
import org.koin.compose.viewmodel.koinViewModel

// ---- Route (stateful) ----

/**
 * Add person (AddRetirementPersonRoute). [onClose] leaves without saving (Close on step 1, or system back there);
 * [onSaved] returns to Retirement once the person is created.
 */
@Composable
fun AddRetirementPersonRoute(onClose: () -> Unit, onSaved: (notice: RetirementLinkOutcome?) -> Unit, vm: AddRetirementPersonViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = vm::onMessageShown)
    // Retirement shows the notice once it's on screen (this screen is gone by then).
    LaunchedEffect(state.done) { if (state.done) onSaved(state.notice) }
    // System back goes a step back; on step 1 it leaves (the default).
    BackHandler(enabled = !state.closes) { vm.onAction(RetirementWizardAction.Back) }
    AddRetirementPersonScreen(state, onAction = { action ->
        if (action == RetirementWizardAction.Back && state.closes) onClose() else vm.onAction(action)
    })
}

// ---- Screen (stateless) ----

/**
 * One question per step: "Add a person" with "Step 2 of 5" and the progress bar, the step's question (the only place the
 * name appears), its control, and Next (Save on the review) pinned at the bottom.
 */
@Composable
fun AddRetirementPersonScreen(
    state: AddRetirementPersonUiState,
    onAction: (RetirementWizardAction) -> Unit,
    modifier: Modifier = Modifier,
    /** Snapshots: draw the balance field focused (no real focus or keyboard). */
    showFocused: Boolean = false,
) {
    val c = QsTheme.colors
    Column(modifier.fillMaxSize().background(c.ground).imePadding()) {
        QsTopBar(
            title = stringResource(R.string.retirement_wizard_title),
            onBack = { onAction(RetirementWizardAction.Back) },
            backLabel = stringResource(if (state.closes) R.string.retirement_wizard_close else R.string.common_back),
            backIcon = if (state.closes) QsIcons.Close else QsIcons.ChevronLeft,
            actions = { Text(state.view.stepLabel, style = QsTheme.type.caption, color = c.muted) },
        )
        QsStepProgress(
            done = minOf(state.step.number, RetirementWizardStep.COUNT),
            total = RetirementWizardStep.COUNT,
            modifier = Modifier.padding(horizontal = QsTheme.spacing.gutter),
        )
        // Each step starts at the top.
        val scroll = key(state.step) { rememberScrollState() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(state.view.title, style = QsTheme.type.detailTitle, color = c.ink, modifier = Modifier.semantics { heading() })
            StepContent(state.content, onAction, showFocused)
        }
        QsBottomActionBar(Modifier.navigationBarsPadding()) {
            QsPrimaryButton(
                text = state.view.primary,
                onClick = { onAction(RetirementWizardAction.Next) },
                modifier = Modifier.fillMaxWidth(),
                enabled = state.view.primaryEnabled,
                loading = state.saving,
                loadingText = stringResource(R.string.retirement_wizard_saving),
            )
        }
    }
}

@Composable
private fun ColumnScope.StepContent(content: RetirementWizardContent, onAction: (RetirementWizardAction) -> Unit, showFocused: Boolean) {
    val c = QsTheme.colors
    when (content) {
        is RetirementWizardContent.Who -> {
            RetirementNameField(content.name, { onAction(RetirementWizardAction.NameText(it)) }, content.nameError)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldLabel(stringResource(R.string.retirement_wizard_birth_label))
                RetirementBirthField(
                    selected = content.birth,
                    earliest = content.earliest,
                    latest = content.latest,
                    onPick = { onAction(RetirementWizardAction.PickBirth(it)) },
                    initialYear = content.startYear,
                )
                content.birthError?.let { FieldError(it) }
                Text(content.help, style = QsTheme.type.caption, color = c.muted)
            }
        }

        is RetirementWizardContent.Pay -> RetirementPayFields(content.form, content.summary, { onAction(RetirementWizardAction.PayChange(it)) })

        is RetirementWizardContent.Balance -> if (content.accountsFirst) {
            // The owner with accounts to offer (plan §3.3): the accounts first, keyboard down; any tick swaps the field
            // for the read-only total.
            Text(content.body.orEmpty(), style = QsTheme.type.body, color = c.muted)
            RetirementAccountSections(content.sections) { accountId, _ -> onAction(RetirementWizardAction.ToggleAccount(accountId)) }
            val total = content.total
            if (total != null) {
                RetirementTotalCard(total)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FieldLabel(RetirementBalanceDisplay.OR_TYPE_LABEL)
                    RetirementBalanceField(
                        content.text,
                        { onAction(RetirementWizardAction.BalanceText(it)) },
                        content.error,
                        onDone = { onAction(RetirementWizardAction.Next) },
                    )
                }
            }
        } else {
            Text(stringResource(R.string.retirement_wizard_balance_help), style = QsTheme.type.body, color = c.muted)
            // Fewest taps: the keypad is up as soon as the step opens.
            RetirementBalanceField(
                content.text,
                { onAction(RetirementWizardAction.BalanceText(it)) },
                content.error,
                onDone = { onAction(RetirementWizardAction.Next) },
                showFocused = showFocused,
                autoFocus = !showFocused,
            )
        }

        is RetirementWizardContent.Dates -> {
            MonthGridPicker(
                selected = content.stop,
                onPick = { onAction(RetirementWizardAction.PickStop(it)) },
                initialYear = content.stop.year,
                isEnabled = { it in content.earliest..content.latest },
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel(stringResource(R.string.retirement_withdrawals_start_at))
                RetirementWithdrawalAgeField(
                    content.age, content.startText, content.canDecrease, content.canIncrease,
                    { onAction(RetirementWizardAction.StepWithdrawalAge(it)) },
                )
            }
            val fix = content.fix
            if (fix != null) {
                RetirementWithdrawalFix(fix.text, fix.button, { onAction(RetirementWizardAction.FixWithdrawalAge) })
            } else {
                content.summary?.let { InfoNote(it, QsIcons.Calendar) }
            }
        }

        is RetirementWizardContent.Years -> RetirementYearsField(
            content.years, content.presets, content.untilText, content.canDecrease, content.canIncrease,
            { onAction(RetirementWizardAction.SetYears(it)) },
        )

        is RetirementWizardContent.Review -> {
            val edit = stringResource(R.string.retirement_wizard_edit)
            QsListCard(content.rows) { row ->
                NavigationRow(
                    title = row.title,
                    subtitle = row.value,
                    onClick = { onAction(RetirementWizardAction.GoTo(row.step)) },
                    trailingIcon = QsIcons.Edit,
                    onClickLabel = edit,
                )
            }
            QsCard(background = c.accentSoft) {
                Text(emphasized(content.projection, content.emphasis), style = QsTheme.type.body, color = c.ink)
            }
        }
    }
}

/** [text] with each of [bold] in semibold; "$4,402/mo" never breaks after the slash. */
private fun emphasized(text: String, bold: List<String>): AnnotatedString = buildAnnotatedString {
    fun keep(s: String) = s.replace("/", "/$WORD_JOINER")
    val shown = keep(text)
    append(shown)
    bold.map(::keep).forEach { part ->
        val at = shown.indexOf(part)
        if (at >= 0) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), at, at + part.length)
    }
}

private const val WORD_JOINER = '\u2060'

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun AddRetirementPersonPreview() {
    val local = AddPersonLocal(RetirementWizardAnswers(step = RetirementWizardStep.Dates, name = "Kelly", birth = YearMonth(1981, 7), stop = YearMonth(2037, 7)))
    QualitySpendTheme { AddRetirementPersonScreen(addRetirementPersonUiState(local, RetirementSettings(), YearMonth(2026, 12)), {}) }
}
