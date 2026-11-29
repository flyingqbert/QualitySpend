package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers

/**
 * A formatted amount ("$23.85") in tabular figures. Format with the shared `Money.format()`
 * so every platform prints money the same way; this composable only styles it.
 * [muted] is for pending amounts.
 */
@Composable
fun MoneyText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = QsTheme.type.amount,
    muted: Boolean = false,
    color: Color = if (muted) QsTheme.colors.muted else QsTheme.colors.ink,
    textAlign: TextAlign? = null,
) {
    Text(
        text,
        modifier = modifier,
        style = style.copy(fontFeatureSettings = TabularNumbers),
        color = color,
        maxLines = 1,
        softWrap = false,
        textAlign = textAlign,
    )
}

/** Date-group / section header ("Yesterday · Fri, Nov 27"): 13/600 muted, 4dp inset, a heading for TalkBack. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(horizontal = 4.dp).semantics { heading() },
        style = QsTheme.type.captionStrong,
        color = QsTheme.colors.muted,
    )
}

/** Field label above an input / group ("Category", "Labels", "Note"). */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = QsTheme.type.captionStrong, color = QsTheme.colors.muted)
}

/** Muted explanatory paragraph under a header ("Rules run on the server…"). */
@Composable
fun HelperText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(horizontal = 4.dp), style = QsTheme.type.caption, color = QsTheme.colors.muted)
}

/** Small icon + muted text note ("Linked once for your whole account — …"). */
@Composable
fun InfoNote(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = QsTheme.colors.muted, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Text(text, style = QsTheme.type.caption, color = QsTheme.colors.muted)
    }
}
