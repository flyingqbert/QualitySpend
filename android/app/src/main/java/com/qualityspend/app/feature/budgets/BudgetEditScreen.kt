package com.qualityspend.app.feature.budgets

import com.qualityspend.shared.display.TypedBudget
import com.qualityspend.shared.display.typedBudgetTotals
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.parseMonthArg
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.qsSwitchColors
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.CategoriesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

@Immutable
data class BudgetEditRow(val id: String, val name: String, val amountText: String, val rollover: Boolean, val error: Boolean = false)

@Immutable
data class BudgetEditUiState(
    /** "November 2026" */
    val monthTitle: String = "",
    val rows: List<BudgetEditRow> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val saving: Boolean = false,
    val done: Boolean = false,
    val message: UiMessage? = null,
) {
    /** The footer's sums of what's typed (shared, so iOS adds up the same way). */
    private val totals get() = typedBudgetTotals(rows.map { TypedBudget(it.amountText, it.rollover) })
    /** "$2,800.00" (empty / invalid amounts count as no budget). */
    val totalText: String get() = totals.totalText
    val budgetedCount: Int get() = totals.budgetedCount
    val rolloverCount: Int get() = totals.rolloverCount
}

sealed interface BudgetEditAction {
    data class Amount(val id: String, val text: String) : BudgetEditAction
    data class Rollover(val id: String, val on: Boolean) : BudgetEditAction
    data object Save : BudgetEditAction
    data object Retry : BudgetEditAction
    data object MessageShown : BudgetEditAction
}

fun budgetEditRows(categories: List<Category>): List<BudgetEditRow> =
    categories.filterNot { it.archived }.sortedBy { it.position }
        .map { BudgetEditRow(it.id, it.name, it.monthlyBudget?.toPlainString().orEmpty(), it.rollover) }

/** Edit budgets (m-budget-edit): every category's monthly amount and rollover on one screen, saved together. */
class BudgetEditViewModel(
    savedStateHandle: SavedStateHandle,
    private val categories: CategoriesRepository,
    clock: AppClock,
) : ViewModel() {
    private val month = parseMonthArg(savedStateHandle.get<String>("month")) ?: clock.currentMonth()
    private val _state = MutableStateFlow(BudgetEditUiState(monthTitle = Formatters.monthTitle(month)))
    val state: StateFlow<BudgetEditUiState> = _state.asStateFlow()

    init {
        load()
    }

    private fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            categories.categories.value.value?.let { cached -> _state.update { it.copy(rows = budgetEditRows(cached), loading = false) } }
            when (val r = categories.refresh()) {
                // Fresh values, unless the person already started typing.
                is ApiResult.Ok -> _state.update { if (it.loading || it.rows.isEmpty()) it.copy(rows = budgetEditRows(r.value), loading = false) else it }
                is ApiResult.Err -> _state.update { if (it.rows.isEmpty()) it.copy(loading = false, error = r.error.readMessage) else it }
            }
        }
    }

    fun onAction(action: BudgetEditAction) {
        when (action) {
            is BudgetEditAction.Amount -> edit(action.id) { it.copy(amountText = action.text, error = false) }
            is BudgetEditAction.Rollover -> edit(action.id) { it.copy(rollover = action.on) }
            BudgetEditAction.Save -> save()
            BudgetEditAction.Retry -> load()
            BudgetEditAction.MessageShown -> _state.update { it.copy(message = null) }
        }
    }

    private fun edit(id: String, f: (BudgetEditRow) -> BudgetEditRow) =
        _state.update { s -> s.copy(rows = s.rows.map { if (it.id == id) f(it) else it }) }

    private fun save() {
        val s = _state.value
        if (s.saving) return
        // Empty = No budget (track only); anything else must parse.
        val checked = s.rows.map { r -> r.copy(error = r.amountText.isNotBlank() && Money.parse(r.amountText)?.takeIf { !it.isNegative } == null) }
        if (checked.any { it.error }) {
            _state.update { it.copy(rows = checked, message = UiMessage(UiText.res(R.string.budget_edit_invalid))) }
            return
        }
        val original = categories.categories.value.value.orEmpty().associateBy { it.id }
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            for (row in checked) {
                val c = original[row.id] ?: continue
                val budget = if (row.amountText.isBlank()) null else Money.parse(row.amountText)
                if (budget != c.monthlyBudget) {
                    val r = categories.setBudget(c.id, budget)
                    if (r is ApiResult.Err) return@launch fail(r.error.message)
                }
                if (row.rollover != c.rollover) {
                    val r = categories.setRollover(c.id, row.rollover)
                    if (r is ApiResult.Err) return@launch fail(r.error.message)
                }
            }
            _state.update { it.copy(saving = false, done = true, message = UiMessage(UiText.res(R.string.budget_edit_saved))) }
        }
    }

    private fun fail(message: String) = _state.update { it.copy(saving = false, message = UiMessage.error(message)) }
}

@Composable
fun BudgetEditRoute(onBack: () -> Unit, vm: BudgetEditViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(BudgetEditAction.MessageShown) })
    LaunchedEffect(state.done) { if (state.done) onBack() }
    BudgetEditScreen(state, vm::onAction, onBack)
}

