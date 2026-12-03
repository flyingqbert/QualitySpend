package com.qualityspend.app.feature.rules

import com.qualityspend.app.ui.designsystem.components.PickerOption
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryOption
import com.qualityspend.app.feature.categories.categoryOptions
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.detail.LabelToggle
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.RuleProblem
import com.qualityspend.shared.display.problems
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.RulesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class RuleRowModel(
    val id: String,
    val number: Int,
    /** `Merchant contains “Holiday”` (shared `Rule.conditionText()`). */
    val condition: String,
    val categoryName: String?,
    val labels: List<String>,
    val enabled: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
)

/** The add/edit rule sheet. */
@Immutable
data class RuleEditor(
    val ruleId: String? = null,
    val field: RuleField = RuleField.Merchant,
    val op: RuleOp = RuleOp.Contains,
    val value: String = "",
    val categoryId: String? = null,
    val labelIds: List<String> = emptyList(),
    val enabled: Boolean = true,
    val applyToPast: Boolean = true,
    val valueError: UiText? = null,
    val thenError: UiText? = null,
    val saving: Boolean = false,
    val confirmDelete: Boolean = false,
)

/** This editor as the shared draft Save validates (value as typed; shared `RuleDraft.problems()` trims it). */
fun RuleEditor.toDraft(): RuleDraft = RuleDraft(field, op, value, categoryId, labelIds, enabled)

/** What Save would flag: the value's error and the "Then" error (null, null when the rule can be saved). */
fun RuleEditor.errors(): Pair<UiText?, UiText?> {
    val problems = toDraft().problems()
    val valueError = when {
        RuleProblem.Value in problems -> UiText.res(R.string.rule_error_value)
        RuleProblem.Amount in problems -> UiText.res(R.string.rule_error_amount)
        else -> null
    }
    val thenError = if (RuleProblem.Then in problems) UiText.res(R.string.rule_error_then) else null
    return valueError to thenError
}

/** The keyboard's Done saves only when Save would (otherwise it just hides the keyboard). */
val RuleEditor.canSave: Boolean get() = toDraft().problems().isEmpty()

/** Operators that make sense for each field (amount gets more/less than). */
fun RuleField.operators(): List<RuleOp> = when (this) {
    RuleField.Merchant, RuleField.PlaidCategory -> listOf(RuleOp.Contains, RuleOp.Is, RuleOp.StartsWith)
    RuleField.Amount -> listOf(RuleOp.GreaterThan, RuleOp.LessThan, RuleOp.Is)
    RuleField.Account -> listOf(RuleOp.Is)
}

@Immutable
data class RuleEditorModel(
    val editor: RuleEditor,
    val operators: List<RuleOp>,
    val categoryOptions: List<CategoryOption>,
    val labels: List<LabelToggle>,
    val accounts: List<PickerOption<String>>,
)

@Immutable
data class RulesUiState(
    val rules: List<RuleRowModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val reordering: Boolean = false,
    val runningAll: Boolean = false,
    val editor: RuleEditorModel? = null,
    val message: UiMessage? = null,
)

sealed interface RulesAction {
    data object Retry : RulesAction
    data object ToggleReorder : RulesAction
    data class Move(val id: String, val delta: Int) : RulesAction
    data class SetEnabled(val id: String, val enabled: Boolean) : RulesAction
    data object Add : RulesAction
    data class Edit(val id: String) : RulesAction
    data class EditorChange(val editor: RuleEditor) : RulesAction
    data object Save : RulesAction
    data object Dismiss : RulesAction
    data object RequestDelete : RulesAction
    data object ConfirmDelete : RulesAction
    data object CancelDelete : RulesAction
    data object MessageShown : RulesAction
    data object RunAll : RulesAction
}

/** Pure mapper. */
fun rulesUiState(
    rules: Loadable<List<Rule>>,
    categories: List<Category>,
    labels: List<Label>,
    accounts: List<Account>,
    local: RulesUiState = RulesUiState(),
    editor: RuleEditor? = null,
): RulesUiState {
    val list = rules.value
    val names = categories.associate { it.id to it.name }
    val labelNames = labels.associate { it.id to it.name }
    val sorted = list.orEmpty().sortedBy { it.position }
    return local.copy(
        rules = sorted.mapIndexed { i, r ->
            RuleRowModel(
                id = r.id,
                number = i + 1,
                condition = r.conditionText(accounts),
                categoryName = r.categoryId?.let { names[it] },
                labels = r.labelIds.mapNotNull { labelNames[it] },
                enabled = r.enabled,
                canMoveUp = i > 0,
                canMoveDown = i < sorted.lastIndex,
            )
        },
        loading = list == null && rules.error == null,
        error = if (list == null) rules.error?.readMessage else null,
        staleError = if (list != null) rules.error?.readMessage else null,
        editor = editor?.let { e ->
            RuleEditorModel(
                editor = e,
                operators = e.field.operators(),
                categoryOptions = categoryOptions(categories, selectedId = e.categoryId),
                labels = labels.map { LabelToggle(it.id, it.name, it.id in e.labelIds) },
                accounts = accounts.map { PickerOption(it.id, it.displayName, selected = it.id == e.value) },
            )
        },
    )
}

