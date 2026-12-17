package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.SnackbarHostState
import com.qualityspend.app.core.plaid.rememberPlaidLinkLauncher
import com.qualityspend.app.navigation.LocalSnackbarHostState
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.shared.model.RetirementLinkOutcome
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.shared.display.RetirementPeek
import com.qualityspend.app.feature.common.AmountsPeekButton
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.PeekFade
import com.qualityspend.app.feature.common.rememberAmountPeek
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.ChartKeyItem
import com.qualityspend.app.ui.designsystem.components.MarkerDot
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PersonSwatch
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.koin.compose.viewmodel.koinViewModel

// ---- Route (stateful): VM, snackbar with Undo, navigation lambdas ----

@Composable
fun RetirementRoute(
    onBack: () -> Unit,
    onAddPerson: () -> Unit,
    /** From the Add person wizard: said once here (a failed link, a move with Undo), then [onNoticeShown] clears it. */
    notice: RetirementLinkOutcome? = null,
    onNoticeShown: () -> Unit = {},
    vm: RetirementViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(notice) {
        notice?.let {
            vm.onAction(RetirementAction.ShowNotice(it))
            onNoticeShown()
        }
    }
    // A tick's snackbar (with Undo) shows over the Balance sheet; the app's host is under the sheet's window.
    val sheetSnackbar = remember { SnackbarHostState() }
    val host = if (state.sheet is RetirementSheetUi.Balance) sheetSnackbar else LocalSnackbarHostState.current
    CompositionLocalProvider(LocalSnackbarHostState provides host) {
        MessageEffect(
            state.message,
            onShown = { vm.onAction(RetirementAction.MessageShown) },
            onUndo = { vm.onAction(RetirementAction.Undo(it)) },
        )
    }
    // Fix from a paused Balance sheet: Plaid's update mode, as on Accounts.
    val openPlaid = rememberPlaidLinkLauncher { vm.onAction(RetirementAction.PlaidFinished(it)) }
    LaunchedEffect(state.pendingPlaidLink) {
        state.pendingPlaidLink?.let {
            vm.onAction(RetirementAction.PlaidLaunched)
            openPlaid(it.linkToken)
        }
    }
    RetirementScreen(state, onBack = onBack, onAction = { action ->
        if (action == RetirementAction.AddPerson) onAddPerson() else vm.onAction(action)
    }, sheetSnackbar = sheetSnackbar)
}

// ---- Screen (stateless) ----

/**
 * Answer up front, controls docked: the chart, Together (for two), a card per person, the assumptions, then
 * "Add a person". The dock (both income views and the return sliders) is the Scaffold's bottom bar; TalkBack reads it
 * right after the title ([traversalIndex]).
 */
@Composable
fun RetirementScreen(
    state: RetirementUiState,
    onBack: () -> Unit,
    onAction: (RetirementAction) -> Unit,
    modifier: Modifier = Modifier,
    sheetsInline: Boolean = false,
    sheetSnackbar: SnackbarHostState? = null,
) {
    // Hide balances: a peek ends when this screen stops (background, rotation, navigating on).
    val peekMillis = rememberAmountPeek { onAction(RetirementAction.MaskAll) }
    val peek = { group: RetirementPeek -> onAction(RetirementAction.TogglePeek(group, peekMillis)) }
    Scaffold(
        modifier = modifier.fillMaxSize().semantics { isTraversalGroup = true },
        containerColor = QsTheme.colors.ground,
        contentColor = QsTheme.colors.ink,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            QsTopBar(stringResource(R.string.retirement_title), onBack = onBack, modifier = Modifier.semantics { traversalIndex = -2f })
        },
        bottomBar = {
            state.dock?.let { dock ->
                RetirementDock(
                    dock, state.returnsExpanded, onAction, Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f },
                    onPeek = { peek(RetirementPeek.Dock) },
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> SkeletonList()
                state.error != null -> ErrorState(state.error, onRetry = { onAction(RetirementAction.Retry) })
                else -> {
                    state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(RetirementAction.Retry) }) }
                    if (state.empty) {
                        EmptyState(
                            title = stringResource(R.string.retirement_empty_title),
                            body = stringResource(R.string.retirement_empty_body),
                            icon = QsIcons.Person,
                            actionLabel = stringResource(R.string.retirement_add_person),
                            onAction = { onAction(RetirementAction.AddPerson) },
                        )
                    } else {
                        state.chart?.let { RetirementChartCard(it, state.showTable, onAction, onPeek = { peek(RetirementPeek.Chart) }) }
                        state.together?.let { TogetherCard(it, onPeek = { peek(RetirementPeek.Together) }) }
                        state.people.forEach { p -> PersonCard(p, onAction, onPeek = { peek(RetirementPeek.Person(p.value.id)) }) }
                        Assumptions(state, onAction)
                        AddPersonRow(state.canAddPerson, onAction)
                    }
                }
            }
        }
    }
    if (!sheetsInline) {
        state.sheet?.let { RetirementSheetContent(it, onAction, balance = state.balance, fixPreparing = state.fixPreparing, snackbar = sheetSnackbar) }
        state.confirmDelete?.let { RetirementDeleteDialog(it, onAction) }
    }
}

