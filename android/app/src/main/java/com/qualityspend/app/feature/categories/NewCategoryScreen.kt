package com.qualityspend.app.feature.categories

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import com.qualityspend.app.ui.designsystem.components.QsBottomActionBar
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class NewCategoryUiState(
    val form: CategoryForm = CategoryForm(),
    /** Merchant of the transaction the new category will be assigned to ("Create and categorize Amazon"). */
    val assignToMerchant: String? = null,
    /** Saved: the Route pops back. */
    val done: Boolean = false,
    val message: UiMessage? = null,
)

sealed interface NewCategoryAction {
    data class Edit(val form: CategoryForm) : NewCategoryAction
    data object Save : NewCategoryAction
    data object MessageShown : NewCategoryAction
}

/**
 * New category (NewCategoryRoute): reached from Manage categories and Budgets. With
 * `assignToTransactionId` it also files that transaction under the new category.
 * (While categorizing, the transaction screen uses the same form in a sheet instead: no navigation.)
 */
class NewCategoryViewModel(
    savedStateHandle: SavedStateHandle,
    private val categories: CategoriesRepository,
    private val transactions: TransactionsRepository,
) : ViewModel() {
    private val assignTo: String? = savedStateHandle.get<String>("assignToTransactionId")
    private val _state = MutableStateFlow(NewCategoryUiState())
    val state: StateFlow<NewCategoryUiState> = _state.asStateFlow()

    init {
        if (assignTo != null) viewModelScope.launch {
            val t = (transactions.get(assignTo) as? ApiResult.Ok)?.value
            _state.update { it.copy(assignToMerchant = t?.merchant) }
        }
    }

    fun onAction(action: NewCategoryAction) {
        when (action) {
            is NewCategoryAction.Edit -> _state.update { it.copy(form = action.form) }
            NewCategoryAction.Save -> save()
            NewCategoryAction.MessageShown -> _state.update { it.copy(message = null) }
        }
    }

    private fun save() {
        val s = _state.value
        if (s.form.saving) return
        val (checked, input) = s.form.validate()
        _state.update { it.copy(form = checked) }
        input ?: return
        _state.update { it.copy(form = it.form.copy(saving = true)) }
        viewModelScope.launch {
            when (val r = categories.create(input.name, input.monthlyBudget, input.rollover)) {
                is ApiResult.Err -> _state.update { it.copy(form = it.form.copy(saving = false, nameError = r.error.nameErrorOrNull()), message = r.error.messageUnlessName()) }
                is ApiResult.Ok -> {
                    val merchant = s.assignToMerchant
                    val msg = if (assignTo != null) {
                        val a = transactions.categorize(assignTo, r.value.id)
                        if (a is ApiResult.Err) UiMessage.writeFailed(a.error)
                        else UiMessage(UiText.res(R.string.categories_created_assigned, r.value.name, merchant.orEmpty()))
                    } else UiMessage(UiText.res(R.string.categories_created, r.value.name))
                    _state.update { it.copy(form = it.form.copy(saving = false), done = true, message = msg) }
                }
            }
        }
    }
}

/** Duplicate/invalid names belong under the Name field; everything else is a snackbar. */
internal fun AppError.nameErrorOrNull(): UiText? =
    if (this is AppError.DuplicateName || this is AppError.Validation) UiText.Plain(message) else null

internal fun AppError.messageUnlessName(): UiMessage? = if (nameErrorOrNull() == null) UiMessage.writeFailed(this) else null

@Composable
fun NewCategoryRoute(onBack: () -> Unit, vm: NewCategoryViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(NewCategoryAction.MessageShown) })
    LaunchedEffect(state.done) { if (state.done) onBack() }
    NewCategoryScreen(state, vm::onAction, onBack)
}

/** Full-screen editor (no tab bar), Cancel / Create in a pinned bar like Edit budgets. */
@Composable
fun NewCategoryScreen(state: NewCategoryUiState, onAction: (NewCategoryAction) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().imePadding()) {
        QsTopBar(stringResource(R.string.categories_new), onBack = onBack, backLabel = stringResource(R.string.common_cancel))
        CategoryFormFields(
            form = state.form,
            onChange = { onAction(NewCategoryAction.Edit(it)) },
            onSubmit = { onAction(NewCategoryAction.Save) },
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        QsBottomActionBar(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QsSecondaryButton(stringResource(R.string.common_cancel), onBack, modifier = Modifier.weight(1f))
                QsPrimaryButton(
                    text = state.assignToMerchant?.let { stringResource(R.string.categories_create_and_assign, it) }
                        ?: stringResource(R.string.categories_create),
                    onClick = { onAction(NewCategoryAction.Save) },
                    loading = state.form.saving,
                    modifier = Modifier.weight(2f),
                )
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun NewCategoryPreview() {
    QualitySpendTheme { NewCategoryScreen(NewCategoryUiState(CategoryForm(name = "Pets", budgetText = "75")), {}, {}) }
}