/** m-budget-edit. Stateless. */
@Composable
fun BudgetEditScreen(state: BudgetEditUiState, onAction: (BudgetEditAction) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Column(modifier.fillMaxSize().imePadding()) {
        QsTopBar(stringResource(R.string.budget_edit_title), onBack = onBack, backLabel = stringResource(R.string.budget_edit_cancel))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HelperText(stringResource(R.string.budget_edit_intro, state.monthTitle))
            when {
                state.loading -> SkeletonList(rows = 7)
                state.error != null -> ErrorState(state.error, onRetry = { onAction(BudgetEditAction.Retry) })
                else -> QsListCard {
                    // Large text: each row stacks (name above amount + switch), so the 3-column header goes.
                    val stacked = isLargeFontScale()
                    // Column header (visual only; each field and switch has its own full name).
                    if (!stacked) Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp).semantics { invisibleToUser() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.budget_edit_col_category), style = QsTheme.type.captionStrong, color = c.muted, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.budget_edit_col_budget), style = QsTheme.type.captionStrong, color = c.muted, modifier = Modifier.width(128.dp), textAlign = TextAlign.End)
                        Text(stringResource(R.string.budget_edit_col_rollover), style = QsTheme.type.captionStrong, color = c.muted, modifier = Modifier.width(72.dp), textAlign = TextAlign.End)
                    }
                    if (!stacked) QsDivider()
                    state.rows.forEachIndexed { i, row ->
                        BudgetEditRowView(row, isLast = i == state.rows.lastIndex, stacked = stacked, onAction = onAction, autoFocus = i == 0)
                        QsDivider()
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp).semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.budget_edit_total), style = QsTheme.type.bodyStrong, color = c.ink, modifier = Modifier.weight(1f))
                        MoneyText(state.totalText, modifier = Modifier.width(128.dp), textAlign = TextAlign.End)
                        Text(
                            stringResource(R.string.budget_edit_rollover_count, state.rolloverCount, state.budgetedCount),
                            style = QsTheme.type.caption,
                            color = c.muted,
                            modifier = Modifier.width(72.dp),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        QsBottomActionBar(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QsSecondaryButton(stringResource(R.string.common_cancel), onBack, modifier = Modifier.weight(1f))
                QsPrimaryButton(
                    stringResource(R.string.budget_edit_save),
                    onClick = { onAction(BudgetEditAction.Save) },
                    loading = state.saving,
                    enabled = !state.loading && state.error == null,
                    modifier = Modifier.weight(2f),
                )
            }
        }
    }
}

@Composable
private fun BudgetEditRowView(row: BudgetEditRow, isLast: Boolean, stacked: Boolean, onAction: (BudgetEditAction) -> Unit, autoFocus: Boolean = false) {
    val rolloverLabel = stringResource(R.string.categories_rollover_for, row.name)
    val rolloverUnavailable = stringResource(R.string.budget_edit_rollover_unavailable)
    // No budget (track only): nothing to roll over, so the switch is off and disabled.
    val hasBudget = row.amountText.isNotBlank()
    val rolloverOn = row.rollover && hasBudget
    val name = @Composable { m: Modifier -> Text(row.name, style = QsTheme.type.bodyMedium, color = QsTheme.colors.ink, modifier = m.clearAndSetSemantics { }) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
        if (stacked) name(Modifier.padding(top = 4.dp, bottom = 4.dp))
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!stacked) name(Modifier.weight(1f)) else androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        QsTextField(
            value = row.amountText,
            onValueChange = { onAction(BudgetEditAction.Amount(row.id, it)) },
            label = stringResource(R.string.budget_edit_amount_for, row.name),
            showLabel = false,
            prefix = "$",
            numeric = true,
            placeholder = stringResource(R.string.budget_edit_no_budget),
            error = if (row.error) stringResource(R.string.categories_error_amount) else null,
            imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
            // Edit budgets is for typing amounts: the first one is ready (its value selected, so typing replaces it).
            autoFocus = autoFocus,
            modifier = Modifier.width(if (stacked) 168.dp else 128.dp),
        )
        Row(
            Modifier
                .width(72.dp)
                .heightIn(min = 48.dp)
                .toggleable(value = rolloverOn, enabled = hasBudget, role = Role.Switch, onValueChange = { onAction(BudgetEditAction.Rollover(row.id, it)) })
                .semantics {
                    contentDescription = rolloverLabel
                    if (!hasBudget) stateDescription = rolloverUnavailable
                },
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Switch(checked = rolloverOn, onCheckedChange = null, enabled = hasBudget, colors = qsSwitchColors())
        }
    }
    }
}

fun previewBudgetEditState(data: FakeQualitySpendData = FakeQualitySpendData()) =
    BudgetEditUiState(monthTitle = Formatters.monthTitle(data.month), rows = budgetEditRows(data.categories), loading = false)

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun BudgetEditPreview() {
    QualitySpendTheme { BudgetEditScreen(previewBudgetEditState(), {}, {}) }
}
