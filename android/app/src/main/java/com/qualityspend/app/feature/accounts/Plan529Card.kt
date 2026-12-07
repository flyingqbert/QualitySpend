package com.qualityspend.app.feature.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.stringResource
import com.qualityspend.app.R
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.common.AmountsPeekButton
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.PeekFade
import com.qualityspend.app.ui.designsystem.components.BalanceAreaChart
import com.qualityspend.app.ui.designsystem.components.BalanceMarker
import com.qualityspend.app.ui.designsystem.components.BalanceSeries
import com.qualityspend.app.ui.designsystem.components.ChartKeyItem
import com.qualityspend.app.ui.designsystem.components.ChartTick
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.MarkerDot
import com.qualityspend.app.ui.designsystem.components.MonthGridPicker
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSlider
import com.qualityspend.app.ui.designsystem.components.QsStepper
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.sliderSteps
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.Plan529Display
import com.qualityspend.shared.display.Plan529Editor
import com.qualityspend.shared.display.Plan529Section
import com.qualityspend.shared.display.Plan529Summary
import com.qualityspend.shared.display.Plan529Table
import com.qualityspend.shared.display.Plan529View
import com.qualityspend.shared.display.Plan529ViewKind
import com.qualityspend.shared.model.Plan529Math
import kotlin.math.roundToInt

/** Value labels reserve room for "$000K", so masking them (Hide balances) never moves the plot. */
private const val Y_LABEL_CHARS = 5

/**
 * The 529 "Projection" section (design/529-projection/projection.md §2.2–§2.5): the chart card and the yearly draw
 * first, the owner's controls under them (each saves on its own), or a member's read-only values. [onTogglePeek] is the
 * section's one Hide balances Eye.
 */
@Composable
internal fun ProjectionSection(model: Plan529SectionModel, onAction: (AccountsAction) -> Unit, onTogglePeek: () -> Unit) {
    val c = QsTheme.colors
    val section = model.section
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(Plan529Display.SECTION, style = QsTheme.type.label, color = c.muted, modifier = Modifier.semantics { heading() })
        val shown = model.shown
        if (shown == null) {
            // A member before setup.
            QsCard { Text(section.notSavedText.orEmpty(), style = QsTheme.type.body, color = c.muted) }
            return@Column
        }
        val view = shown.value.view
        when (view?.kind) {
            Plan529ViewKind.Projection -> {
                Plan529ChartCard(shown, view, model.showTable, onAction, onTogglePeek)
                view.summary?.let { Plan529SummaryCard(shown, it) }
            }
            Plan529ViewKind.Ended -> QsCard {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(view.message.orEmpty(), style = QsTheme.type.body, color = c.ink)
                    if (section.editable) {
                        QsTextButton(Plan529Display.ENDED_ACTION, onClick = { onAction(AccountsAction.OpenDrawStart) }, modifier = Modifier.offset(x = (-12).dp))
                    }
                }
            }
            Plan529ViewKind.NoBalance -> QsCard { Text(view.message.orEmpty(), style = QsTheme.type.body, color = c.muted) }
            null -> Unit
        }
        if (section.showSetupButton) {
            QsPrimaryButton(Plan529Display.SETUP_BUTTON, { onAction(AccountsAction.OpenDrawStart) }, Modifier.fillMaxWidth(), size = QsButtonSize.Medium)
        }
        if (section.editable && section.inputs != null) Plan529Inputs(section, onAction)
        shown.value.values?.let { values ->
            // No chart to carry the Eye (no balance yet, or ended): the monthly amount's row carries it.
            val eyeHere = view?.kind != Plan529ViewKind.Projection
            QsListCard {
                values.forEachIndexed { i, row ->
                    if (i > 0) QsDivider()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = if (eyeHere && shown.peekable && i == values.lastIndex) 4.dp else 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            Modifier.weight(1f).padding(vertical = 12.dp).semantics(mergeDescendants = true) { contentDescription = row.spoken },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(row.label, style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                            Text(row.value, style = QsTheme.type.body.copy(fontFeatureSettings = TabularNumbers), color = c.muted, textAlign = TextAlign.End)
                        }
                        if (eyeHere && i == values.lastIndex) AmountsPeekButton(shown, onTogglePeek)
                    }
                }
            }
        }
        section.memberNote?.let { HelperText(it) }
    }
}

