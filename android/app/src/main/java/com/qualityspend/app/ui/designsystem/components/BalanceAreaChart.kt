package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import kotlin.math.abs

/** An axis tick: where it sits (same units as the chart's x or y values) and what it says. */
@Immutable data class ChartTick(val value: Float, val label: String)

/**
 * One band of a [BalanceAreaChart]: its top edge at each x (stacked, so everything below it is included). It fills
 * down to the band before it (the first one to 0) in [fill], with a 2dp [line] on top.
 */
@Immutable data class BalanceSeries(val tops: List<Float>, val line: Color, val fill: Color)

/** A dot on the chart at ([x], [value]): [filled] = solid in [color]; else hollow (surface inside, [color] ring). */
@Immutable data class BalanceMarker(val x: Float, val value: Float, val color: Color, val filled: Boolean)

/** Axis labels: 11sp muted (they grow with the font scale). */
@Composable
fun chartAxisStyle(): TextStyle = QsTheme.type.caption.copy(fontSize = 11.sp, color = QsTheme.colors.muted, fontFeatureSettings = TabularNumbers)

/**
 * A 120dp (140dp at large text) balance-over-time area chart: hairline gridlines at [yTicks], x labels at [xTicks]
 * ([xTicksLarge] at 1.5×, fewer so they don't collide), stacked [series] bands bottom first, then [markers]. [x] is
 * each point's position (evenly spaced, ascending). Dragging or pressing reports the index under the finger
 * ([onScrub]; null on release) and [scrub] draws a line and a dot on the top band. TalkBack reads [description]; the
 * caller offers the full answer elsewhere (a table).
 */
@Composable
fun BalanceAreaChart(
    x: List<Float>,
    series: List<BalanceSeries>,
    yMax: Float,
    yTicks: List<ChartTick>,
    xTicks: List<ChartTick>,
    xTicksLarge: List<ChartTick>,
    description: String,
    scrub: Int?,
    onScrub: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    markers: List<BalanceMarker> = emptyList(),
    /**
     * Room for the value labels, in digits, kept even when they're blank (Hide balances masks them to ""), so masking
     * or peeking never moves the plot. Null: as wide as the labels shown.
     */
    yLabelChars: Int? = null,
) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val measurer = rememberTextMeasurer()
    val style = chartAxisStyle()
    val density = LocalDensity.current
    val yLabels = remember(yTicks, style, density) { yTicks.map { measurer.measure(it.label, style) } }
    val shownX = if (large) xTicksLarge else xTicks
    val xLabels = remember(shownX, style, density) { shownX.map { measurer.measure(it.label, style) } }
    val reserved = remember(yLabelChars, style, density) { yLabelChars?.let { measurer.measure("0".repeat(it), style).size.width } ?: 0 }
    val left = with(density) { maxOf(yLabels.maxOfOrNull { it.size.width } ?: 0, reserved) + 6.dp.toPx() }
    val right = with(density) { 6.dp.toPx() }
    val top = with(density) { 8.dp.toPx() }
    val bottom = with(density) { (xLabels.firstOrNull()?.size?.height ?: 0) + 6.dp.toPx() }
    val x0 = x.first()
    val x1 = x.last().coerceAtLeast(x0 + 1)

    // The nearest point; a tie goes to the later one (as rounding half up would).
    fun indexAt(px: Float, width: Float): Int {
        val at = x0 + (px - left) / (width - left - right) * (x1 - x0)
        return x.indices.reversed().minBy { abs(x[it] - at) }
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (large) 140.dp else 120.dp)
            .pointerInput(x, left, right) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrub(indexAt(it.x, size.width.toFloat())) },
                    onDragEnd = { onScrub(null) },
                    onDragCancel = { onScrub(null) },
                ) { change, _ -> onScrub(indexAt(change.position.x, size.width.toFloat())) }
            }
            .pointerInput(x, left, right) {
                detectTapGestures(onPress = {
                    onScrub(indexAt(it.x, size.width.toFloat()))
                    tryAwaitRelease()
                    onScrub(null)
                })
            }
            .semantics { contentDescription = description },
    ) {
        val w = size.width
        val h = size.height
        fun xAt(v: Float) = left + (v - x0) / (x1 - x0) * (w - left - right)
        fun y(v: Float) = top + (1 - v / yMax) * (h - top - bottom)

        yTicks.forEachIndexed { i, t ->
            drawLine(c.hairline, Offset(left, y(t.value)), Offset(w - right, y(t.value)), strokeWidth = 1.dp.toPx())
            val l = yLabels[i]
            drawText(l, topLeft = Offset(left - 6.dp.toPx() - l.size.width, y(t.value) - l.size.height / 2f))
        }
        shownX.forEachIndexed { i, t ->
            val l = xLabels[i]
            val cx = xAt(t.value)
            val lx = when {
                i == 0 -> cx
                cx + l.size.width / 2f > w -> w - l.size.width
                else -> cx - l.size.width / 2f
            }
            drawText(l, topLeft = Offset(lx, h - l.size.height.toFloat()))
        }

        var below = x.map { 0f }
        series.forEach { s ->
            val tops = s.tops
            val area = Path().apply {
                x.forEachIndexed { k, v -> if (k == 0) moveTo(xAt(v), y(tops[k])) else lineTo(xAt(v), y(tops[k])) }
                for (k in x.indices.reversed()) lineTo(xAt(x[k]), y(below[k]))
                close()
            }
            drawPath(area, s.fill)
            val line = Path().apply {
                x.forEachIndexed { k, v -> if (k == 0) moveTo(xAt(v), y(tops[k])) else lineTo(xAt(v), y(tops[k])) }
            }
            drawPath(line, s.line, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
            below = tops
        }
        markers.forEach { m ->
            val at = Offset(xAt(m.x), y(m.value))
            if (m.filled) {
                drawCircle(m.color, 4.dp.toPx(), at)
                drawCircle(c.surface, 4.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
            } else {
                drawCircle(c.surface, 4.dp.toPx(), at)
                drawCircle(m.color, 4.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
        }
        if (scrub != null && series.isNotEmpty()) {
            val sx = xAt(x[scrub])
            drawLine(c.ink, Offset(sx, top), Offset(sx, h - bottom), strokeWidth = 1.dp.toPx())
            drawCircle(c.ink, 3.5.dp.toPx(), Offset(sx, y(series.last().tops[scrub])))
        }
    }
}

/** A chart key's marker dot, matching [BalanceMarker]: hollow or filled, in ink. */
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

/** One entry of a chart's key: its [mark] (a [MarkerDot], a color square) and a muted caption. */
@Composable
fun ChartKeyItem(label: String, mark: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        mark()
        Text(label, style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}
