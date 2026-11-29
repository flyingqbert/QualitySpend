package com.qualityspend.app.feature.template

/*
 * ─────────────────────────────────────────────────────────────────────────────────────────────
 *  SCREEN TEMPLATE: copy this file into feature/<name>/, rename Template → YourScreen.
 *  It compiles as-is (and is registered nowhere), so you can diff your screen against it.
 *
 *  Checklist
 *   1. Route in navigation/Routes.kt (args as constructor params).
 *   2. `composable<YourRoute> { YourRoute(onBack = navController::popBackStack, …) }` in AppNavHost.
 *   3. `viewModelOf(::YourViewModel)` in di/AppModule.kt → viewModelsModule.
 *   4. Stateless `YourScreen(state, onAction)` + `@Preview`s + a Paparazzi test (light, dark;
 *      one large-font case per screen family) driven by `FakeQualitySpendData`.
 *   5. Only design-system components and QsTheme tokens. No raw colors, no M3 defaults showing through.
 *   6. Every touch target ≥ 48dp; every state has words (never color alone); icon-only buttons
 *      have a contentDescription.
 * ─────────────────────────────────────────────────────────────────────────────────────────────
 */

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.navigation.LocalSnackbarHostState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---- 1. UI state: immutable, already formatted (no Money/LocalDate formatting in composables) ----

@Immutable
data class TemplateUiState(
    val rows: List<TransactionRowModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    /** One-off snackbar text; the Route clears it with [TemplateAction.MessageShown]. */
    val message: String? = null,
)

// ---- 2. Actions: everything the user can do, one sealed type ----

sealed interface TemplateAction {
    data object Sync : TemplateAction
    data object Retry : TemplateAction
    data class Open(val id: String) : TemplateAction
    data object MessageShown : TemplateAction
}

// ---- 3. Pure mapper: repository values → UI state. Used by the VM, previews and snapshot tests ----

fun templateUiState(
    source: Loadable<List<Transaction>>,
    categoryName: (String?) -> String,
    local: TemplateUiState = TemplateUiState(),
): TemplateUiState {
    val items = source.value
    return local.copy(
        rows = items.orEmpty().map { t ->
            TransactionRowModel(
                id = t.id, merchant = t.merchant, amount = t.amount.format(),
                category = categoryName(t.categoryId), uncategorized = t.isUncategorized,
                pending = t.pending, needsReview = t.needsReview,
            )
        },
        loading = items == null && source.error == null,
        error = if (items == null) source.error?.readMessage else null,
        staleError = if (items != null) source.error?.readMessage else null,
    )
}

// ---- 4. ViewModel: repositories in, one StateFlow<UiState> out ----

class TemplateViewModel(
    @Suppress("unused") savedStateHandle: SavedStateHandle, // nav args: savedStateHandle.toRoute<YourRoute>()
    private val transactions: TransactionsRepository,
    private val connections: ConnectionsRepository,
    private val categories: CategoriesRepository,
) : ViewModel() {

    private val local = MutableStateFlow(TemplateUiState())

    val state: StateFlow<TemplateUiState> = combine(
        transactions.reviewQueue.map { Loadable(it.items, it.loading, it.error) },
        categories.categories, // re-map when names change
        local,
    ) { source, _, l -> templateUiState(source, categories::nameOf, l) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TemplateUiState(loading = true))

    init {
        viewModelScope.launch { transactions.refreshReviewQueue() }
    }

    fun onAction(action: TemplateAction) {
        when (action) {
            TemplateAction.Retry -> viewModelScope.launch { transactions.refreshReviewQueue() }
            TemplateAction.Sync -> viewModelScope.launch {
                local.update { it.copy(syncing = true) }
                val r = connections.syncAll() // pull-to-refresh = Sync now
                local.update { it.copy(syncing = false, message = (r as? ApiResult.Err)?.error?.readMessage) }
            }
            is TemplateAction.Open -> Unit // navigation is handled by the Route's lambdas
            TemplateAction.MessageShown -> local.update { it.copy(message = null) }
        }
    }
}

// ---- 5. Route (stateful): VM, snackbar, navigation lambdas. Not previewed ----

@Composable
fun TemplateRoute(onOpen: (String) -> Unit, vm: TemplateViewModel = org.koin.compose.viewmodel.koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbarHostState.current
    LaunchedEffect(state.message) {
        state.message?.let { vm.onAction(TemplateAction.MessageShown); snackbar.showSnackbar(it) }
    }
    TemplateScreen(state, onAction = { action ->
        if (action is TemplateAction.Open) onOpen(action.id) else vm.onAction(action)
    })
}

// ---- 6. Screen (stateless): only state in, actions out. Previews + Paparazzi render this ----

@Composable
fun TemplateScreen(state: TemplateUiState, onAction: (TemplateAction) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        QsTopBar("Template")
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(TemplateAction.Sync) }, modifier = Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    state.loading -> SkeletonList()
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(TemplateAction.Retry) })
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(TemplateAction.Retry) }) }
                        SectionHeader("Needs review")
                        QsListCard {
                            state.rows.forEachIndexed { i, row ->
                                TransactionRow(row, onClick = { onAction(TemplateAction.Open(row.id)) })
                                if (i < state.rows.lastIndex) QsDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun TemplatePreview() {
    val data = FakeQualitySpendData()
    val names = data.categories.associate { it.id to it.name }
    QualitySpendTheme {
        TemplateScreen(templateUiState(Loadable(data.transactions.filter { it.needsReview }), { names[it] ?: "Uncategorized" }), {})
    }
}
