package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * − [value] + (Retirement's withdrawal age and years): two 48dp outlined buttons around the value in tabular figures.
 * Each tap is a change on its own (the caller saves it). TalkBack: "Fewer, Age" / "More, Age" ([label]), and the value
 * ([valueDescription], e.g. "60 years old") is announced when it changes. A button at its end is off and dimmed.
 */
@Composable
fun QsStepper(
    value: String,
    label: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier,
    canDecrement: Boolean = true,
    canIncrement: Boolean = true,
    valueDescription: String = value,
) {
    val c = QsTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        QsIconButton(
            QsIcons.Minus,
            contentDescription = stringResource(R.string.ds_stepper_less, label),
            onClick = onDecrement,
            outlined = true,
            enabled = canDecrement,
            modifier = Modifier.alpha(if (canDecrement) 1f else 0.38f),
        )
        Text(
            value,
            style = QsTheme.type.amount,
            color = c.ink,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 56.dp).semantics {
                contentDescription = "$label, $valueDescription"
                liveRegion = LiveRegionMode.Polite
            },
        )
        QsIconButton(
            QsIcons.Plus,
            contentDescription = stringResource(R.string.ds_stepper_more, label),
            onClick = onIncrement,
            outlined = true,
            enabled = canIncrement,
            modifier = Modifier.alpha(if (canIncrement) 1f else 0.38f),
        )
    }
}
