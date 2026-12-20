package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/*
 * Status chips, exactly per R1-DECISIONS §1. They are read-only (24dp tall, not touch targets);
 * the row they sit in is the touch target. Every chip carries words, never color alone.
 */

private enum class ChipBorder { Solid, Dashed, None }

@Composable
private fun StaticChip(
    text: String,
    background: Color,
    content: Color,
    borderColor: Color,
    border: ChipBorder,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    leadingDot: Boolean = false,
    height: Dp = 24.dp,
    padding: PaddingValues = PaddingValues(horizontal = 8.dp),
    style: TextStyle = QsTheme.type.captionMedium,
) {
    val shape = QsTheme.shapes.pill
    Row(
        modifier
            // Min height (not fixed) so the label never clips at large font scales.
            .heightIn(min = height)
            .clip(shape)
            .background(background)
            .then(
                when (border) {
                    ChipBorder.Solid -> Modifier.border(1.dp, borderColor, shape)
                    ChipBorder.Dashed -> Modifier.dashedBorder(borderColor, 100.dp) // clamped to a pill
                    ChipBorder.None -> Modifier
                },
            )
            .padding(padding)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (leadingDot) 6.dp else 4.dp),
    ) {
        if (leadingDot) Box(Modifier.size(7.dp).clip(CircleShape).background(content))
        if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(14.dp))
        Text(text, style = style, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Category on a transaction row: ground fill + hairline. Uncategorized: dashed muted border, muted text. */
@Composable
fun CategoryChip(name: String, modifier: Modifier = Modifier, uncategorized: Boolean = false) {
    val c = QsTheme.colors
    if (uncategorized) {
        StaticChip(name, c.surface, c.muted, c.muted, ChipBorder.Dashed, modifier, padding = PaddingValues(horizontal = 10.dp))
    } else {
        StaticChip(name, c.ground, c.ink, c.hairline, ChipBorder.Solid, modifier, padding = PaddingValues(horizontal = 10.dp))
    }
}

/** "Needs review": accent-soft fill, accent text, filled dot. Not orange. */
@Composable
fun NeedsReviewChip(modifier: Modifier = Modifier, large: Boolean = false) {
    val c = QsTheme.colors
    StaticChip(
        "Needs review", c.accentSoft, c.accent, c.accentSoft, ChipBorder.None, modifier,
        leadingDot = true, height = if (large) 28.dp else 24.dp, style = QsTheme.type.captionStrong,
    )
}

/** "Pending": dashed hairline-muted border, clock icon, muted text. Pair with a muted amount. */
@Composable
fun PendingChip(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip("Pending", c.surface, c.muted, c.muted, ChipBorder.Dashed, modifier, icon = QsIcons.Clock)
}

/** "Split · 2": neutral chip with split icon. */
@Composable
fun SplitChip(parts: Int, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip("Split · $parts", c.surface, c.ink, c.hairline, ChipBorder.Solid, modifier, icon = QsIcons.Split)
}

/** A label ("Kids"): neutral chip with tag icon. */
@Composable
fun LabelChip(name: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(name, c.surface, c.ink, c.hairline, ChipBorder.Solid, modifier, icon = QsIcons.Tag)
}

/** "Paid from Couch": a purchase paid from a savings goal. Neutral chip with the piggy bank (like Split / labels). */
@Composable
fun PaidFromChip(text: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(text, c.surface, c.ink, c.hairline, ChipBorder.Solid, modifier, icon = QsIcons.Savings)
}

/** A person's role in a family ("You", "Owner"): neutral, words only (like Split / labels, without an icon). */
@Composable
fun RoleChip(text: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(text, c.surface, c.ink, c.hairline, ChipBorder.Solid, modifier)
}

/** "Example state" pill on placeholder cards. */
@Composable
fun ExampleStateChip(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(
        "Example state", c.surface, c.muted, c.hairline, ChipBorder.Solid, modifier,
        height = 22.dp, padding = PaddingValues(horizontal = 10.dp), style = QsTheme.type.captionStrong,
    )
}

/** "Example" on a picture made of the app's own components (the Bills walkthrough), so it isn't taken for real data. */
@Composable
fun ExampleChip(text: String, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(
        text, c.surface, c.muted, c.hairline, ChipBorder.Solid, modifier,
        height = 22.dp, padding = PaddingValues(horizontal = 10.dp), style = QsTheme.type.captionStrong,
    )
}

/** "Suggested" on the rule/bank-suggested option in a picker: neutral, not a selection. */
@Composable
fun SuggestedChip(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip("Suggested", c.ground, c.muted, c.hairline, ChipBorder.Solid, modifier, height = 22.dp, padding = PaddingValues(horizontal = 8.dp))
}

/** "Rolls over" next to a budget's category name. */
@Composable
fun RollsOverChip(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    StaticChip(
        "Rolls over", c.ground, c.muted, c.hairline, ChipBorder.Solid, modifier,
        icon = QsIcons.Sync, height = 22.dp, padding = PaddingValues(horizontal = 6.dp),
    )
}

/** Connection status kinds shown on Accounts / Overview. */
typealias ConnectionState = com.qualityspend.shared.display.ConnectionState

/**
 * Inline status line: icon + words in success ("Connected") or warning ("Needs re-auth") color.
 * [detail] appends " · synced 2 min ago" style text in the same color (Overview's compact form).
 * [label] replaces the state's words, keeping its icon and color (the banks summary's "1 of 3 needs attention").
 */
@Composable
fun ConnectionStatusText(
    state: ConnectionState,
    modifier: Modifier = Modifier,
    detail: String? = null,
    compact: Boolean = false,
    label: String? = null,
) {
    val c = QsTheme.colors
    val (color, icon, stateLabel) = when (state) {
        ConnectionState.Connected -> Triple(c.success, QsIcons.CheckCircle, "Connected")
        ConnectionState.NeedsReauth -> Triple(c.warning, QsIcons.Warning, "Needs re-auth")
    }
    val words = label ?: stateLabel
    val style = if (compact) QsTheme.type.caption else QsTheme.type.labelStrong
    // A [label] line (the banks summary) may wrap: its icon stays beside the first line.
    val wraps = label != null
    val iconTop = if (wraps) with(LocalDensity.current) { ((style.lineHeight.toDp() - 16.dp) / 2).coerceAtLeast(0.dp) } else 0.dp
    Row(
        modifier,
        verticalAlignment = if (wraps) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(top = iconTop).size(16.dp))
        Text(
            if (detail != null) "$words · $detail" else words,
            style = style,
            color = color,
        )
    }
}

/** "Over by $39.40" with a warning icon, in warning color. Never color alone. */
@Composable
fun OverByText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = QsTheme.type.captionStrong,
    /** One line in rows; a sentence on its own line (the set-aside breakdown) passes `Int.MAX_VALUE` to wrap at large text. */
    maxLines: Int = 1,
) {
    val c = QsTheme.colors
    Row(modifier, verticalAlignment = if (maxLines == 1) Alignment.CenterVertically else Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(QsIcons.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.padding(top = if (maxLines == 1) 0.dp else 2.dp).size(14.dp))
        Text(text, style = style, color = c.warning, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}
