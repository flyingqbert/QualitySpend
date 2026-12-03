package com.qualityspend.app.feature.categories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.model.BudgetInput
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.nameClash
import com.qualityspend.shared.model.Money

/** The New / Edit category form: name, monthly budget or "No budget (track only)", rollover. */
@Immutable
data class CategoryForm(
    val name: String = "",
    val budgetText: String = "",
    val noBudget: Boolean = false,
    val rollover: Boolean = false,
    val nameError: UiText? = null,
    val budgetError: UiText? = null,
    /** Server error (e.g. duplicate name) shown under the name. */
    val saving: Boolean = false,
    /** The category the name duplicates: offered as "Use Groceries" under the name error. */
    val existing: ExistingCategory? = null,
) {
    /** The primary button stays disabled while the name error stands (fix the name or use the existing one). */
    val canSubmit: Boolean get() = nameError == null

    /** The keyboard's Done saves like the button only when this is true; otherwise it just hides the keyboard. */
    val canSave: Boolean get() = canSubmit && validate().second != null

    companion object {
        fun from(c: Category) = CategoryForm(
            name = c.name,
            budgetText = c.monthlyBudget?.toPlainString().orEmpty(),
            noBudget = c.monthlyBudget == null,
            rollover = c.rollover,
        )
    }
}

/** An existing category the typed name collides with. */
@Immutable
data class ExistingCategory(val id: String, val name: String)

/**
 * The form after a failed save: name errors go under the Name field, and a duplicate name also
 * points at the active category it matches (from [all]) so the person can use that one instead.
 */
fun CategoryForm.afterSaveError(error: AppError, all: List<Category>): CategoryForm {
    val existing = if (error is AppError.DuplicateName) {
        all.filterNot { it.archived }.nameClash(name)?.let { ExistingCategory(it.id, it.name) }
    } else null
    return copy(saving = false, nameError = error.nameErrorOrNull(), existing = existing)
}

/** What a valid form saves. */
data class CategoryInput(val name: String, val monthlyBudget: Money?, val rollover: Boolean)

/** Checks the form; returns the input, or the form with its field errors set. */
fun CategoryForm.validate(): Pair<CategoryForm, CategoryInput?> {
    val nameErr = if (name.isBlank()) UiText.res(R.string.categories_error_name) else null
    // A blank amount is "No budget (track only)", never an error (same rule as Edit budgets; shared BudgetInput).
    val parsed = if (noBudget) BudgetInput.NoBudget else BudgetInput.parse(budgetText)
    val budget = parsed.moneyOrNull
    val budgetErr = if (parsed == BudgetInput.Invalid) UiText.res(R.string.categories_error_amount) else null
    val checked = copy(nameError = nameErr, budgetError = budgetErr)
    if (nameErr != null || budgetErr != null) return checked to null
    return checked to CategoryInput(name.trim(), budget, rollover = rollover && budget != null)
}

/**
 * The form's fields. Budget choice is a radio group (amount vs track only); rollover only applies
 * with a budget, so it's hidden for track-only categories.
 */
@Composable
fun CategoryFormFields(
    form: CategoryForm,
    onChange: (CategoryForm) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shown as "Use <name>" under a duplicate-name error; null hides it. */
    onUseExisting: ((ExistingCategory) -> Unit)? = null,
    /** New category only (never Edit): the name field takes focus and the keyboard opens. */
    autoFocusName: Boolean = false,
) {
    // "No budget" is selected whenever it's chosen or the amount is blank (a blank amount means track only).
    val trackOnly = form.noBudget || form.budgetText.isBlank()
    // The keyboard's Done saves like the button when the form is valid; otherwise it only hides the keyboard.
    val submitIfValid = { if (form.canSave) onSubmit() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Column {
        QsTextField(
            value = form.name,
            onValueChange = { onChange(form.copy(name = it, nameError = null, existing = null)) },
            label = stringResource(R.string.categories_name),
            placeholder = stringResource(R.string.categories_name_placeholder),
            error = form.nameError?.asString(),
            // Track only chosen: the name is the last field, so Done saves. Otherwise Next goes to the amount.
            imeAction = if (form.noBudget) ImeAction.Done else ImeAction.Next,
            onImeAction = { if (form.noBudget) submitIfValid() },
            autoFocus = autoFocusName,
        )
        val existing = form.existing
        if (existing != null && form.nameError != null && onUseExisting != null) {
            // Text lines up with the field's edge (the button's own 12dp padding is pulled back).
            QsTextButton(
                stringResource(R.string.categories_use_existing, existing.name),
                onClick = { onUseExisting(existing) },
                modifier = Modifier.offset(x = (-12).dp),
            )
        }
    }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel(stringResource(R.string.categories_budget_heading))
            QsCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Column(Modifier.selectableGroup()) {
                    BudgetChoice(
                        title = stringResource(R.string.categories_budget_amount),
                        hint = stringResource(R.string.categories_budget_amount_hint),
                        selected = !trackOnly,
                        onSelect = { onChange(form.copy(noBudget = false)) },
                    )
                    QsTextField(
                        value = form.budgetText,
                        // Typing an amount picks "Monthly budget"; clearing it falls back to "No budget".
                        onValueChange = { onChange(form.copy(budgetText = it, noBudget = false, budgetError = null)) },
                        label = stringResource(R.string.categories_budget_amount),
                        showLabel = false,
                        prefix = "$",
                        numeric = true,
                        placeholder = stringResource(R.string.categories_budget_placeholder),
                        error = form.budgetError?.asString(),
                        onImeAction = submitIfValid,
                        modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp),
                    )
                    QsDivider()
                    BudgetChoice(
                        title = stringResource(R.string.categories_no_budget),
                        hint = stringResource(R.string.categories_no_budget_hint),
                        selected = trackOnly,
                        onSelect = { onChange(form.copy(noBudget = true, budgetText = "", budgetError = null)) },
                    )
                }
            }
        }
        if (!trackOnly) {
            QsLabeledSwitch(
                label = stringResource(R.string.categories_rollover),
                description = stringResource(R.string.categories_rollover_hint),
                checked = form.rollover,
                onCheckedChange = { onChange(form.copy(rollover = it)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BudgetChoice(title: String, hint: String, selected: Boolean, onSelect: () -> Unit) {
    val c = QsTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.muted),
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = QsTheme.type.bodyMedium, color = c.ink)
            Text(hint, style = QsTheme.type.caption, color = c.muted)
        }
    }
}
