package com.qualityspend.app.feature.upcoming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonBlock
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.components.skeletonPulse
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.UpcomingDisplay

/**
 * The series sheet (plan §3.3), from a card or screen row: when it's next, the usual amount, how often, the notes that
 * apply, its newest charges (a tap opens the purchase and closes the sheet) and "Not recurring" (an ink row: it can be
 * undone from the snackbar, so it isn't destructive).
 */
@Composable
fun UpcomingSeriesSheet(
    state: UpcomingSheetUiState,
    onDismiss: () -> Unit,
    onOpenCharge: (String) -> Unit,
    onRetryCharges: () -> Unit,
    onNotRecurring: (String) -> Unit,
    asSheet: Boolean = true,
) {
    val haptics = rememberQsHaptics()
    FeatureSheet(state.summary.title, onDismiss = onDismiss, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SeriesSummary(state.summary)
            SectionHeader(UpcomingDisplay.RECENT_CHARGES, Modifier.padding(top = 8.dp))
            val chargesError = state.chargesError
            when {
                state.chargesLoading -> ChargesSkeleton()
                chargesError != null -> QsCard(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                    Text(chargesError, style = QsTheme.type.small, color = QsTheme.colors.muted)
                    QsTextButton(
                        UpcomingDisplay.TRY_AGAIN, onRetryCharges,
                        modifier = Modifier.offset(x = (-12).dp),
                        accessibilityLabel = stringResource(R.string.upcoming_charges_retry_a11y),
                        textAlign = TextAlign.Start,
                    )
                }
                else -> QsListCard(state.charges) { row -> TransactionRow(row, onClick = { onOpenCharge(row.id) }) }
            }
            QsListCard(Modifier.padding(top = 8.dp)) {
                NavigationRow(
                    UpcomingDisplay.NOT_RECURRING,
                    onClick = {
                        haptics.tick()
                        onNotRecurring(state.id)
                    },
                    icon = QsIcons.Close,
                    subtitle = UpcomingDisplay.NOT_RECURRING_SUBTITLE,
                    showChevron = false,
                    onClickLabel = UpcomingDisplay.NOT_RECURRING_LABEL,
                )
            }
        }
    }
}

/** Next charge, Usually, How often and the notes: one TalkBack stop (the shared spoken summary). */
@Composable
private fun SeriesSummary(m: UpcomingDisplay.SheetModel) {
    QsCard(Modifier.clearAndSetSemantics { contentDescription = m.accessibilityText }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryLine(UpcomingDisplay.NEXT_CHARGE, m.nextCharge)
            SummaryLine(UpcomingDisplay.USUALLY, m.usually, money = true)
            m.howOften?.let { SummaryLine(UpcomingDisplay.HOW_OFTEN, it) }
            m.rangeNote?.let { HelperText(it, Modifier.offset(x = (-4).dp)) }
            m.lateNote?.let { InfoNote(it, QsIcons.Clock) }
            m.unknownNote?.let { InfoNote(it, QsIcons.Calendar) }
            m.pendingNote?.let { HelperText(it, Modifier.offset(x = (-4).dp)) }
        }
    }
}

/** "Next charge   Dec 16–19": label muted, value ink; at large text the label stacks over its value. */
@Composable
private fun SummaryLine(label: String, value: String, money: Boolean = false) {
    val c = QsTheme.colors
    val valueText = @Composable { m: Modifier ->
        if (money) MoneyText(value, m, style = QsTheme.type.bodyStrong) else Text(value, style = QsTheme.type.bodyStrong, color = c.ink, modifier = m)
    }
    if (isLargeFontScale()) {
        Column {
            Text(label, style = QsTheme.type.caption, color = c.muted)
            valueText(Modifier)
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = QsTheme.type.body, color = c.muted, modifier = Modifier.weight(1f))
            valueText(Modifier)
        }
    }
}

/** Three placeholder charge rows while the charges load. */
@Composable
private fun ChargesSkeleton() {
    val label = stringResource(R.string.upcoming_charges_loading)
    QsListCard(Modifier.skeletonPulse().clearAndSetSemantics { contentDescription = label }) {
        repeat(3) { i ->
            if (i > 0) QsDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(if (i % 2 == 0) 140.dp else 110.dp, 12.dp)
                Spacer(Modifier.weight(1f))
                SkeletonBlock(56.dp, 12.dp)
            }
        }
    }
}
