package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.app.ui.designsystem.theme.QsTheme

private val ThumbSize = 20.dp
private val TrackHeight = 4.dp

/**
 * A labeled slider in the app's tokens (Retirement's return sliders): [label] on the left and the formatted
 * [valueText] ("7%") on the right, the track (accent fill, hairline rest, flat accent thumb, no shadow, no tick
 * marks), then the range's end labels ("0%" … "15%") under it. [steps] works like Material's: 29 gives 0.5% steps on
 * 0–15. The slider is the one TalkBack stop: it reads "[label], [valueText]"; [accessibilityValue] can say more.
 *
 * Saves belong in [onValueChangeFinished] (drag released, or a TalkBack / keyboard step); [onValueChange] is for the
 * live number while dragging.
 */
@Composable
fun QsSlider(
    label: String,
    value: Float,
    valueText: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    startLabel: String? = null,
    endLabel: String? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    /** TalkBack state, if it should say more than [valueText] ("7% a year"). */
    accessibilityValue: String = valueText,
    /**
     * Compact (Retirement's dock): [label] over "[valueText] [valueNote]" in a column this wide beside the track, and
     * no end labels. Stacks back to the default layout at large text ([isLargeFontScale]).
     */
    sideLabelWidth: Dp? = null,
    /** Muted after the value in the compact layout: "of 15%". */
    valueNote: String? = null,
) {
    val c = QsTheme.colors
    if (sideLabelWidth != null && !isLargeFontScale()) {
        Row(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.width(sideLabelWidth).clearAndSetSemantics {}) {
                Text(label, style = QsTheme.type.caption, color = c.ink)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(valueText, style = QsTheme.type.amount, color = c.ink)
                    if (valueNote != null) Text(valueNote, style = QsTheme.type.caption.copy(fontSize = 11.sp), color = c.muted, modifier = Modifier.padding(bottom = 1.dp))
                }
            }
            QsSliderTrack(label, value, onValueChange, Modifier.weight(1f), valueRange, steps, onValueChangeFinished, enabled, accessibilityValue)
        }
        return
    }
    Column(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = QsTheme.type.label, color = c.ink, modifier = Modifier.weight(1f))
            Text(valueText, style = QsTheme.type.amount, color = c.ink)
        }
        QsSliderTrack(label, value, onValueChange, Modifier.fillMaxWidth(), valueRange, steps, onValueChangeFinished, enabled, accessibilityValue)
        if (startLabel != null || endLabel != null) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(startLabel.orEmpty(), style = QsTheme.type.caption, color = c.muted)
                Text(endLabel.orEmpty(), style = QsTheme.type.caption, color = c.muted)
            }
        }
    }
}

/** The Material slider in the app's tokens: accent fill, hairline rest, a flat accent thumb, 48dp tall. */
@Composable
private fun QsSliderTrack(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    enabled: Boolean,
    accessibilityValue: String,
) {
    val c = QsTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Slider(
        value = value,
        onValueChange = { onValueChange(snapToStep(it, valueRange, steps)) },
        modifier = modifier
            .heightIn(min = QsTheme.spacing.touchTarget)
            .semantics {
                contentDescription = label
                stateDescription = accessibilityValue
            },
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interaction,
        steps = steps,
        valueRange = valueRange,
        thumb = { Box(Modifier.size(ThumbSize).clip(CircleShape).background(c.accent)) },
        track = { state ->
            val span = state.valueRange.endInclusive - state.valueRange.start
            val fraction = if (span <= 0f) 0f else ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f)
            // Slider already lays the track out between the thumb's two end centers, so the fill ends under it.
            Canvas(Modifier.fillMaxWidth().height(TrackHeight)) {
                val y = size.height / 2
                val start = Offset(0f, y)
                val end = Offset(size.width, y)
                val at = Offset(size.width * fraction, y)
                drawLine(c.hairline, start, end, strokeWidth = size.height, cap = StrokeCap.Round)
                drawLine(c.accent, start, at, strokeWidth = size.height, cap = StrokeCap.Round)
            }
        },
    )
}

/**
 * Material's `steps` (the stops between the two ends) for [start]..[end] in equal [increment]s:
 * 0–1500 bp by 50 → 29 (0–15% in 0.5% steps); 0–1200 by 50 → 23.
 */
fun sliderSteps(start: Int, end: Int, increment: Int): Int {
    require(increment > 0 && end > start && (end - start) % increment == 0) { "$start..$end isn't a whole number of $increment steps" }
    return (end - start) / increment - 1
}

/** [value] moved to the nearest of the [steps] + 2 stops on [range] (any value when [steps] is 0), clamped to it. */
fun snapToStep(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
    val v = value.coerceIn(range.start, range.endInclusive)
    if (steps <= 0) return v
    val span = range.endInclusive - range.start
    if (span <= 0f) return range.start
    val intervals = steps + 1
    val index = kotlin.math.round((v - range.start) / span * intervals)
    return range.start + span * index / intervals
}
