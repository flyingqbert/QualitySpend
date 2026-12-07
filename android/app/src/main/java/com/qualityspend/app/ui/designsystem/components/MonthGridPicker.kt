package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.Formatters
import kotlinx.datetime.YearMonth

/**
 * Pick a month: a year stepper (‹ 2035 ›, 48dp buttons) over a 4 × 3 grid of months. Tapping a month picks it
 * (no Done button). Months where [isEnabled] is false are dimmed and can't be tapped; a year arrow jumps to the nearest
 * year that has an enabled month ([nextPickableYear]) and is off when there's none that way. The [selected] month shows an accent-soft fill, accent border, a check and bold text,
 * and TalkBack reads "September 2035, selected".
 *
 * Inline (the Add person wizard) or in a sheet ([MonthGridPickerSheet]). The year shown starts at [initialYear]
 * (the selected month's year by default) and survives rotation.
 */
@Composable
fun MonthGridPicker(
    selected: YearMonth?,
    onPick: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
    initialYear: Int = selected?.year ?: error("MonthGridPicker needs selected or initialYear"),
    isEnabled: (YearMonth) -> Boolean = { true },
    /** A suggestion, not a choice (the 529 example's draw start): an accent outline, read as "[hintLabel]". */
    hint: YearMonth? = null,
    hintLabel: String? = null,
) {
    var year by rememberSaveable(initialYear) { mutableIntStateOf(initialYear) }
    val c = QsTheme.colors
    val previousYear = remember(year, isEnabled) { nextPickableYear(year, -1, isEnabled) }
    val nextYear = remember(year, isEnabled) { nextPickableYear(year, 1, isEnabled) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            QsIconButton(
                QsIcons.ChevronLeft,
                contentDescription = stringResource(R.string.ds_previous_year),
                onClick = { previousYear?.let { year = it } },
                enabled = previousYear != null,
                modifier = Modifier.alpha(if (previousYear != null) 1f else 0.38f),
            )
            Text(
                year.toString(),
                style = QsTheme.type.monthTitle,
                color = c.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 72.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            QsIconButton(
                QsIcons.ChevronRight,
                contentDescription = stringResource(R.string.ds_next_year),
                onClick = { nextYear?.let { year = it } },
                enabled = nextYear != null,
                modifier = Modifier.alpha(if (nextYear != null) 1f else 0.38f),
            )
        }
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in 0 until 3) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (col in 1..4) {
                        val month = YearMonth(year, row * 4 + col)
                        MonthCell(
                            month = month,
                            selected = month == selected,
                            enabled = isEnabled(month),
                            hinted = month == hint && month != selected,
                            hintLabel = hintLabel,
                            onClick = { pickMonth(month, isEnabled, onPick) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** How far the year arrows look for a year with an enabled month (birth dates go back about 90 years). */
internal const val YEAR_SCAN_LIMIT = 200

/**
 * The year a year arrow jumps to: the nearest year in [direction] (-1 back, +1 forward) within [limit] years that has
 * at least one month where [isEnabled] is true, skipping years with none; null (the arrow is off) when there isn't one.
 * Stays within YearMonth's 1..9999.
 */
internal fun nextPickableYear(from: Int, direction: Int, isEnabled: (YearMonth) -> Boolean, limit: Int = YEAR_SCAN_LIMIT): Int? {
    require(direction == 1 || direction == -1) { "direction is -1 or 1" }
    for (i in 1..limit) {
        val y = from + direction * i
        if (y !in 1..9999) return null
        if ((1..12).any { isEnabled(YearMonth(y, it)) }) return y
    }
    return null
}

/** A month tap: picks [month] only if it's enabled (a disabled cell can't be clicked either; this guards the callback). */
internal fun pickMonth(month: YearMonth, isEnabled: (YearMonth) -> Boolean, onPick: (YearMonth) -> Unit) {
    if (isEnabled(month)) onPick(month)
}

@Composable
private fun MonthCell(
    month: YearMonth,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    hinted: Boolean = false,
    hintLabel: String? = null,
) {
    val c = QsTheme.colors
    val description = Formatters.monthTitle(month)
    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = QsTheme.spacing.touchTarget)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                contentDescription = description
                role = Role.RadioButton
                if (hinted && hintLabel != null) stateDescription = hintLabel
            },
        shape = QsTheme.shapes.pill,
        color = if (selected) c.accentSoft else c.surface,
        contentColor = c.ink,
        border = BorderStroke(if (hinted) 2.dp else 1.dp, if (selected || hinted) c.accent else c.hairline),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                Modifier.padding(horizontal = 4.dp, vertical = 8.dp).clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (selected) Icon(QsIcons.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                Text(
                    Formatters.monthAbbr(month.month),
                    style = if (selected) QsTheme.type.labelStrong else QsTheme.type.label,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * [MonthGridPicker] in a [QsBottomSheet]: tapping a month picks it (the caller saves and closes). [below] sits under
 * the grid (a "Latest: Sep 2039" note, a one-tap fix). [asSheet] = false renders the same content inline for previews
 * and Paparazzi.
 */
@Composable
fun MonthGridPickerSheet(
    title: String,
    selected: YearMonth?,
    onPick: (YearMonth) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    initialYear: Int = selected?.year ?: error("MonthGridPickerSheet needs selected or initialYear"),
    isEnabled: (YearMonth) -> Boolean = { true },
    asSheet: Boolean = true,
    below: (@Composable ColumnScope.() -> Unit)? = null,
) {
    QsBottomSheet(title = title, onDismiss = onDismiss, modifier = modifier, subtitle = subtitle, inline = !asSheet) {
        MonthGridPicker(selected = selected, onPick = onPick, initialYear = initialYear, isEnabled = isEnabled)
        below?.invoke(this)
    }
}
