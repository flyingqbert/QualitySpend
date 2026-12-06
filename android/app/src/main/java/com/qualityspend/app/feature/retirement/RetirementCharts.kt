package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.RetirementPartDisplay
import com.qualityspend.shared.display.RetirementPartKind
import com.qualityspend.shared.display.RetirementTable
import kotlin.math.roundToInt

/** Chart and lane labels: 11sp muted (they grow with the font scale). */
@Composable
private fun axisStyle(): TextStyle = QsTheme.type.caption.copy(fontSize = 11.sp, color = QsTheme.colors.muted, fontFeatureSettings = TabularNumbers)

// ---------------------------------------------------------------------------------------------
// Stacked balance over time
// ---------------------------------------------------------------------------------------------

/**
 * The 120dp stacked balance-over-time chart: one band per person (person colors, the top line 2dp), a hollow dot where
 * someone stops working and a filled one where withdrawals start. Dragging across it reports the year index under the
 * finger ([onScrub]; null on release) and draws a line and a dot on the total. TalkBack reads [RetirementChartModel.description]
 * (the table is the full answer).
 */
@Composable
fun RetirementBalanceChart(chart: RetirementChartModel, scrub: Int?, onScrub: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val measurer = rememberTextMeasurer()
    val style = axisStyle()
    val density = LocalDensity.current
    val yLabels = remember(chart, style, density) { chart.yTicks.map { measurer.measure(it.label, style) } }
    val xTicks = if (large) chart.xTicksLarge else chart.xTicks
    val xLabels = remember(xTicks, style, density) { xTicks.map { measurer.measure(it.toString(), style) } }
    val left = with(density) { (yLabels.maxOfOrNull { it.size.width } ?: 0) + 6.dp.toPx() }
    val right = with(density) { 6.dp.toPx() }
    val top = with(density) { 8.dp.toPx() }
    val bottom = with(density) { (xLabels.firstOrNull()?.size?.height ?: 0) + 6.dp.toPx() }
    val x0 = chart.years.first().toFloat()
    val x1 = chart.years.last().toFloat().coerceAtLeast(x0 + 1)

    fun indexAt(x: Float, width: Float): Int {
        val year = x0 + (x - left) / (width - left - right) * (x1 - x0)
        return (year - x0).roundToInt().coerceIn(0, chart.years.lastIndex)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (large) 140.dp else 120.dp)
            .pointerInput(chart) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrub(indexAt(it.x, size.width.toFloat())) },
                    onDragEnd = { onScrub(null) },
                    onDragCancel = { onScrub(null) },
                ) { change, _ -> onScrub(indexAt(change.position.x, size.width.toFloat())) }
            }
            .pointerInput(chart) {
                detectTapGestures(onPress = {
                    onScrub(indexAt(it.x, size.width.toFloat()))
                    tryAwaitRelease()
                    onScrub(null)
                })
            }
            .semantics { contentDescription = chart.description },
    ) {
        val w = size.width
        val h = size.height
        fun x(year: Float) = left + (year - x0) / (x1 - x0) * (w - left - right)
        fun y(v: Float) = top + (1 - v / chart.yMax) * (h - top - bottom)

        chart.yTicks.forEachIndexed { i, t ->
            drawLine(c.hairline, Offset(left, y(t.value)), Offset(w - right, y(t.value)), strokeWidth = 1.dp.toPx())
            val l = yLabels[i]
            drawText(l, topLeft = Offset(left - 6.dp.toPx() - l.size.width, y(t.value) - l.size.height / 2f))
        }
        xTicks.forEachIndexed { i, yr ->
            val l = xLabels[i]
            val cx = x(yr.toFloat())
            val lx = when {
                i == 0 -> cx
                cx + l.size.width / 2f > w -> w - l.size.width
                else -> cx - l.size.width / 2f
            }
            drawText(l, topLeft = Offset(lx, h - l.size.height.toFloat()))
        }

        val fillAlpha = if (c.isDark) 0.38f else 0.22f
        var below = chart.years.map { 0f }
        chart.tops.forEachIndexed { i, tops ->
            val color = c.person(chart.slots[i])
            val area = Path().apply {
                chart.years.forEachIndexed { k, yr -> if (k == 0) moveTo(x(yr.toFloat()), y(tops[k])) else lineTo(x(yr.toFloat()), y(tops[k])) }
                for (k in chart.years.indices.reversed()) lineTo(x(chart.years[k].toFloat()), y(below[k]))
                close()
            }
            drawPath(area, color.copy(alpha = fillAlpha))
            val line = Path().apply {
                chart.years.forEachIndexed { k, yr -> if (k == 0) moveTo(x(yr.toFloat()), y(tops[k])) else lineTo(x(yr.toFloat()), y(tops[k])) }
            }
            drawPath(line, color, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
            below = tops
        }
        chart.markers.forEach { m ->
            val color = c.person(m.slot)
            val at = Offset(x(m.year), y(m.value))
            if (m.stop) {
                drawCircle(c.surface, 4.dp.toPx(), at)
                drawCircle(color, 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            } else {
                drawCircle(color, 4.dp.toPx(), at)
                drawCircle(c.surface, 4.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            }
        }
        if (scrub != null) {
            val sx = x(chart.years[scrub].toFloat())
            drawLine(c.ink, Offset(sx, top), Offset(sx, h - bottom), strokeWidth = 1.dp.toPx())
            drawCircle(c.ink, 3.5.dp.toPx(), Offset(sx, y(chart.tops.last()[scrub])))
        }
    }
}

/** "Show as table": Year, each person, Together. Each row reads as one line in TalkBack. */
@Composable
fun RetirementChartTable(table: RetirementTable, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 4.dp)) {
        TableRow(table.header, header = true, Modifier.semantics { heading() })
        table.rows.forEachIndexed { i, row ->
            QsDivider()
            // Shared's spoken row ("2041, Matt hidden, …" while masked).
            val spoken = table.spokenRows[i]
            TableRow(row, header = false, Modifier.semantics(mergeDescendants = true) { contentDescription = spoken })
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, header: Boolean, modifier: Modifier) {
    val c = QsTheme.colors
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.forEachIndexed { i, cell ->
            Text(
                cell,
                style = (if (header) QsTheme.type.captionStrong else QsTheme.type.caption).copy(fontFeatureSettings = TabularNumbers),
                color = if (header) c.muted else c.ink,
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The person card's journey timeline (display only)
// ---------------------------------------------------------------------------------------------

/**
 * Working (solid bar), waiting (dashed line) and drawing (a tapering wedge), as shares of the longest person's span
 * so both lanes line up; "Now", the withdrawal month (bold, when it fits) and the end month under it. The phases are
 * also named in words by the card's caption, so shape never carries meaning alone; TalkBack reads [description].
 */
@Composable
fun RetirementTimeline(
    lane: LaneModel,
    slot: Int,
    nowLabel: String,
    withdrawalLabel: String,
    endLabel: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    val color = c.person(slot)
    val measurer = rememberTextMeasurer()
    val muted = axisStyle().copy(fontSize = 12.sp)
    val strong = muted.copy(color = c.ink, fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    val now = remember(nowLabel, muted, density) { measurer.measure(nowLabel, muted) }
    val end = remember(endLabel, muted, density) { measurer.measure(endLabel, muted) }
    val draw = remember(withdrawalLabel, strong, density) { measurer.measure(withdrawalLabel, strong) }
    val labelHeight = with(density) { now.size.height.toDp() }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(24.dp + labelHeight + 2.dp)
            .semantics { contentDescription = description },
    ) {
        val pad = 8.dp.toPx()
        val y = 12.dp.toPx()
        val span = size.width - 2 * pad
        val x0 = pad
        val xs = pad + lane.working.coerceIn(0f, 1f) * span
        val xw = pad + (lane.working + lane.waiting).coerceIn(0f, 1f) * span
        val xe = pad + (lane.working + lane.waiting + lane.drawing).coerceIn(0f, 1f) * span
        val dp = 1.dp.toPx()

        drawLine(
            c.hairline, Offset(pad, y), Offset(size.width - pad, y), strokeWidth = 2 * dp, cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.5f * dp, 5 * dp)),
        )
        if (xs - x0 > dp) drawRoundRect(color, Offset(x0, y - 6 * dp), Size(xs - x0, 12 * dp), CornerRadius(6 * dp))
        if (xw - xs > dp) {
            drawLine(color, Offset(xs, y), Offset(xw, y), strokeWidth = 3 * dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * dp, 3 * dp)))
        }
        val wedge = Path().apply {
            moveTo(xw, y - 6 * dp); lineTo(xe, y - dp); lineTo(xe, y + dp); lineTo(xw, y + 6 * dp); close()
        }
        drawPath(wedge, color.copy(alpha = if (c.isDark) 0.7f else 0.45f))
        drawLine(color, Offset(xw, y - 10 * dp), Offset(xw, y + 10 * dp), strokeWidth = 2 * dp, cap = StrokeCap.Round)
        drawLine(c.muted, Offset(xe, y - 7 * dp), Offset(xe, y + 7 * dp), strokeWidth = 1.5f * dp, cap = StrokeCap.Round)
        if (xs > x0 + dp) {
            drawCircle(c.surface, 5 * dp, Offset(xs, y))
            drawCircle(color, 5 * dp, Offset(xs, y), style = Stroke(2.5f * dp))
        }
        drawCircle(c.ink, 3.5f * dp, Offset(x0, y))

        val labelTop = 24 * dp
        drawText(now, topLeft = Offset(x0 - 2 * dp, labelTop))
        drawText(end, topLeft = Offset((xe + 2 * dp - end.size.width).coerceAtLeast(0f), labelTop))
        val half = draw.size.width / 2f
        if (xw - half > x0 + now.size.width + 10 * dp && xw + half < xe - end.size.width - 10 * dp) {
            drawText(draw, topLeft = Offset(xw - half, labelTop))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Today / Added / Growth
// ---------------------------------------------------------------------------------------------

/** Where the money at withdrawals comes from: Today (solid), Added (half tone), Growth (hatched), with 2dp gaps. */
@Composable
fun RetirementPartsBar(parts: List<RetirementPartDisplay>, color: Color, modifier: Modifier = Modifier) {
    val total = parts.sumOf { it.amount.cents }.coerceAtLeast(1).toFloat()
    val live = parts.filter { it.amount.cents / total > 0.002f }
    Canvas(modifier.fillMaxWidth().height(14.dp).clearAndSetSemantics {}) {
        val gap = 2.dp.toPx()
        val avail = size.width - gap * (live.size - 1).coerceAtLeast(0)
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(4.dp.toPx()))) }
        clipPath(clip) {
            var x = 0f
            live.forEach { p ->
                val w = (p.amount.cents / total * avail).coerceAtLeast(1f)
                partFill(p.kind, color, Offset(x, 0f), Size(w, size.height))
                x += w + gap
            }
        }
    }
}

/** The legend: label over amount in three columns ("Growth" never wraps alone); one column at large text. */
@Composable
fun RetirementPartsLegend(parts: List<RetirementPartDisplay>, color: Color, description: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val item = @Composable { p: RetirementPartDisplay, m: Modifier ->
        Row(m.semantics(mergeDescendants = true) { contentDescription = p.spoken }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = if (large) Alignment.CenterVertically else Alignment.Top) {
            PartSwatch(p.kind, color, Modifier.padding(top = if (large) 0.dp else 3.dp))
            if (large) {
                Text("${p.label} ", style = QsTheme.type.caption, color = c.ink)
                Text(p.text, style = QsTheme.type.captionStrong.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
            } else {
                Column {
                    Text(p.label, style = QsTheme.type.caption, color = c.ink)
                    Text(p.text, style = QsTheme.type.captionStrong.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
                }
            }
        }
    }
    if (large) {
        Column(modifier.fillMaxWidth().semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            parts.forEach { item(it, Modifier) }
        }
    } else {
        Row(modifier.fillMaxWidth().semantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until 3) {
                val p = parts.getOrNull(i)
                if (p != null) item(p, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A 12dp legend square in the part's fill. */
@Composable
fun PartSwatch(kind: RetirementPartKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(12.dp).clearAndSetSemantics {}) {
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(3.dp.toPx()))) }
        clipPath(clip) { partFill(kind, color, Offset.Zero, size) }
    }
}

private fun DrawScope.partFill(kind: RetirementPartKind, color: Color, at: Offset, size: Size) {
    when (kind) {
        RetirementPartKind.Today -> drawRect(color, at, size)
        RetirementPartKind.Added -> drawRect(color.copy(alpha = 0.5f), at, size)
        RetirementPartKind.Growth -> {
            drawRect(color.copy(alpha = 0.16f), at, size)
            clipRect(at.x, at.y, at.x + size.width, at.y + size.height) {
                val step = 7.dp.toPx()
                var x = at.x - size.height
                while (x < at.x + size.width) {
                    drawLine(color, Offset(x, at.y + size.height), Offset(x + size.height, at.y), strokeWidth = 2.dp.toPx())
                    x += step
                }
            }
        }
    }
}

/** The chart key's marker dots: hollow = stops working, filled = withdrawals start. */
@Composable
fun MarkerDot(filled: Boolean, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Box(modifier.size(10.dp)) {
        Canvas(Modifier.size(10.dp).clearAndSetSemantics {}) {
            if (filled) drawCircle(c.ink, 4.dp.toPx())
            else drawCircle(c.ink, 3.5.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        }
    }
}
