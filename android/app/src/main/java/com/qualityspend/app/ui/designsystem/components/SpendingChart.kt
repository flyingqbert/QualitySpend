package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

private val DASH = floatArrayOf(4f, 3f)

/**
 * A month of spending, one slot per day across [days]: a running total ([bars] false: [values] as an accent line over
 * accent-soft, stopping at the last one, with [compareTo] as a dashed muted line) or an amount per day ([bars] true:
 * one accent bar each, below the baseline when negative). Same height either way. Dragging or pressing reports the day
 * under the finger, 1-based ([onScrub]; null on release), never past the last day with something to read. No value
 * axis: the caller's headline reads the [scrub]bed day. TalkBack reads [description].
 */
@Composable
fun SpendingChart(
    values: List<Long>,
    days: Int,
    dayTicks: List<Int>,
    description: String,
    scrub: Int?,
    onScrub: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    bars: Boolean = false,
    compareTo: List<Long> = emptyList(),
) {
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val measurer = rememberTextMeasurer()
    val style = chartAxisStyle()
    val density = LocalDensity.current
    val labels = remember(dayTicks, style, density) { dayTicks.map { measurer.measure(it.toString(), style) } }
    val lastDay = maxOf(values.size, if (bars) 0 else compareTo.size)
    val report by rememberUpdatedState(onScrub)
    fun dayAt(px: Float, width: Float): Int = ((px / width * days).toInt() + 1).coerceIn(1, lastDay)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(if (large) 140.dp else 120.dp)
            .pointerInput(days, lastDay) {
                detectHorizontalDragGestures(
                    onDragStart = { report(dayAt(it.x, size.width.toFloat())) },
                    onDragEnd = { report(null) },
                    onDragCancel = { report(null) },
                ) { change, _ -> report(dayAt(change.position.x, size.width.toFloat())) }
            }
            .pointerInput(days, lastDay) {
                detectTapGestures(onPress = {
                    report(dayAt(it.x, size.width.toFloat()))
                    tryAwaitRelease()
                    report(null)
                })
            }
            .semantics { contentDescription = description },
    ) {
        val shown = if (bars) values else values + compareTo
        val hi = maxOf(shown.max(), 0L).toFloat()
        val lo = minOf(shown.min(), 0L).toFloat()
        val range = (hi - lo).coerceAtLeast(1f)
        // Room over the plot for the scrubbed bar's dot.
        val top = 10.dp.toPx()
        val bottom = size.height - labels.first().size.height - 6.dp.toPx()
        val slot = size.width / days
        fun x(day: Int) = (day - 0.5f) * slot
        fun y(v: Long) = top + (hi - v) / range * (bottom - top)
        val zero = y(0)

        drawLine(c.hairline, Offset(0f, zero), Offset(size.width, zero), strokeWidth = 1.dp.toPx())
        labels.forEachIndexed { i, l ->
            val left = (x(dayTicks[i]) - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
            drawText(l, topLeft = Offset(left, size.height - l.size.height))
        }

        if (bars) {
            val w = slot * 0.7f
            values.forEachIndexed { i, v ->
                if (v == 0L) return@forEachIndexed
                val edge = y(v)
                drawRoundRect(
                    c.accent,
                    topLeft = Offset(x(i + 1) - w / 2, minOf(edge, zero)),
                    size = Size(w, maxOf(kotlin.math.abs(edge - zero), 1.dp.toPx())),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
            }
            scrub?.let { d -> drawCircle(c.ink, 3.dp.toPx(), Offset(x(d), minOf(y(values[d - 1]), zero) - 6.dp.toPx())) }
            return@Canvas
        }

        fun line(v: List<Long>) = Path().apply { v.forEachIndexed { i, t -> if (i == 0) moveTo(x(1), y(t)) else lineTo(x(i + 1), y(t)) } }
        val area = line(values).apply {
            lineTo(x(values.size), zero)
            lineTo(x(1), zero)
            close()
        }
        drawPath(area, c.accentSoft)
        if (compareTo.isNotEmpty()) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(DASH[0].dp.toPx(), DASH[1].dp.toPx()))
            drawPath(line(compareTo), c.muted, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round, pathEffect = dash))
        }
        drawPath(line(values), c.accent, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        scrub?.let { d -> drawLine(c.ink, Offset(x(d), top - 4.dp.toPx()), Offset(x(d), bottom), strokeWidth = 1.dp.toPx()) }
        val dot = scrub ?: values.size
        if (dot <= values.size) {
            val at = Offset(x(dot), y(values[dot - 1]))
            drawCircle(c.surface, 6.dp.toPx(), at)
            drawCircle(c.accent, 4.dp.toPx(), at)
        }
    }
}

/** A line's mark in the chart's key: solid accent, or dashed muted for the month compared with. */
@Composable
fun LineMark(dashed: Boolean) {
    val c = QsTheme.colors
    Canvas(Modifier.size(width = 14.dp, height = 4.dp).clearAndSetSemantics {}) {
        val y = size.height / 2
        if (dashed) {
            drawLine(
                c.muted, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH[0].dp.toPx(), DASH[1].dp.toPx())),
            )
        } else {
            drawLine(c.accent, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
        }
    }
}
