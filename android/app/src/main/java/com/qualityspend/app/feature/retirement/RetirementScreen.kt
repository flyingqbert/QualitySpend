package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.LocalSnackbarClearance
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.PersonSwatch
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsSlider
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.sliderSteps
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.RetirementMath
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.roundToInt

// ---- Route (stateful): VM, snackbar with Undo, navigation lambdas ----

@Composable
fun RetirementRoute(onBack: () -> Unit, onAddPerson: () -> Unit, vm: RetirementViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(
        state.message,
        onShown = { vm.onAction(RetirementAction.MessageShown) },
        onUndo = { vm.onAction(RetirementAction.Undo(it)) },
    )
    RetirementScreen(state, onBack = onBack, onAction = { action ->
        if (action == RetirementAction.AddPerson) onAddPerson() else vm.onAction(action)
    })
}

// ---- Screen (stateless) ----

/**
 * Answer up front, controls docked: the chart, a card per person (and Together for two), the assumptions, then
 * "Add a person". The dock (both income views and the return sliders) is the Scaffold's bottom bar; TalkBack reads it
 * right after the title ([traversalIndex]).
 */
@Composable
fun RetirementScreen(state: RetirementUiState, onBack: () -> Unit, onAction: (RetirementAction) -> Unit, modifier: Modifier = Modifier, sheetsInline: Boolean = false) {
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
                RetirementDock(dock, state.returnsExpanded, onAction, Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f })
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
                        state.chart?.let { RetirementChartCard(it, state.showTable, onAction) }
                        state.people.forEach { PersonCard(it, onAction) }
                        state.together?.let { TogetherCard(it) }
                        Assumptions(state, onAction)
                        AddPersonRow(state.canAddPerson, onAction)
                    }
                }
            }
        }
    }
    if (!sheetsInline) {
        state.sheet?.let { RetirementSheetContent(it, onAction) }
        state.confirmDelete?.let { RetirementDeleteDialog(it, onAction) }
    }
}

