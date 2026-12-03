package com.qualityspend.app.feature.budgets

import com.qualityspend.app.ui.designsystem.components.CategorySwatch
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateBounds
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import com.qualityspend.app.ui.designsystem.components.BudgetProgressRow
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * The categories, most spent first, each with its bar color. Rows slide to their new places when the month
 * changes; a row whose bar piece isn't the [selected] one fades. Tapping a row opens its transactions.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun CategoryBudgets(state: BudgetsUiState, selected: String?, finders: Map<String, BringIntoViewRequester>, onOpenCategory: (String) -> Unit) {
    val listLabel = stringResource(R.string.budgets_category_list)
    LookaheadScope {
        QsListCard(Modifier.semantics { contentDescription = listLabel }) {
            state.lines.forEachIndexed { i, line ->
                key(line.categoryId) {
                    val alpha by animateFloatAsState(if (selected == null || selected == line.segmentKey) 1f else 0.35f, label = "row fade")
                    Column(
                        Modifier
                            .animateBounds(this@LookaheadScope)
                            .alpha(alpha)
                            .then(finders[line.categoryId]?.let { Modifier.bringIntoViewRequester(it) } ?: Modifier),
                    ) {
                        if (i > 0) QsDivider()
                        line.budget?.let { row ->
                            BudgetProgressRow(
                                row,
                                onClick = { onOpenCategory(line.categoryId) },
                                onClickLabel = stringResource(R.string.budgets_show_transactions, row.categoryName),
                            )
                        }
                        line.trackOnly?.let { TrackOnlyRowView(it, onOpenCategory) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrackOnlyRowView(row: TrackOnlyRow, onOpenCategory: (String) -> Unit) {
    val c = QsTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(
                onClickLabel = stringResource(R.string.budgets_show_transactions, row.name),
                role = Role.Button,
                onClick = { onOpenCategory(row.categoryId) },
            )
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CategorySwatch(row.swatchSlot)
            Column {
                Text(row.name, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(stringResource(R.string.budgets_track_only), style = QsTheme.type.caption, color = c.muted)
            }
        }
        MoneyText(row.spent)
        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.padding(start = 2.dp).size(16.dp))
    }
}
