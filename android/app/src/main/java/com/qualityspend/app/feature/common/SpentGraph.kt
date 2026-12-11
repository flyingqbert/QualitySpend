package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.components.ChartKeyItem
import com.qualityspend.app.ui.designsystem.components.LineMark
import com.qualityspend.app.ui.designsystem.components.PickerList
import com.qualityspend.app.ui.designsystem.components.PickerOption
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.SpendingChart
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.display.SpendingChartModel
import com.qualityspend.shared.prefs.SpendingGraph

/*
 * A month's spending graph, its gear and the sheet that picks which one: Overview's Spent card and a category's month
 * (Budgets) show the same, from the same setting (`SpendingGraphStore`).
 */

/** What the graph says (the day under the finger while dragging), the chart, and its key. Nothing for [SpendingGraph.None]. */
@Composable
internal fun SpentGraph(chart: SpendingChartModel, graph: SpendingGraph) {
    if (graph == SpendingGraph.None) return
    val daily = graph == SpendingGraph.Daily
    val c = QsTheme.colors
    var scrub by remember(chart, daily) { mutableStateOf<Int?>(null) }
    val headline = scrub?.let { if (daily) chart.dailyAt(it) else chart.totalAt(it) } ?: (if (daily) chart.dailyHeadline else chart.totalHeadline)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            headline.orEmpty(),
            style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
            color = c.ink,
            // Large text wraps some of these: always two lines there, so dragging never moves the chart.
            minLines = if (isLargeFontScale()) 2 else 1,
            // The chart's description says it.
            modifier = Modifier.clearAndSetSemantics {},
        )
        SpendingChart(
            values = if (daily) chart.daily else chart.totals,
            days = chart.days,
            dayTicks = chart.dayTicks,
            description = if (daily) chart.dailyDescription else chart.totalDescription,
            scrub = scrub,
            onScrub = { scrub = it },
            bars = daily,
            compareTo = if (daily) emptyList() else chart.previousTotals,
        )
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (daily) {
                Text(SpendingChartDisplay.DAILY_KEY, style = QsTheme.type.caption, color = c.muted)
            } else {
                ChartKeyItem(chart.monthLabel) { LineMark(dashed = false) }
                chart.previousLabel?.let { ChartKeyItem(it) { LineMark(dashed = true) } }
            }
        }
    }
}

/** The gear at the end of the card's heading line: opens [GraphPickerSheet]. */
@Composable
internal fun GraphGear(onClick: () -> Unit) {
    // A 48dp target in a line-high box: it reaches into the card's padding instead of growing the row.
    Box(Modifier.padding(start = 8.dp).size(width = 22.dp, height = 20.dp), contentAlignment = Alignment.Center) {
        QsIconButton(QsIcons.Settings, SpendingChartDisplay.SETTINGS_A11Y, onClick, Modifier.requiredSize(48.dp))
    }
}

/** Which graph to show. A tap picks and closes. */
@Composable
fun GraphPickerSheet(selected: SpendingGraph?, onPick: (SpendingGraph) -> Unit, onDismiss: () -> Unit, asSheet: Boolean = true) {
    FeatureSheet(SpendingChartDisplay.SHEET_TITLE, onDismiss = onDismiss, asSheet = asSheet) {
        PickerList(
            options = SpendingGraph.entries.map { PickerOption(it, it.title, selected = it == selected, subtitle = it.subtitle) },
            onPick = { o -> onPick(o.id) },
        )
    }
}