// ---- Chart card ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RetirementChartCard(item: Hideable<RetirementChartModel>, showTable: Boolean, onAction: (RetirementAction) -> Unit, onPeek: () -> Unit) {
    val c = QsTheme.colors
    val chart = item.value
    var scrub by remember(chart.years) { mutableStateOf<Int?>(null) }
    // Hide balances: the Eye trails the readout line; the top padding shrinks so the card grows less than the 48dp.
    QsCard(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = if (item.peekable) 0.dp else 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PeekFade(item, Modifier.weight(1f)) { m ->
                val readout = scrub?.let { m.scrubReadouts.getOrNull(it) } ?: m.readout
                val spoken = scrub?.let { m.scrubSpoken.getOrNull(it) } ?: m.readoutSpoken
                Text(
                    readout,
                    style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers),
                    color = c.ink,
                    modifier = Modifier
                        .padding(bottom = if (item.peekable) 0.dp else 4.dp)
                        .semantics { contentDescription = spoken },
                )
            }
            AmountsPeekButton(item, onPeek, Modifier.offset(x = 8.dp))
        }
        RetirementBalanceChart(chart, scrub, onScrub = { scrub = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(
                Modifier.weight(1f).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                chart.names.forEachIndexed { i, name -> ChartKeyItem(name) { PersonSwatch(chart.slots[i]) } }
                ChartKeyItem(stringResource(R.string.retirement_chart_stops)) { MarkerDot(filled = false) }
                ChartKeyItem(stringResource(R.string.retirement_chart_draws)) { MarkerDot(filled = true) }
            }
            QsTextButton(
                stringResource(if (showTable) R.string.retirement_chart_hide_table else R.string.retirement_chart_table),
                onClick = { onAction(RetirementAction.ToggleTable) },
                accessibilityLabel = if (showTable) stringResource(R.string.retirement_chart_hide_table) else stringResource(R.string.retirement_chart_show_table_description),
                modifier = Modifier.offset(x = 8.dp),
            )
        }
        if (showTable) RetirementChartTable(chart.table, Modifier.padding(bottom = 8.dp))
    }
}

// ---- Assumptions and Add a person ----

@Composable
private fun Assumptions(state: RetirementUiState, onAction: (RetirementAction) -> Unit) {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text(stringResource(R.string.retirement_assumptions), style = QsTheme.type.caption.copy(fontSize = 12.sp), color = QsTheme.colors.muted)
        state.resetReturnsText?.let {
            QsTextButton(it.asString(), onClick = { onAction(RetirementAction.ResetReturns) }, modifier = Modifier.offset(x = (-12).dp))
        }
    }
}

@Composable
private fun AddPersonRow(canAdd: Boolean, onAction: (RetirementAction) -> Unit) {
    val c = QsTheme.colors
    if (canAdd) {
        QsListCard {
            NavigationRow(stringResource(R.string.retirement_add_person), onClick = { onAction(RetirementAction.AddPerson) }, icon = QsIcons.Plus, accent = true, showChevron = false)
        }
    } else {
        // Disabled with the reason, not hidden.
        QsCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp).semantics(mergeDescendants = true) { disabled() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(QsIcons.Person, contentDescription = null, tint = c.muted, modifier = Modifier.size(20.dp))
                Column {
                    Text(stringResource(R.string.retirement_add_person), style = QsTheme.type.bodyMedium, color = c.muted)
                    Text(stringResource(R.string.retirement_two_max), style = QsTheme.type.caption, color = c.muted)
                }
            }
        }
    }
}

// ---- Previews ----

@Preview(widthDp = 393, heightDp = 851)
@Composable
private fun RetirementPreview() {
    val data = FakeQualitySpendData()
    QualitySpendTheme {
        RetirementScreen(retirementUiState(Loadable(data.retirement), YearMonth(2026, 12), TimeZone.UTC, hideBalances = false), onBack = {}, onAction = {})
    }
}
