package com.qualityspend.app.feature.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.AnimatedRows
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.components.qsAnimateItem
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.UpcomingDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.model.UpcomingList
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun UpcomingRoute(
    onBack: () -> Unit,
    /** A charge in the series sheet: its purchase. */
    onOpenTransaction: (String) -> Unit,
    vm: UpcomingViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val sheet by vm.sheet.collectAsStateWithLifecycle()
    val seriesMessage by vm.series.message.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onAction(UpcomingAction.Resumed) }
    MessageEffect(state.message, onShown = { vm.onAction(UpcomingAction.MessageShown) })
    MessageEffect(seriesMessage, onShown = vm.series::messageShown, onUndo = vm.series::undo)
    UpcomingScreen(state, vm::onAction, onBack)
    sheet?.let { s ->
        UpcomingSeriesSheet(
            s,
            onDismiss = vm.series::close,
            onOpenCharge = { id ->
                vm.series.close()
                onOpenTransaction(id)
            },
            onRetryCharges = vm.series::retryCharges,
            onNotRecurring = vm.series::notRecurring,
        )
    }
}

/**
 * Upcoming (plan §3.2): Late, Next 30 days (with its total), Later, Date unknown, then the hidden merchants and a note
 * on where the list comes from. Empty sections are left out. Stateless; previews and Paparazzi render this.
 */
@Composable
fun UpcomingScreen(
    state: UpcomingUiState,
    onAction: (UpcomingAction) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(UpcomingDisplay.TITLE, onBack = onBack, backLabel = stringResource(R.string.upcoming_back))
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(UpcomingAction.Sync) }, modifier = Modifier.weight(1f)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val error = state.content.error
                when {
                    state.content.loading -> item("loading") { SkeletonList(rows = 6) }
                    error != null -> item("error") { ErrorState(error, onRetry = { onAction(UpcomingAction.Retry) }) }
                    else -> {
                        state.content.staleError?.let { e ->
                            item("banner") { InlineErrorBanner(e, onRetry = { onAction(UpcomingAction.Retry) }) }
                        }
                        if (state.content.empty) {
                            item("empty") {
                                EmptyState(UpcomingDisplay.EMPTY_TITLE, UpcomingDisplay.EMPTY_BODY, icon = QsIcons.Calendar)
                            }
                        }
                        state.content.sections.forEach { section ->
                            item(section.section.name) {
                                Column(qsAnimateItem(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SectionHeader(section.title, Modifier.padding(top = 8.dp))
                                    QsListCard {
                                        AnimatedRows(section.rows, key = { it.id }) { row ->
                                            UpcomingRow(row) { onAction(UpcomingAction.OpenSeries(it)) }
                                        }
                                    }
                                }
                            }
                        }
                        if (state.content.dismissed.isNotEmpty()) {
                            item("dismissed") { DismissedCard(state, onAction, qsAnimateItem(Modifier.padding(top = 8.dp))) }
                        }
                        if (!state.content.empty) {
                            item("note") { InfoNote(UpcomingDisplay.INFO_NOTE, QsIcons.Tag, Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** "Not recurring · 2": expands in place to the hidden merchants, each with "Bring back". */
@Composable
private fun DismissedCard(state: UpcomingUiState, onAction: (UpcomingAction) -> Unit, modifier: Modifier = Modifier) {
    val n = state.content.dismissed.size
    QsListCard(modifier) {
        ExpandableNavigationRow(
            UpcomingDisplay.NOT_RECURRING,
            expanded = state.dismissedOpen,
            onToggle = { onAction(UpcomingAction.ToggleDismissed) },
            trailing = n.toString(),
            accessibilityLabel = pluralStringResource(R.plurals.upcoming_hidden_a11y, n, n),
        ) {
            AnimatedRows(state.content.dismissed, key = { it.id }, dividerBeforeFirst = true) { row ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.merchant, style = QsTheme.type.bodyMedium, color = QsTheme.colors.ink, modifier = Modifier.weight(1f))
                    QsTextButton(
                        UpcomingDisplay.BRING_BACK,
                        { onAction(UpcomingAction.BringBack(row.id)) },
                        accessibilityLabel = stringResource(R.string.upcoming_bring_back_a11y, row.merchant),
                    )
                }
            }
        }
    }
}

// ---------- previews and snapshots

/** The sample list (Sat, Nov 28) as the screen shows it. */
fun previewUpcomingState(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    source: Loadable<UpcomingList> = Loadable(data.upcoming),
    dismissedOpen: Boolean = false,
): UpcomingUiState = upcomingUiState(source, data.today, dismissedOpen)

/** The card on Overview from the sample list. */
fun previewUpcomingCard(
    data: FakeQualitySpendData = FakeQualitySpendData(),
    source: Loadable<UpcomingList> = Loadable(data.upcoming),
): UpcomingCardModel? = com.qualityspend.shared.display.upcomingCard(source, data.today, isCurrentMonth = true)

/** A series sheet from the sample list, with its sample charges (or [charges] for the loading / error states). */
fun previewUpcomingSheet(
    id: String = FakeUpcoming.XCEL,
    data: FakeQualitySpendData = FakeQualitySpendData(),
    list: UpcomingList = data.upcoming,
    charges: Loadable<List<com.qualityspend.shared.model.Transaction>> = Loadable(FakeUpcoming.charges[id].orEmpty()),
): UpcomingSheetUiState? {
    val backend = com.qualityspend.shared.fake.FakeBackend(data)
    return com.qualityspend.shared.display.upcomingSheet(list, id, data.today, charges, backend.categories::nameOf, backend.labelsRepo::nameOf)
}

@Preview(widthDp = 390, heightDp = 1000)
@Composable
private fun UpcomingPreview() {
    QualitySpendTheme { UpcomingScreen(previewUpcomingState(dismissedOpen = true), {}, {}) }
}
