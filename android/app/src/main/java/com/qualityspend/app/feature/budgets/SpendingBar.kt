package com.qualityspend.app.feature.budgets

import androidx.compose.foundation.layout.offset
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.FeatureIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.shared.display.SpendingBarText
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers

/**
 * The month's spending as one bar, most spent first (the rows below follow the same order). Tapping a piece finds
 * its category: the piece and its rows stay, the rest fade, the list scrolls to it, and the caption names it.
 * Tapping it again clears. Pieces resize smoothly when the month changes.
 *
 * When the month has budgets, an "Only categories with budgets" switch under the caption narrows the bar (and its
 * headline) to budgeted categories; with none of them spent yet, a muted line stands in for the bar and its hint.
 */
@Composable
internal fun SpendingBar(
    state: BudgetsUiState,
    selected: String?,
    onSelect: (String?) -> Unit,
    onColorsInfo: () -> Unit,
    onBudgetedOnly: (Boolean) -> Unit = {},
) {
    val c = QsTheme.colors
    val showSwitch = state.totalBudget != null
    val budgetedOnly = showSwitch && state.budgetedOnly
    val segments = if (budgetedOnly) state.budgetedSegments else state.segments
    val findLabel = stringResource(R.string.budgets_bar_find)
    QsCard {
      Box {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Room on the right for the info button in the corner.
            FlowRow(Modifier.padding(end = 28.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.Bottom) {
                Text(if (budgetedOnly) state.budgetedSpentText else state.spentText, style = QsTheme.type.monthTitle.copy(fontFeatureSettings = TabularNumbers), color = c.ink)
                Text(if (budgetedOnly) SpendingBarText.SPENT_IN_BUDGETED else stringResource(R.string.budgets_spent_in, state.monthTitle), style = QsTheme.type.caption, color = c.muted, modifier = Modifier.padding(bottom = 2.dp))
            }
            if (segments.isEmpty()) {
                // Switch on, nothing spent in budgeted categories: in place of the bar and its hint.
                Text(SpendingBarText.BUDGETED_EMPTY, style = QsTheme.type.body, color = c.muted, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                val barLabel = stringResource(R.string.budgets_bar_label)
                // 48dp tall to tap; the colored bar inside is 28dp.
                Row(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = barLabel }, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    segments.forEachIndexed { i, seg ->
                        key(seg.key) {
                            val weight by animateFloatAsState(seg.weight.coerceAtLeast(0.004f), animationSpec = spring(stiffness = Spring.StiffnessMediumLow), label = "segment")
                            val alpha by animateFloatAsState(if (selected == null || selected == seg.key) 1f else 0.3f, label = "segment fade")
                            val shape = RoundedCornerShape(
                                topStart = if (i == 0) 6.dp else 0.dp, bottomStart = if (i == 0) 6.dp else 0.dp,
                                topEnd = if (i == segments.lastIndex) 6.dp else 0.dp, bottomEnd = if (i == segments.lastIndex) 6.dp else 0.dp,
                            )
                            val toggle = { onSelect(if (selected == seg.key) null else seg.key) }
                            Box(
                                Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .clickable(onClickLabel = findLabel, role = Role.Button, onClick = toggle)
                                    .semantics { contentDescription = seg.text; this.selected = selected == seg.key },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.fillMaxWidth().height(28.dp).alpha(alpha).clip(shape).background(c.category(seg.colorSlot)))
                            }
                        }
                    }
                }
                val caption = segments.firstOrNull { it.key == selected }?.text ?: stringResource(R.string.budgets_bar_hint)
                Text(
                    caption,
                    style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers),
                    color = if (selected != null) c.ink else c.muted,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (showSwitch) {
                QsLabeledSwitch(SpendingBarText.ONLY_BUDGETED, checked = budgetedOnly, onCheckedChange = onBudgetedOnly, modifier = Modifier.fillMaxWidth())
            }
        }
        // "About the colors": in the card's corner, a full 48dp target pulled into the card's padding.
        QsIconButton(
            FeatureIcons.Info,
            stringResource(R.string.budgets_colors_title),
            onColorsInfo,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-12).dp),
            // Quieter than other icons (still ≥ 3:1 on the card): a footnote, not an action.
            tint = c.muted.copy(alpha = 0.7f),
        )
      }
    }
}

/** Why the bar's colors stay put: the 12-month look back. */
@Composable
fun ColorsInfoSheet(onDismiss: () -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(stringResource(R.string.budgets_colors_title), onDismiss = onDismiss, asSheet = asSheet) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            Text(stringResource(R.string.budgets_colors_body), style = QsTheme.type.body, color = c.ink)
            Text(stringResource(R.string.budgets_colors_other), style = QsTheme.type.body, color = c.muted)
        }
    }
}
