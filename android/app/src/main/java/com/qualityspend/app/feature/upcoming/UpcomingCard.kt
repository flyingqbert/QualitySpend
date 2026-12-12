package com.qualityspend.app.feature.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.qualityspend.app.ui.designsystem.components.SkeletonBlock
import com.qualityspend.app.ui.designsystem.components.skeletonPulse
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.AnimatedRows
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.UpcomingDisplay

/**
 * Overview › Upcoming (plan §3.1), after Top categories: "About $2,356 in the next 30 days", then the server's card rows
 * (at most 1 Late, 4 in all). A row opens the series sheet; "See all" opens the Upcoming screen. No warning color for
 * Late: the subtitle's first word says it. At large text the header stacks like the Saving card's and each amount moves
 * under its subtitle.
 */
@Composable
fun UpcomingCard(
    card: UpcomingCardModel,
    onSeeAll: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    QsListCard(modifier) {
        val title = @Composable { m: Modifier ->
            Text(UpcomingDisplay.TITLE, style = QsTheme.type.cardTitle, color = c.ink, modifier = m.semantics { heading() })
        }
        val total = @Composable { m: Modifier ->
            card.total?.let { Text(it, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = c.muted, modifier = m) }
        }
        val seeAll = @Composable { m: Modifier ->
            QsTextButton(UpcomingDisplay.SEE_ALL, onSeeAll, modifier = m, accessibilityLabel = UpcomingDisplay.SEE_ALL_LABEL)
        }
        if (isLargeFontScale()) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                title(Modifier)
                total(Modifier.padding(top = 2.dp))
                // Lined up with the text: the button's own padding is pulled back.
                seeAll(Modifier.offset(x = (-12).dp))
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    title(Modifier)
                    total(Modifier)
                }
                seeAll(Modifier)
            }
        }
        card.error?.let { error ->
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                Text(error, style = QsTheme.type.small, color = c.muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                QsTextButton(
                    UpcomingDisplay.TRY_AGAIN, onRetry,
                    modifier = Modifier.offset(x = (-12).dp),
                    accessibilityLabel = stringResource(R.string.upcoming_retry_a11y),
                    textAlign = TextAlign.Start,
                )
            }
        }
        // A list from another day being refetched: one placeholder row, never an empty card.
        if (card.refetching) RefetchingRow()
        AnimatedRows(card.rows, key = { it.id }) { row -> UpcomingRow(row, onOpenSeries) }
        // Nothing due in 30 days: under the header, or under a Late row (with a hairline between).
        card.emptyText?.let {
            if (card.rows.isNotEmpty()) QsDivider()
            Text(
                it, style = QsTheme.type.small, color = c.muted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (card.rows.isEmpty()) 4.dp else 12.dp, bottom = 16.dp),
            )
        }
    }
}

/** A row-shaped placeholder (one TalkBack stop: "Loading upcoming charges"). */
@Composable
private fun RefetchingRow() {
    val label = stringResource(R.string.upcoming_loading)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).skeletonPulse().clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(140.dp, 12.dp)
            SkeletonBlock(96.dp, 10.dp, strong = false)
        }
        SkeletonBlock(56.dp, 12.dp)
    }
}

/** A series row (card and screen): merchant, subtitle, amount; one TalkBack stop with the shared spoken sentence. */
@Composable
internal fun UpcomingRow(row: UpcomingRowModel, onOpen: (String) -> Unit) {
    NavigationRow(
        title = row.merchant,
        onClick = { onOpen(row.id) },
        modifier = Modifier.semantics { contentDescription = row.accessibilityText },
        subtitle = row.subtitle,
        amount = row.amount,
        onClickLabel = UpcomingDisplay.SHOW_DETAILS,
    )
}
