package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.FieldError
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.MonthGridPicker
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsStepper
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import kotlinx.datetime.YearMonth

/*
 * One control per answer about a person, shared by person settings' editors (Phase 3) and the Add person wizard's
 * steps (Phase 4). Copy rule: the person's name appears only in the sheet or step title, never in these.
 */

/** The person's name (wizard step 1; the Name editor). */
@Composable
fun RetirementNameField(text: String, onChange: (String) -> Unit, error: UiText?, modifier: Modifier = Modifier, onDone: () -> Unit = {}, showFocused: Boolean = false) {
    QsTextField(
        value = text,
        onValueChange = onChange,
        label = stringResource(R.string.retirement_name),
        modifier = modifier.fillMaxWidth(),
        error = error?.asString(),
        capitalization = KeyboardCapitalization.Words,
        autoCorrect = false,
        imeAction = ImeAction.Done,
        onImeAction = onDone,
        showFocused = showFocused,
    )
}

/**
 * Birth month and year: the month grid, months outside [earliest]..[latest] off. Tapping a month picks it. The grid opens
 * on [initialYear] (the wizard passes a year near a typical age, so nothing picked doesn't mean 20+ taps back).
 */
@Composable
fun RetirementBirthField(
    selected: YearMonth?,
    earliest: YearMonth,
    latest: YearMonth,
    onPick: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
    initialYear: Int = selected?.year ?: latest.year,
) {
    MonthGridPicker(
        selected = selected,
        onPick = onPick,
        modifier = modifier,
        initialYear = initialYear,
        isEnabled = { it in earliest..latest },
    )
}

/**
 * Withdrawals would start before the stop month: the reason (ink + warning icon; orange is reserved) and the one-tap
 * "Start at 62" fix.
 */
@Composable
fun RetirementWithdrawalFix(text: String, button: String, onFix: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldError(text)
        QsSecondaryButton(button, onFix, emphasis = true, size = QsButtonSize.Small)
    }
}

/** The balance today: "$" + amount (cents allowed). */
@Composable
fun RetirementBalanceField(
    text: String,
    onChange: (String) -> Unit,
    error: UiText?,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {},
    showFocused: Boolean = false,
    autoFocus: Boolean = false,
) {
    QsTextField(
        value = text,
        onValueChange = onChange,
        label = stringResource(R.string.retirement_balance_field),
        modifier = modifier.fillMaxWidth(),
        prefix = "$",
        numeric = true,
        showLabel = false,
        error = error?.asString(),
        onImeAction = onDone,
        showFocused = showFocused,
        autoFocus = autoFocus,
    )
}

/** Salary, what the person puts in, the employer match (and its cap) and a pension, with the live yearly sum. */
@Composable
fun RetirementPayFields(form: RetirementPayForm, summary: String?, onChange: (RetirementPayForm) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QsTextField(
            value = form.salaryText,
            onValueChange = { onChange(form.copy(salaryText = it, salaryError = null)) },
            label = stringResource(R.string.retirement_salary),
            prefix = "$",
            numeric = true,
            error = form.salaryError,
            imeAction = ImeAction.Next,
        )
        Column {
            KindRow(
                R.string.retirement_puts_in, R.string.retirement_of_pay, R.string.retirement_puts_in_percent,
                form.contributionKind, form.contributionText, form.contributionAmountText, form.contributionError,
                onKind = { onChange(form.copy(contributionKind = it, contributionError = null)) },
                onPercent = { onChange(form.copy(contributionText = it, contributionError = null)) },
                onAmount = { onChange(form.copy(contributionAmountText = it, contributionError = null)) },
            )
            QsDivider()
            KindRow(
                R.string.retirement_employer_adds, R.string.retirement_of_contribution, R.string.retirement_match_percent,
                form.matchKind, form.matchText, form.matchAmountText, form.matchError,
                onKind = { onChange(form.copy(matchKind = it, matchError = null, matchUpToError = null)) },
                onPercent = { onChange(form.copy(matchText = it, matchError = null)) },
                onAmount = { onChange(form.copy(matchAmountText = it, matchError = null)) },
            )
            // A monthly amount from the employer has no cap: "Match stops at" only shows for a percent match.
            if (form.showsMatchCap) {
                QsDivider()
                PercentRow(R.string.retirement_match_stops_at, R.string.retirement_of_pay, form.matchUpToText, form.matchUpToError) {
                    onChange(form.copy(matchUpToText = it, matchUpToError = null))
                }
            }
            QsDivider()
            PercentRow(R.string.retirement_pension, R.string.retirement_of_pay_optional, form.pensionText, form.pensionError) {
                onChange(form.copy(pensionText = it, pensionError = null))
            }
        }
        summary?.let { InfoNote(it, QsIcons.Calendar) }
    }
}