// ---- Chart card ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RetirementChartCard(chart: RetirementChartModel, showTable: Boolean, onAction: (RetirementAction) -> Unit) {
    val c = QsTheme.colors
    var scrub by remember(chart.years) { mutableStateOf<Int?>(null) }
    QsCard(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
        Text(
            scrub?.let { chart.scrubReadouts.getOrNull(it) } ?: chart.readout,
            style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers),
            color = c.ink,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        RetirementBalanceChart(chart, scrub, onScrub = { scrub = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(
                Modifier.weight(1f).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                chart.names.forEachIndexed { i, name -> KeyItem(name) { PersonSwatch(chart.slots[i]) } }
                KeyItem(stringResource(R.string.retirement_chart_stops)) { MarkerDot(filled = false) }
                KeyItem(stringResource(R.string.retirement_chart_draws)) { MarkerDot(filled = true) }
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

@Composable
private fun KeyItem(label: String, mark: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        mark()
        Text(label, style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}

// ---- Person card ----

@Composable
private fun PersonCard(m: PersonCardModel, onAction: (RetirementAction) -> Unit) {
    val c = QsTheme.colors
    val color = c.person(m.slot)
    val card = m.card
    val large = isLargeFontScale()
    QsCard(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).semantics(mergeDescendants = true) { heading() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PersonSwatch(m.slot)
                Text(card.name, style = QsTheme.type.monthTitle, color = c.ink)
                Text(card.age, style = QsTheme.type.body, color = c.muted)
            }
            QsIconButton(
                QsIcons.Settings,
                contentDescription = stringResource(R.string.retirement_settings_description, card.name),
                onClick = { onAction(RetirementAction.OpenSettings(m.id)) },
                tint = c.ink,
                modifier = Modifier.offset(x = 12.dp),
            )
        }
        // Only the balance is editable from the card: the amount + chevron opens the balance sheet in one tap.
        val balanceLabel = stringResource(R.string.retirement_balance_today)
        val balanceRow = Modifier
            .fillMaxWidth()
            .offset(x = (-8).dp)
            .clip(QsTheme.shapes.control)
            .clickable(role = Role.Button) { onAction(RetirementAction.OpenBalance(m.id)) }
            .semantics(mergeDescendants = true) { contentDescription = card.balanceDescription }
            .heightIn(min = 48.dp)
            .padding(start = 8.dp, end = 0.dp)
        if (large) {
            Column(balanceRow.padding(vertical = 4.dp)) {
                Text(balanceLabel, style = QsTheme.type.small, color = c.muted)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MoneyText(card.balance, style = QsTheme.type.amount.copy(fontSize = 17.sp))
                    Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Row(balanceRow, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(balanceLabel, style = QsTheme.type.small, color = c.muted, modifier = Modifier.weight(1f))
                MoneyText(card.balance, style = QsTheme.type.amount.copy(fontSize = 17.sp))
                Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            }
        }
        RetirementTimeline(
            m.lane, m.slot, stringResource(R.string.retirement_now), card.withdrawalLabel, card.endLabel, card.timelineDescription,
            Modifier.padding(top = 4.dp),
        )
        Text(card.phaseCaption, style = QsTheme.type.caption.copy(fontSize = 12.sp), color = c.muted, modifier = Modifier.padding(top = 2.dp))
        AtRow(card.atWithdrawalLabel, null, card.atWithdrawal, Modifier.padding(top = 8.dp))
        RetirementPartsBar(card.parts, color, Modifier.padding(top = 8.dp))
        RetirementPartsLegend(card.parts, color, stringResource(R.string.retirement_where_from), Modifier.padding(top = 8.dp))
    }
}

/** "At withdrawals, Sep 2039   $2,387,672" (wraps at large text). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtRow(label: String, sub: String?, amount: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    FlowRow(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(label, style = QsTheme.type.small, color = c.ink)
            if (sub != null) Text(sub, style = QsTheme.type.caption.copy(fontSize = 12.sp), color = c.muted)
        }
        MoneyText(amount, style = QsTheme.type.amount.copy(fontSize = 16.sp))
    }
}

// ---- Together (2 people) ----

@Composable
private fun TogetherCard(m: TogetherModel) {
    val c = QsTheme.colors
    val t = m.together
    QsCard(contentPadding = PaddingValues(16.dp)) {
        Text(
            stringResource(R.string.retirement_together),
            style = QsTheme.type.cardTitle.copy(fontSize = 15.sp),
            color = c.muted,
            modifier = Modifier.semantics { heading() },
        )
        AtRow(stringResource(R.string.retirement_balance_today), null, t.balanceToday, Modifier.padding(top = 8.dp))
        AtRow(stringResource(R.string.retirement_sum_at_starts), t.starts, t.sumAtStarts, Modifier.padding(top = 8.dp))
        RetirementPartsBar(t.parts, c.muted, Modifier.padding(top = 8.dp))
        RetirementPartsLegend(t.parts, c.muted, stringResource(R.string.retirement_where_from_together), Modifier.padding(top = 8.dp))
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

// ---- Dock ----

/**
 * Both income views from when everyone draws (after tax large, before tax small), the "28% tax" link and the two
 * return sliders. At 1.5× font it collapses: two after-tax rows, the start month and tax link, and "Returns 7% · 5%"
 * that expands the sliders. Snackbars sit above it.
 */
@Composable
private fun RetirementDock(d: DockModel, expanded: Boolean, onAction: (RetirementAction) -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val clearance = LocalSnackbarClearance.current
    val density = LocalDensity.current
    val owner = remember { Any() }
    DisposableEffect(clearance) { onDispose { clearance.remove(owner) } }
    val income = d.income
    Column(
        modifier
            .onSizeChanged { with(density) { clearance.set(owner, it.height.toDp()) } }
            .fillMaxWidth()
            .background(c.surface),
    ) {
        QsDivider()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp)) {
            val amounts = Modifier.semantics(mergeDescendants = true) {
                contentDescription = income.liveDescription
                liveRegion = LiveRegionMode.Polite
            }
            if (large) {
                Column(amounts.padding(top = 4.dp)) {
                    CompactIncomeRow(stringResource(R.string.retirement_spend_down), income.spendDownAfterTax)
                    CompactIncomeRow(stringResource(R.string.retirement_keep_principal), income.keepPrincipalAfterTax)
                }
                TaxLine(income.compactFromPrefix, income.taxLink, income.taxLinkDescription, onAction)
            } else {
                TaxLine(income.fromPrefix, income.taxLink, income.taxLinkDescription, onAction)
                Row(amounts.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IncomeColumn(stringResource(R.string.retirement_spend_down), income.spendDownAfterTax, income.spendDownBeforeTax, Modifier.weight(1f))
                    IncomeColumn(stringResource(R.string.retirement_keep_principal), income.keepPrincipalAfterTax, income.keepPrincipalBeforeTax, Modifier.weight(1f))
                }
            }
        }
        if (large) {
            QsDivider()
            ExpandableNavigationRow(
                title = stringResource(R.string.retirement_returns),
                expanded = expanded,
                onToggle = { onAction(RetirementAction.ToggleReturns) },
                trailing = d.returnsSummary,
            ) {
                ReturnSliders(d, onAction)
            }
        } else {
            QsDivider()
            ReturnSliders(d, onAction)
        }
    }
}

@Composable
private fun TaxLine(prefix: String, link: String, linkDescription: String, onAction: (RetirementAction) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(prefix, style = QsTheme.type.caption, color = QsTheme.colors.muted)
        QsTextButton(
            link,
            onClick = { onAction(RetirementAction.OpenTax) },
            accessibilityLabel = linkDescription,
            modifier = Modifier.offset(x = (-8).dp),
        )
    }
}

@Composable
private fun IncomeColumn(label: String, afterTax: String, beforeTax: String, modifier: Modifier) {
    val c = QsTheme.colors
    Column(modifier) {
        Text(label, style = QsTheme.type.captionMedium, color = c.ink)
        MoneyText(afterTax, style = QsTheme.type.detailTitle)
        Text(beforeTax, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = c.muted)
    }
}

@Composable
private fun CompactIncomeRow(label: String, afterTax: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = QsTheme.type.body, color = QsTheme.colors.ink, modifier = Modifier.weight(1f))
        MoneyText(afterTax, style = QsTheme.type.monthTitle.copy(fontSize = 20.sp))
    }
}