/** Rules (m-rules): ordered list, on/off, move up/down, add/edit sheet, apply to past transactions. */
class RulesViewModel(
    private val rulesRepo: RulesRepository,
    private val categories: CategoriesRepository,
    private val labels: LabelsRepository,
    connections: ConnectionsRepository,
) : ViewModel() {
    private val local = MutableStateFlow(RulesUiState())
    private val editor = MutableStateFlow<RuleEditor?>(null)

    val state: StateFlow<RulesUiState> = combine(
        rulesRepo.rules,
        combine(categories.categories, labels.labels, connections.connections) { c, l, conn -> Triple(c.value.orEmpty(), l.value.orEmpty(), conn.value.orEmpty().flatMap { it.accounts }) },
        local,
        editor,
    ) { r, (c, l, a), loc, e -> rulesUiState(r, c, l, a, loc, e) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RulesUiState(loading = true))

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch { rulesRepo.refresh() }
        viewModelScope.launch { categories.refresh() }
        viewModelScope.launch { labels.refresh() }
    }

    fun onAction(action: RulesAction) {
        when (action) {
            RulesAction.Retry -> load()
            RulesAction.ToggleReorder -> local.update { it.copy(reordering = !it.reordering) }
            is RulesAction.Move -> move(action.id, action.delta)
            is RulesAction.SetEnabled -> setEnabled(action.id, action.enabled)
            RulesAction.Add -> editor.value = RuleEditor()
            is RulesAction.Edit -> rulesRepo.rules.value.value?.firstOrNull { it.id == action.id }?.let { r ->
                editor.value = RuleEditor(r.id, r.field, r.op, r.value, r.categoryId, r.labelIds, r.enabled, applyToPast = false)
            }
            is RulesAction.EditorChange -> editor.value = normalize(action.editor)
            RulesAction.Save -> save()
            RulesAction.Dismiss -> editor.value = null
            RulesAction.RequestDelete -> editor.update { it?.copy(confirmDelete = true) }
            RulesAction.CancelDelete -> editor.update { it?.copy(confirmDelete = false) }
            RulesAction.ConfirmDelete -> delete()
            RulesAction.MessageShown -> local.update { it.copy(message = null) }
            RulesAction.RunAll -> runAll()
        }
    }

    /** Keeps the operator valid for the field and clears errors the edit fixed. */
    private fun normalize(e: RuleEditor): RuleEditor {
        val prev = editor.value
        val ops = e.field.operators()
        val fieldChanged = prev != null && prev.field != e.field
        return e.copy(
            op = if (e.op in ops) e.op else ops.first(),
            value = if (fieldChanged) "" else e.value,
            valueError = if (prev?.value != e.value || fieldChanged) null else e.valueError,
            thenError = if (prev?.categoryId != e.categoryId || prev?.labelIds != e.labelIds) null else e.thenError,
        )
    }

    private fun move(id: String, delta: Int) {
        val ids = state.value.rules.map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        viewModelScope.launch {
            val r = rulesRepo.reorder(ids)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
        }
    }

    private fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            val r = rulesRepo.setEnabled(id, enabled)
            local.update {
                it.copy(message = if (r is ApiResult.Err) UiMessage.writeFailed(r.error) else UiMessage(UiText.res(if (enabled) R.string.rules_enabled_msg else R.string.rules_disabled_msg)))
            }
        }
    }

    private fun save() {
        val e = editor.value ?: return
        if (e.saving) return
        val value = e.value.trim()
        val (valueError, thenError) = e.errors()
        if (valueError != null || thenError != null) {
            editor.value = e.copy(valueError = valueError, thenError = thenError)
            return
        }
        val normalizedValue = if (e.field == RuleField.Amount) Money.parse(value)!!.toPlainString() else value
        val draft = e.toDraft().copy(value = normalizedValue)
        editor.value = e.copy(saving = true)
        viewModelScope.launch {
            val r = if (e.ruleId == null) rulesRepo.create(draft, e.applyToPast) else rulesRepo.update(e.ruleId, draft, e.applyToPast)
            when (r) {
                // Same condition as another rule: say so under the value, where the fix is.
                is ApiResult.Err -> if (r.error is AppError.DuplicateRule) {
                    editor.update { it?.copy(saving = false, valueError = UiText.res(R.string.rule_error_duplicate)) }
                } else {
                    editor.update { it?.copy(saving = false) }
                    local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
                }
                is ApiResult.Ok -> {
                    editor.value = null
                    val applied = r.value.applied
                    local.update {
                        it.copy(message = UiMessage(if (applied != null) UiText.Plural(R.plurals.rule_saved_applied, applied.updated) else UiText.res(R.string.rule_saved)))
                    }
                }
            }
        }
    }

    private fun runAll() {
        if (local.value.runningAll) return
        local.update { it.copy(runningAll = true) }
        viewModelScope.launch {
            val r = rulesRepo.applyAll()
            local.update {
                it.copy(
                    runningAll = false,
                    message = when (r) {
                        is ApiResult.Err -> UiMessage.writeFailed(r.error)
                        is ApiResult.Ok -> UiMessage(UiText.Plural(R.plurals.rules_ran, r.value.updated))
                    },
                )
            }
        }
    }

    private fun delete() {
        val id = editor.value?.ruleId ?: return
        editor.value = null
        viewModelScope.launch {
            val r = rulesRepo.delete(id)
            local.update { it.copy(message = if (r is ApiResult.Err) UiMessage.writeFailed(r.error) else UiMessage(UiText.res(R.string.rule_deleted))) }
        }
    }
}
