package com.qualityspend.app.feature.transactions

import com.qualityspend.app.ui.designsystem.components.PickerRowMinHeight
import com.qualityspend.app.ui.designsystem.components.PickerList
import kotlinx.datetime.LocalDate
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.OptionRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.QsDatePickerDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsFilterChip
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

@Composable
fun FilterSheetContent(state: TransactionsUiState, sheet: FilterSheet, onAction: (TransactionsAction) -> Unit, asSheet: Boolean = true) {
    if (sheet == FilterSheet.Date) {
        DateFilterSheet(state, onAction, asSheet)
        return
    }
    val any = stringResource(if (sheet == FilterSheet.Category) R.string.categories_any else R.string.txns_any_account)
    FeatureSheet(
        title = stringResource(if (sheet == FilterSheet.Category) R.string.txns_filter_category_sheet else R.string.txns_filter_account_sheet),
        onDismiss = { onAction(TransactionsAction.CloseSheet) },
        asSheet = asSheet,
    ) {
        val options = (if (sheet == FilterSheet.Category) state.categoryOptions else state.accountOptions)
            .map { if (it.id == null) it.copy(name = any) else it }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            PickerList(options, onPick = { o ->
                onAction(if (sheet == FilterSheet.Category) TransactionsAction.PickCategory(o.id) else TransactionsAction.PickAccount(o.id))
            })
        }
    }
}

/**
 * "Date": any time, a custom range (one dialog), a year chip, or a month. Every choice applies at
 * once and closes the sheet (no Done button), like the category and account sheets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateFilterSheet(state: TransactionsUiState, onAction: (TransactionsAction) -> Unit, asSheet: Boolean) {
    val dates = state.filters.dates
    var rangeOpen by rememberSaveable { mutableStateOf(false) }
    FeatureSheet(
        title = stringResource(R.string.txns_filter_date_sheet),
        onDismiss = { onAction(TransactionsAction.CloseSheet) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QsListCard(Modifier.selectableGroup()) {
                OptionRow(stringResource(R.string.txns_date_any), dates == null, { onAction(TransactionsAction.PickDates(null)) }, Modifier.heightIn(min = PickerRowMinHeight))
                QsDivider()
                OptionRow(
                    stringResource(R.string.txns_date_range),
                    dates is DateFilter.Range,
                    { rangeOpen = true },
                    Modifier.heightIn(min = PickerRowMinHeight),
                    subtitle = (dates as? DateFilter.Range)?.label ?: stringResource(R.string.txns_date_range_hint),
                    icon = QsIcons.Calendar,
                )
            }
            SectionHeader(stringResource(R.string.txns_date_year))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.yearOptions.forEach { y ->
                    QsFilterChip(y.toString(), dates == DateFilter.InYear(y), { onAction(TransactionsAction.PickDates(DateFilter.InYear(y))) }, role = Role.RadioButton)
                }
            }
            SectionHeader(stringResource(R.string.txns_date_month))
            QsListCard(state.monthOptions, Modifier.selectableGroup()) { m ->
                OptionRow(Formatters.monthTitle(m), dates == DateFilter.InMonth(m), { onAction(TransactionsAction.PickDates(DateFilter.InMonth(m))) }, Modifier.heightIn(min = PickerRowMinHeight))
            }
        }
    }
    if (rangeOpen) {
        DateRangeDialog(
            initial = dates as? DateFilter.Range,
            today = state.today,
            onDismiss = { rangeOpen = false },
            onPick = { range ->
                rangeOpen = false
                onAction(TransactionsAction.PickDates(range))
            },
        )
    }
}

internal const val DAY_MS = 86_400_000L
internal fun LocalDate.utcMillis(): Long = toEpochDays().toLong() * DAY_MS
internal fun localDateOf(utcMillis: Long): LocalDate = LocalDate.fromEpochDays((utcMillis / DAY_MS).toInt())

/** Material date-range picker in our colors; one tap on a day picks a single-day range. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRangeDialog(initial: DateFilter.Range?, today: LocalDate?, onDismiss: () -> Unit, onPick: (DateFilter.Range) -> Unit) {
    val c = QsTheme.colors
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initial?.from?.utcMillis(),
        initialSelectedEndDateMillis = initial?.to?.utcMillis(),
        initialDisplayedMonthMillis = (initial?.from ?: today)?.utcMillis(),
    )
    val colors = DatePickerDefaults.colors(
        containerColor = c.surface,
        titleContentColor = c.muted,
        headlineContentColor = c.ink,
        weekdayContentColor = c.muted,
        subheadContentColor = c.muted,
        navigationContentColor = c.ink,
        yearContentColor = c.ink,
        dayContentColor = c.ink,
        selectedDayContainerColor = c.accent,
        selectedDayContentColor = c.onAccent,
        dayInSelectionRangeContainerColor = c.accentSoft,
        dayInSelectionRangeContentColor = c.ink,
        todayContentColor = c.accent,
        todayDateBorderColor = c.accent,
        dividerColor = c.hairline,
    )
    val start = picker.selectedStartDateMillis
    QsDatePickerDialog(
        onDismiss = onDismiss,
        confirmButton = {
            QsTextButton(
                stringResource(R.string.txns_date_range_apply),
                { start?.let { s -> onPick(DateFilter.range(localDateOf(s), localDateOf(picker.selectedEndDateMillis ?: s))) } },
                enabled = start != null,
            )
        },
        dismissButton = { QsTextButton(stringResource(R.string.common_cancel), onDismiss, muted = true) },
        colors = colors,
    ) {
        DateRangePicker(
            state = picker,
            modifier = Modifier.weight(1f),
            colors = colors,
            title = { Text(stringResource(R.string.txns_date_range), style = QsTheme.type.captionMedium, color = c.muted, modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
        )
    }
}