/**
 * "Puts in" / "Employer adds": a percent or a fixed amount each month, picked with two chips under the field (each tap
 * switches; the other value stays typed, so switching back loses nothing).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindRow(
    title: Int,
    percentSub: Int,
    percentChip: Int,
    kind: ContributionKind,
    percentText: String,
    amountText: String,
    error: String?,
    onKind: (ContributionKind) -> Unit,
    onPercent: (String) -> Unit,
    onAmount: (String) -> Unit,
) {
    Column(Modifier.padding(bottom = 8.dp)) {
        when (kind) {
            ContributionKind.Amount -> InputRow(title, R.string.retirement_a_month, amountText, error, unit = FieldUnit.Dollars, onChange = onAmount)
            ContributionKind.Percent -> InputRow(title, percentSub, percentText, error, onChange = onPercent)
        }
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ContributionKind.Percent to percentChip, ContributionKind.Amount to R.string.retirement_puts_in_amount).forEach { (k, label) ->
                QsFilterChip(stringResource(label), selected = kind == k, onClick = { if (kind != k) onKind(k) }, role = Role.RadioButton)
            }
        }
    }
}

private enum class FieldUnit { Percent, Dollars }

@Composable
private fun PercentRow(label: Int, sub: Int, text: String, error: String?, onChange: (String) -> Unit) =
    InputRow(label, sub, text, error, FieldUnit.Percent, onChange)

/** A titled row with a narrow number field: "%" after it, or "$" inside it. */
@Composable
private fun InputRow(label: Int, sub: Int, text: String, error: String?, unit: FieldUnit = FieldUnit.Percent, onChange: (String) -> Unit) {
    val c = QsTheme.colors
    val title = stringResource(label)
    val subtitle = stringResource(sub)
    val dollars = unit == FieldUnit.Dollars
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(subtitle, style = QsTheme.type.caption, color = c.muted)
            }
            QsTextField(
                value = text,
                onValueChange = onChange,
                label = if (dollars) "$title, dollars $subtitle" else "$title, $subtitle, percent",
                modifier = Modifier.width(if (dollars) (if (isLargeFontScale()) 152.dp else 120.dp) else if (isLargeFontScale()) 112.dp else 88.dp),
                prefix = if (dollars) "$" else null,
                numeric = true,
                showLabel = false,
                error = error,
                showErrorText = false,
                imeAction = ImeAction.Next,
                keyboardType = KeyboardType.Decimal,
            )
            if (!dollars) Text("%", style = QsTheme.type.body, color = c.muted)
        }
        error?.let { FieldError(it) }
    }
}

/**
 * The stop month: the month grid ([earliest]..[latest]: from this month to when withdrawals start), the latest month's
 * note and "Work longer: start withdrawals at 61" (one tap moves the withdrawal age, so later months open up).
 */
@Composable
fun RetirementStopField(
    selected: YearMonth,
    earliest: YearMonth,
    latest: YearMonth,
    shownYear: Int,
    latestText: String,
    workLongerText: String?,
    onPick: (YearMonth) -> Unit,
    onWorkLonger: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MonthGridPicker(selected = selected, onPick = onPick, initialYear = shownYear, isEnabled = { it in earliest..latest })
        Text(latestText, style = QsTheme.type.caption, color = QsTheme.colors.muted, modifier = Modifier.padding(top = 4.dp))
        if (workLongerText != null) {
            QsTextButton(workLongerText, onWorkLonger, modifier = Modifier.offset(x = (-12).dp))
        }
    }
}

/** "Age  [−] 60 [+]" with when withdrawals start under it ("Jul 2041, at 60"). Each tap saves. */
@Composable
fun RetirementWithdrawalAgeField(
    age: Int,
    startText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    StepperRow(
        title = stringResource(R.string.retirement_age),
        subtitle = startText,
        value = age.toString(),
        valueDescription = stringResource(R.string.retirement_age_value, age),
        canDecrease = canDecrease,
        canIncrease = canIncrease,
        onStep = onStep,
        modifier = modifier,
    )
}

/** How long the money lasts: 25 / 30 / 35 / 40 years (tap = choose) and a stepper for any number. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RetirementYearsField(
    years: Int,
    presets: List<Int>,
    untilText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onSet: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { n ->
                QsFilterChip(RetirementDisplay.yearsShort(n), selected = n == years, onClick = { onSet(n) }, role = Role.RadioButton)
            }
        }
        StepperRow(
            title = stringResource(R.string.retirement_years_any),
            subtitle = untilText,
            value = RetirementDisplay.yearsShort(years),
            valueDescription = pluralStringResource(R.plurals.retirement_years_count, years, years),
            canDecrease = canDecrease,
            canIncrease = canIncrease,
            onStep = { onSet(years + it) },
        )
    }
}

@Composable
private fun StepperRow(
    title: String,
    subtitle: String,
    value: String,
    valueDescription: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    val stepper = @Composable {
        QsStepper(
            value = value,
            label = title,
            onDecrement = { onStep(-1) },
            onIncrement = { onStep(1) },
            canDecrement = canDecrease,
            canIncrement = canIncrease,
            valueDescription = valueDescription,
        )
    }
    val labels = @Composable { m: Modifier ->
        Column(m.semantics(mergeDescendants = true) {}) {
            Text(title, style = QsTheme.type.bodyMedium, color = c.ink)
            Text(subtitle, style = QsTheme.type.caption, color = c.muted)
        }
    }
    if (isLargeFontScale()) {
        Column(modifier.fillMaxWidth().heightIn(min = 64.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            labels(Modifier)
            stepper()
        }
    } else {
        Row(modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels(Modifier.weight(1f))
            stepper()
        }
    }
}