/** Readout (scrub to read a month) + Eye, the accent chart, its key and "Table". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Plan529ChartCard(item: Hideable<Plan529Shown>, view: Plan529View, showTable: Boolean, onAction: (AccountsAction) -> Unit, onPeek: () -> Unit) {
    val c = QsTheme.colors
    val chart = view.chart ?: return
    val large = isLargeFontScale()
    var scrub by remember(chart.x) { mutableStateOf<Int?>(null) }
    val x = remember(chart.x) { chart.x.map { it.toFloat() } }
    val series = remember(chart.values, c) { listOf(BalanceSeries(chart.values.map { it.cents / 100f }, line = c.accent, fill = c.accentSoft)) }
    val markers = remember(chart.markers, c) { chart.markers.map { BalanceMarker(it.x.toFloat(), it.value.cents / 100f, c.accent, it.filled) } }
    val yTicks = remember(chart.axis) { chart.axis.ticks.map { ChartTick(it.value.cents / 100f, it.label) } }
    val xTicks = remember(chart.xTicks) { chart.xTicks.map { ChartTick(it.x.toFloat(), it.label) } }
    val xTicksLarge = remember(chart.xTicksLarge) { chart.xTicksLarge.map { ChartTick(it.x.toFloat(), it.label) } }
    // Hide balances: the Eye trails the readout line; the top padding shrinks so the card grows less than the 48dp.
    QsCard(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = if (item.peekable) 0.dp else 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = if (large) Alignment.Top else Alignment.CenterVertically) {
            PeekFade(item, Modifier.weight(1f).padding(top = if (large && item.peekable) 12.dp else 0.dp)) { m ->
                val v = m.view ?: return@PeekFade
                val readout = scrub?.let { v.chart?.scrubReadouts?.getOrNull(it) } ?: v.readout.orEmpty()
                val spoken = scrub?.let { v.chart?.scrubSpoken?.getOrNull(it) } ?: v.readoutSpoken.orEmpty()
                Text(
                    readout,
                    style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers),
                    color = c.ink,
                    modifier = Modifier
                        .padding(bottom = if (item.peekable) 0.dp else 4.dp)
                        .semantics {
                            contentDescription = spoken
                            if (scrub != null) liveRegion = LiveRegionMode.Polite
                        },
                )
            }
            AmountsPeekButton(item, onPeek, Modifier.offset(x = 8.dp))
        }
        BalanceAreaChart(
            x = x,
            series = series,
            yMax = chart.axis.max.cents / 100f,
            yTicks = yTicks,
            xTicks = xTicks,
            xTicksLarge = xTicksLarge,
            description = chart.description,
            scrub = scrub,
            onScrub = { scrub = it },
            markers = markers,
            yLabelChars = Y_LABEL_CHARS,
        )
        val keys = @Composable {
            chart.keys.forEach { key ->
                ChartKeyItem(key) { MarkerDot(filled = key == Plan529Display.KEY_DRAWS_START) }
            }
        }
        val table = @Composable { m: Modifier ->
            QsTextButton(
                if (showTable) Plan529Display.TABLE_HIDE else Plan529Display.TABLE_SHOW,
                onClick = { onAction(AccountsAction.TogglePlanTable) },
                accessibilityLabel = if (showTable) Plan529Display.TABLE_HIDE_SPOKEN else Plan529Display.TABLE_SHOW_SPOKEN,
                modifier = m,
            )
        }
        if (large) {
            // At 1.5× the key wraps and Table drops under it.
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { keys() }
            table(Modifier.offset(x = (-12).dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { keys() }
                table(Modifier.offset(x = 8.dp))
            }
        }
        if (showTable) PeekFade(item) { m -> m.view?.table?.let { Plan529TableView(it, Modifier.padding(bottom = 8.dp)) } }
    }
}

/** "$21,880 a year" / "for 4 years, Aug 2031 – Jul 2035" / "Based on today's balance of $32,410": one TalkBack stop. */
@Composable
private fun Plan529SummaryCard(item: Hideable<Plan529Shown>, summary: Plan529Summary) {
    val c = QsTheme.colors
    val peeked = item.peekable && !item.hidden
    QsCard(
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = summary.spoken
            // The real sentence is announced once on peek; masking again is silent.
            if (peeked) liveRegion = LiveRegionMode.Polite
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (summary.detail != null) {
                Text(summary.headline, style = QsTheme.type.bodyStrong.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
                Text(summary.detail!!, style = QsTheme.type.body, color = c.muted)
            } else {
                // "Nothing to draw yet. Add money each month to see a payout."
                Text(summary.headline, style = QsTheme.type.body, color = c.ink)
            }
            Text(summary.basis, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = c.muted)
        }
    }
}

/**
 * Year · Added · Drawn · End balance. Year is as wide as "0000" (or its header), the amounts share the rest. Each row
 * reads as one line. At large text (1.5×) the year goes on its own line over compact amounts ("$16.1K"), so the three
 * amount columns get the whole width.
 */
@Composable
private fun Plan529TableView(table: Plan529Table, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    // Keyed on the font scale, not the width: full cents wrap mid-number at 1.5× on any phone.
    val compact = isLargeFontScale()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cell = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers)
    val head = QsTheme.type.captionStrong.copy(fontFeatureSettings = TabularNumbers)
    val yearWidth = remember(table.header, cell, head, density) {
        with(density) { maxOf(measurer.measure("0000", cell).size.width, measurer.measure(table.header.first(), head).size.width).toDp() }
    }
    Column(modifier.fillMaxWidth().padding(top = 4.dp)) {
        TableRow(if (compact) table.header.drop(1) else table.header, header = true, if (compact) null else yearWidth, Modifier.semantics { heading() })
        table.rows.forEach { row ->
            QsDivider()
            if (compact) {
                Column(Modifier.semantics(mergeDescendants = true) { contentDescription = row.spoken }.padding(top = 6.dp)) {
                    Text(row.year, style = head, color = c.ink)
                    TableRow(listOf(row.addedCompact, row.drawnCompact, row.endBalanceCompact), header = false, null, Modifier)
                }
            } else {
                TableRow(listOf(row.year, row.added, row.drawn, row.endBalance), header = false, yearWidth, Modifier.semantics(mergeDescendants = true) { contentDescription = row.spoken })
            }
        }
    }
}

