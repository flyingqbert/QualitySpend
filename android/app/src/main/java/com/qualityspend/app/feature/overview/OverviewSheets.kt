package com.qualityspend.app.feature.overview

import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons

@Composable
fun MonthPickerSheet(state: OverviewUiState, onAction: (OverviewAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(stringResource(R.string.overview_month_sheet), onDismiss = { onAction(OverviewAction.CloseMonthPicker) }, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(
                options = state.monthOptions.map { (m, title) -> PickerOption(m, title, selected = m == state.month) },
                onPick = { o -> onAction(OverviewAction.PickMonth(o.id)) },
            )
        }
    }
}

/** The Spent card's gear: which graph it shows. A tap picks and closes. */
@Composable
fun GraphPickerSheet(selected: SpendingGraph?, onAction: (OverviewAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(SpendingChartDisplay.SHEET_TITLE, onDismiss = { onAction(OverviewAction.CloseGraphPicker) }, asSheet = asSheet) {
        PickerList(
            options = SpendingGraph.entries.map { PickerOption(it, it.title, selected = it == selected, subtitle = it.subtitle) },
            onPick = { o -> onAction(OverviewAction.PickGraph(o.id)) },
        )
    }
}

/** "Recent transactions" (last 2 days) from the Spent card; rows open the transaction. */
@Composable
fun RecentTransactionsSheet(
    state: RecentSheetState,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
    asSheet: Boolean = true,
) {
    FeatureSheet(
        title = stringResource(R.string.overview_recent_title),
        subtitle = stringResource(R.string.overview_recent_subtitle),
        onDismiss = onDismiss,
        asSheet = asSheet,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.loading -> SkeletonList(rows = 4)
                state.error != null -> ErrorState(state.error, onRetry = onRetry)
                state.days.isEmpty() -> EmptyState(
                    title = stringResource(R.string.overview_recent_empty_title),
                    body = stringResource(R.string.overview_recent_empty_body),
                    icon = QsIcons.Clock,
                )
                else -> state.days.forEach { day ->
                    SectionHeader(day.header)
                    QsListCard(day.rows) { row ->
                        TransactionRow(row, onClick = { onOpen(row.id) })
                    }
                }
            }
        }
    }
}
