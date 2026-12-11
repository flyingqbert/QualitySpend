package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.YearMonthCard
import kotlinx.datetime.YearMonth

private val Gap = 8.dp
private val CardPadding = 12.dp

/**
 * A year as neutral month cards: the month's name, its amount in whole dollars and a note ("so far"). Three columns, or as
 * many as fit "September" at the person's text size, so nothing clips. Tapping a card opens that month; one that hasn't
 * started (`canOpen` false) is muted on the ground color, has no amount and can't be tapped. Each card is one TalkBack
 * stop that reads the exact amount.
 */
@Composable
fun MonthAmountGrid(months: List<YearMonthCard>, onOpen: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    CardGrid(months, modifier) { m, cell -> MonthAmountCard(m, onOpen, cell) }
}

/** [MonthAmountGrid] while it loads; the caller gives the whole skeleton its one spoken label and pulse. */
@Composable
fun MonthAmountGridSkeleton(modifier: Modifier = Modifier) {
    CardGrid(List(12) { it }, modifier) { i, cell ->
        QsCard(cell, contentPadding = PaddingValues(CardPadding)) {
            Column(Modifier.heightIn(min = 42.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                SkeletonBlock(if (i % 2 == 0) 56.dp else 44.dp, 10.dp, strong = false)
                SkeletonBlock(64.dp, 12.dp)
            }
        }
    }
}

@Composable
private fun <T> CardGrid(items: List<T>, modifier: Modifier, card: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // "September" is 6 ems of the 13sp name. Measured from that size: large sizes (78.sp) scale less than small text does.
        val minWidth = with(LocalDensity.current) { 13.sp.toDp() } * 6 + CardPadding * 2
        val columns = ((maxWidth + Gap) / (minWidth + Gap)).toInt().coerceIn(1, 3)
        Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
            items.chunked(columns).forEach { row ->
                // Cards in a row share a height: "so far" makes the current month's a line taller.
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    row.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }
}

@Composable
private fun MonthAmountCard(m: YearMonthCard, onOpen: (YearMonth) -> Unit, modifier: Modifier) {
    val c = QsTheme.colors
    QsCard(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = m.accessibilityText },
        contentPadding = PaddingValues(CardPadding),
        onClick = if (m.canOpen) ({ onOpen(m.month) }) else null,
        onClickLabel = m.openLabel,
        background = if (m.canOpen) c.surface else c.ground,
    ) {
        Column(Modifier.heightIn(min = 40.dp).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(m.name, style = QsTheme.type.captionMedium, color = c.muted)
            m.amount?.let { Text(it, style = QsTheme.type.amount, color = c.ink) }
            m.note?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
        }
    }
}
