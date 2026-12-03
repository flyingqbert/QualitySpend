package com.qualityspend.app.ui.designsystem.components

import androidx.compose.runtime.getValue
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

/**
 * Budget progress bar. Accent fill when under, warning fill (full width) when over.
 *
 * Accessibility (R1 §11): the range is 0..1 and the current value is **capped** at 1, so TalkBack
 * never reads "111 percent" as a raw value; [stateDescription] carries the real meaning,
 * e.g. "Over by $39.40, 111% of budget" or "82% of budget used". [label] names the bar
 * ("Dining out budget"). Over-budget is never color-only: callers also show [OverByText].
 */
@Composable
fun BudgetProgressBar(
    progress: Float,
    over: Boolean,
    label: String,
    stateDescription: String,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    /** A paused savings goal: the fill is muted gray (always shown with "Paused" and its icon, never color alone). */
    muted: Boolean = false,
) {
    val c = QsTheme.colors
    val clamped = progress.coerceIn(0f, 1f)
    // Fills to a new amount (another month, an edit, money added to a goal) instead of jumping. Snapshots and
    // "Remove animations" draw the end value.
    val spec = if (reduceMotion()) snap() else spring<Float>(stiffness = Spring.StiffnessMediumLow)
    val shown by animateFloatAsState(if (over) 1f else clamped, animationSpec = spec, label = "budget bar")
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(QsTheme.shapes.pill)
            .background(c.hairline)
            .clearAndSetSemantics {
                contentDescription = label
                this.stateDescription = stateDescription
                progressBarRangeInfo = ProgressBarRangeInfo(current = clamped, range = 0f..1f)
            },
    ) {
        if (shown > 0f) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(shown)
                    .clip(QsTheme.shapes.pill)
                    .background(if (over) c.warning else if (muted) c.muted else c.accent),
            )
        }
    }
}

/** Already-formatted text for one budget line (from the shared `BudgetLine.display()`). */
@Immutable
data class BudgetRowModel(
    val categoryName: String,
    /** "$389.40" */
    val spent: String,
    /** "of $350" */
    val ofBudget: String,
    /** "$157.82 left" or "Over by $39.40" */
    val status: String,
    val over: Boolean,
    /** 0..1, capped. */
    val progress: Float,
    /** Uncapped percent, e.g. 111. */
    val percent: Int,
    val rollsOver: Boolean = false,
    /** Set where the row opens that category's transactions (Budgets, Overview). */
    val categoryId: String? = null,
    /** False for a category with no budget: the row shows only the name and amount spent (no bar). */
    val hasBudget: Boolean = true,
    /** Savings goal reached: the status shows with a check, in accent (never color alone). */
    val done: Boolean = false,
    /** Replaces the budget wording TalkBack reads for the row (savings goals: "Couch, $1,700 of $5,000 saved, 34%, …"). */
    val accessibilityText: String? = null,
    /** Replaces the bar's TalkBack name and state ("Couch goal", "34% saved"). */
    val barLabel: String? = null,
    val barState: String? = null,
    /** A savings goal paused by the person: "Paused" with a pause icon, the bar muted. */
    val paused: Boolean = false,
    /** Shows a square in its chart color before the name (Budgets, under the spending bar). */
    val swatch: Boolean = false,
    /** The category's chart color slot ([QsColors.category]); null with [swatch] is the gray "Other". */
    val swatchSlot: Int? = null,
)

/** The small square tying a row to its piece of the spending bar (decorative: the row names the category). */
@Composable
fun CategorySwatch(slot: Int?, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(QsTheme.colors.category(slot)))
}

/** The small square tying a retirement person's name to their chart line and timeline (decorative: the name is there). */
@Composable
fun PersonSwatch(slot: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(QsTheme.colors.person(slot)))
}