@Composable
private fun ReturnSliders(d: DockModel, onAction: (RetirementAction) -> Unit) {
    val release = { onAction(RetirementAction.ReleaseReturns) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (isLargeFontScale()) 0.dp else 6.dp, bottom = 4.dp)) {
        ReturnSlider(stringResource(R.string.retirement_before_retirement), d.roiBeforeBp, d.roiBeforeText, RetirementMath.ROI_BEFORE_MAX_BP, release) {
            onAction(RetirementAction.DragReturnBefore(it))
        }
        ReturnSlider(stringResource(R.string.retirement_after_retirement), d.roiAfterBp, d.roiAfterText, RetirementMath.ROI_AFTER_MAX_BP, release) {
            onAction(RetirementAction.DragReturnAfter(it))
        }
    }
}

/** Drags recompute on device; the value saves on release (no Undo). */
@Composable
private fun ReturnSlider(label: String, bp: Int, text: String, maxBp: Int, onRelease: () -> Unit, onDrag: (Int) -> Unit) {
    // At large text the sliders sit in the collapsed dock's Returns row: no 0% / 15% row under each (the value says it).
    val large = isLargeFontScale()
    QsSlider(
        label = label,
        value = bp / 100f,
        valueText = text,
        onValueChange = { onDrag((it * 100).roundToInt()) },
        valueRange = 0f..maxBp / 100f,
        steps = sliderSteps(0, maxBp, RetirementMath.ROI_STEP_BP),
        startLabel = if (large) null else "0%",
        endLabel = if (large) null else RetirementDisplay.percent(maxBp),
        onValueChangeFinished = onRelease,
        accessibilityValue = stringResource(R.string.retirement_return_value, text),
        sideLabelWidth = 118.dp,
        valueNote = stringResource(R.string.retirement_return_of, RetirementDisplay.percent(maxBp)),
    )
}

// ---- Previews ----

@Preview(widthDp = 393, heightDp = 851)
@Composable
private fun RetirementPreview() {
    val data = FakeQualitySpendData()
    QualitySpendTheme {
        RetirementScreen(retirementUiState(Loadable(data.retirement), YearMonth(2026, 12), TimeZone.UTC), onBack = {}, onAction = {})
    }
}
