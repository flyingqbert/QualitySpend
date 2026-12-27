package com.qualityspend.app.feature.budgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.BudgetProgressBar
import com.qualityspend.app.ui.designsystem.components.OverByText
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.TotalBudgetModel

/**
 * Budgets › Spending, under the spending bar: every category budget added up for the selected month
 * (design/total-budget/plan.md §2a). Not tappable: the rows below are the drill-down. All text comes from [TotalBudgetModel].
 */
@Composable
internal fun TotalBudgetCard(t: TotalBudgetModel) {
    val c = QsTheme.colors
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.budgets_total_title),
                style = QsTheme.type.captionMedium,
                color = c.muted,
                modifier = Modifier.semantics { heading() },
            )
            BudgetProgressBar(progress = t.progress, over = t.over, label = t.barLabel, stateDescription = t.barState, height = 10.dp)
            // Amounts and caption read as one sentence ("$2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets.").
            Column(Modifier.clearAndSetSemantics { contentDescription = t.accessibilityText }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val spent: @Composable (Modifier) -> Unit = { mod ->
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(t.spentText) }
                            withStyle(SpanStyle(color = c.muted)) { append(" ${t.ofText}") }
                        },
                        style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers),
                        modifier = mod,
                    )
                }
                val left: @Composable () -> Unit = {
                    if (t.over) OverByText(t.leftText, style = QsTheme.type.small)
                    else Text(t.leftText, style = QsTheme.type.small.copy(fontFeatureSettings = TabularNumbers), color = c.muted, maxLines = 1)
                }
                if (isLargeFontScale()) {
                    spent(Modifier)
                    left()
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        spent(Modifier.weight(1f))
                        left()
                    }
                }
                // Plain Text(String): a category name with %, $ or & is shown as stored.
                Text(t.caption, style = QsTheme.type.caption, color = c.muted)
            }
        }
    }
}