/**
 * One category row from m-home / m-budgets: name (+ "Rolls over"), "$742.18 of $900",
 * bar, and "$157.82 left" / "Over by $39.40". Use inside a [QsListCard].
 * With [onClick] the whole row is one button with a trailing chevron (Budgets → that category's transactions).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BudgetProgressRow(
    model: BudgetRowModel,
    modifier: Modifier = Modifier,
    showRollover: Boolean = true,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val c = QsTheme.colors
    val click = onClick
    if (!model.hasBudget) {
        SpentOnlyRow(model, modifier, onClick, onClickLabel)
        return
    }
    val state = model.barState
        ?: if (model.over) "${model.status}, ${model.percent}% of budget" else "${model.percent}% of budget used, ${model.status}"
    val spoken = model.accessibilityText ?: buildString {
        append(model.categoryName).append(", ").append(model.spent).append(" ").append(model.ofBudget)
        if (model.over) append(", ").append(model.status.replaceFirstChar { it.lowercase() }).append(", ").append(model.percent).append("% of budget")
        else append(", ").append(model.percent).append("% used, ").append(model.status)
        if (showRollover && model.rollsOver) append(", rolls over")
    }
    Row(
        modifier
            .fillMaxWidth()
            .then(if (click != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = click) else Modifier)
            // One TalkBack stop: "Dining out, $389.40 of $350, over by $39.40, 111% of budget".
            .clearAndSetSemantics {
                contentDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(current = model.progress.coerceIn(0f, 1f), range = 0f..1f)
                if (click != null) {
                    role = Role.Button
                    onClick(label = onClickLabel) { click(); true }
                }
            }
            .padding(start = 16.dp, end = if (click != null) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val amounts = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(model.spent) }
            withStyle(SpanStyle(color = c.muted)) { append(" ${model.ofBudget}") }
        }
        val amountStyle = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers)
        val bar = @Composable { m: Modifier ->
            BudgetProgressBar(
                progress = model.progress,
                over = model.over,
                label = model.barLabel ?: "${model.categoryName} budget",
                stateDescription = state,
                modifier = m,
                muted = model.paused,
            )
        }
        val status = @Composable {
            when {
                model.over -> OverByText(model.status)
                model.paused -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(QsIcons.Pause, contentDescription = null, tint = c.muted, modifier = Modifier.size(14.dp))
                    Text(model.status, style = QsTheme.type.captionMedium, color = c.muted)
                }
                model.done -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(QsIcons.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(14.dp))
                    Text(model.status, style = QsTheme.type.captionMedium, color = c.accent)
                }
                else -> Text(model.status, style = QsTheme.type.caption, color = c.muted, textAlign = TextAlign.End)
            }
        }
        if (isLargeFontScale()) {
            // Large text: name + chip wrap freely, then the amounts, then the bar, then the status. Nothing truncates.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (model.swatch) CategorySwatch(model.swatchSlot)
                Text(model.categoryName, style = QsTheme.type.bodyMedium, color = c.ink)
                if (showRollover && model.rollsOver) RollsOverChip(Modifier.wrapContentWidth())
            }
            Text(amounts, style = amountStyle)
            bar(Modifier)
            status()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The chip wraps under the name when both don't fit (the color square takes some room): never cut off.
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (model.swatch) CategorySwatch(model.swatchSlot)
                        Text(model.categoryName, style = QsTheme.type.bodyMedium, color = c.ink, maxLines = 1)
                    }
                    if (showRollover && model.rollsOver) RollsOverChip(Modifier.wrapContentWidth())
                }
                Text(amounts, style = amountStyle, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                bar(Modifier.weight(1f))
                Box(Modifier.widthIn(min = 122.dp), contentAlignment = Alignment.CenterEnd) { status() }
            }
        }
    }
    if (click != null) {
        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(16.dp))
    }
    }
}

/**
 * A category with no budget: just the name and the amount spent ("Shopping · $289.14"), no bar.
 * It is exactly as tall as a budgeted [BudgetProgressRow] at every text size: an invisible stand-in
 * with the same lines (name, amount, bar, status) sets the height, and the visible row is centred on it.
 */
@Composable
private fun SpentOnlyRow(model: BudgetRowModel, modifier: Modifier, onClick: (() -> Unit)?, onClickLabel: String?) {
    val c = QsTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = "${model.categoryName}, ${model.spent} spent"
                if (onClick != null) {
                    role = Role.Button
                    onClick(label = onClickLabel) { onClick(); true }
                }
            }
            // Same padding as a budgeted row.
            .padding(start = 16.dp, end = if (onClick != null) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BudgetRowHeightStandIn()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.swatch) CategorySwatch(model.swatchSlot)
                Text(model.categoryName, style = QsTheme.type.bodyMedium, color = c.ink, modifier = Modifier.weight(1f))
                Text(
                    model.spent,
                    style = QsTheme.type.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TabularNumbers),
                    color = c.ink,
                    maxLines = 1,
                )
            }
        }
        if (onClick != null) {
            Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(16.dp))
        }
    }
}

/** Invisible copy of a budgeted row's lines, used only for its height. Keep in step with [BudgetProgressRow]. */
@Composable
private fun BudgetRowHeightStandIn() {
    val amountStyle = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers)
    Column(Modifier.alpha(0f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (isLargeFontScale()) {
            // Large text: name, amounts, bar and status each on their own line.
            Text("A", style = QsTheme.type.bodyMedium, maxLines = 1)
            Text("A", style = amountStyle, maxLines = 1)
            Box(Modifier.height(6.dp))
            Text("A", style = QsTheme.type.caption, maxLines = 1)
        } else {
            Row { Text("A", style = QsTheme.type.bodyMedium, maxLines = 1); Text("A", style = amountStyle, maxLines = 1) }
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.height(6.dp)); Text("A", style = QsTheme.type.caption, maxLines = 1) }
        }
    }
}

/**
 * A flow's progress: [total] 4dp pill segments, the first [done] in accent, the rest hairline (the Add person wizard's
 * "Step 2 of 5"). Decorative for TalkBack: the step count is said in words next to it.
 */
@Composable
fun QsStepProgress(done: Int, total: Int, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Row(modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(total) { i ->
            Box(Modifier.weight(1f).height(4.dp).background(if (i < done) c.accent else c.hairline, RoundedCornerShape(2.dp)))
        }
    }
}