/** One table line; with [yearWidth] the first cell is the year (start-aligned), the rest share the width, end-aligned. */
@Composable
private fun TableRow(cells: List<String>, header: Boolean, yearWidth: Dp?, modifier: Modifier) {
    val c = QsTheme.colors
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.forEachIndexed { i, cell ->
            val year = yearWidth != null && i == 0
            Text(
                cell,
                style = (if (header) QsTheme.type.captionStrong else QsTheme.type.caption).copy(fontFeatureSettings = TabularNumbers),
                color = if (header) c.muted else c.ink,
                textAlign = if (year) TextAlign.Start else TextAlign.End,
                modifier = if (year) Modifier.width(yearWidth!!) else Modifier.weight(1f),
            )
        }
    }
}

/** Draws start, Years of draws, Growth, Added each month: each saves on its own (no Save, no Done). */
@Composable
private fun Plan529Inputs(section: Plan529Section, onAction: (AccountsAction) -> Unit) {
    val c = QsTheme.colors
    val inputs = section.inputs ?: return
    val large = isLargeFontScale()
    QsListCard {
        NavigationRow(
            title = Plan529Display.DRAW_START_LABEL,
            onClick = { onAction(AccountsAction.OpenDrawStart) },
            // At 1.5× the month goes under the label.
            trailing = if (large) null else inputs.drawStart,
            subtitle = if (large) inputs.drawStart else null,
            modifier = Modifier.semantics { contentDescription = inputs.drawStartSpoken },
        )
        QsDivider()
        val stepper = @Composable {
            QsStepper(
                value = inputs.years,
                label = Plan529Display.YEARS_LABEL,
                onDecrement = { onAction(AccountsAction.StepDrawYears(-1)) },
                onIncrement = { onAction(AccountsAction.StepDrawYears(1)) },
                canDecrement = section.canFewerYears,
                canIncrement = section.canMoreYears,
                valueDescription = inputs.yearsSpoken,
            )
        }
        if (large) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(Plan529Display.YEARS_LABEL, style = QsTheme.type.bodyMedium, color = c.ink)
                stepper()
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Plan529Display.YEARS_LABEL, style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                stepper()
            }
        }
        QsDivider()
        QsSlider(
            label = Plan529Display.GROWTH_LABEL,
            value = section.growthBp / 100f,
            valueText = inputs.growth,
            onValueChange = { onAction(AccountsAction.DragGrowth((it * 100).roundToInt())) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            valueRange = 0f..Plan529Math.GROWTH_MAX_BP / 100f,
            steps = sliderSteps(0, Plan529Math.GROWTH_MAX_BP, Plan529Math.GROWTH_STEP_BP),
            // At 1.5× the value text says it.
            startLabel = if (large) null else inputs.growthMin,
            endLabel = if (large) null else inputs.growthMax,
            onValueChangeFinished = { onAction(AccountsAction.ReleaseGrowth) },
            accessibilityValue = inputs.growthSpoken,
        )
        QsDivider()
        var focused by remember { mutableStateOf(false) }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QsTextField(
                value = section.contributionText,
                onValueChange = { onAction(AccountsAction.EditContribution(it)) },
                label = Plan529Display.CONTRIBUTION_LABEL,
                // Blur saves too (tapping anywhere else).
                modifier = Modifier.onFocusChanged {
                    if (focused && !it.hasFocus) onAction(AccountsAction.CommitContribution)
                    focused = it.hasFocus
                },
                placeholder = Plan529Display.CONTRIBUTION_PLACEHOLDER,
                prefix = "$",
                numeric = true,
                error = section.contributionError,
                onImeAction = { onAction(AccountsAction.CommitContribution) },
            )
            HelperText(Plan529Display.CONTRIBUTION_HELPER)
        }
    }
}

/**
 * The draw start month grid, in place of the settings sheet (closing it goes back). Tapping a month saves and returns;
 * before setup the example month is outlined as a hint, not selected.
 */
@Composable
internal fun DrawStartSheet(accountTitle: String, editor: Plan529Editor, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = Plan529Display.EDITOR_TITLE,
        onDismiss = { onAction(AccountsAction.CloseDrawStart) },
        subtitle = accountTitle,
        asSheet = asSheet,
    ) {
        MonthGridPicker(
            selected = editor.selected,
            onPick = { onAction(AccountsAction.PickDrawStart(it)) },
            initialYear = editor.initialYear,
            isEnabled = { it in editor.rangeStart..editor.rangeEnd },
            hint = editor.hint,
            hintLabel = stringResource(R.string.accounts_plan529_example_month),
        )
    }
}
