package com.qualityspend.app.feature.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.AnimatedRows
import com.qualityspend.app.ui.designsystem.components.CaughtUpState
import com.qualityspend.app.ui.designsystem.components.QsAnimatedVisibility
import com.qualityspend.app.ui.designsystem.components.qsAnimateContentSize
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.PendingChip
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

/**
 * m-home's review card, extended per the team brief: the first rows inline. A row with a suggestion
 * gets a one-tap "Confirm"; tapping the row opens the transaction to choose (2 taps total).
 */
@Composable
internal fun ReviewCard(
    state: OverviewUiState,
    onAction: (OverviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenReviewList: () -> Unit,
    /** Needs review in every month: the caught-up card's "Review it" for accounts not counted here. */
    onOpenAllReview: () -> Unit = onOpenReviewList,
) {
    // The last state with something to review: what the card shows while it fades out after the last one.
    val reviewing = state.reviewCount > 0
    val last = remember { arrayOf(state) }
    if (reviewing) last[0] = state
    val haptics = rememberQsHaptics()
    Column(Modifier.fillMaxWidth().qsAnimateContentSize()) {
        QsAnimatedVisibility(visible = !reviewing) {
            val elsewhere = state.reviewElsewhereCount
            if (elsewhere > 0) {
                CaughtUpState(
                    stringResource(R.string.overview_caught_up_title),
                    detail = pluralStringResource(R.plurals.overview_review_elsewhere, elsewhere, elsewhere),
                    actionLabel = pluralStringResource(R.plurals.overview_review_elsewhere_action, elsewhere),
                    onAction = onOpenAllReview,
                )
            } else {
                CaughtUpState(stringResource(R.string.overview_caught_up))
            }
        }
        QsAnimatedVisibility(visible = reviewing) {
            ReviewListCard(
                if (reviewing) state else last[0],
                onConfirm = { id ->
                    haptics.confirm()
                    onAction(OverviewAction.Confirm(id))
                },
                onOpenTransaction = onOpenTransaction,
                onOpenReviewList = onOpenReviewList,
            )
        }
    }
}

@Composable
private fun ReviewListCard(
    state: OverviewUiState,
    onConfirm: (String) -> Unit,
    onOpenTransaction: (String) -> Unit,
    onOpenReviewList: () -> Unit,
) {
    val c = QsTheme.colors
    val stacked = isLargeFontScale()
    QsListCard {
        // Header: accent-soft band like the wireframe's review link card.
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpenReviewList)
                .semantics(mergeDescendants = true) {}
                .background(c.accentSoft)
                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconTile(size = 40.dp, shape = CircleShape, background = c.surface, border = null) {
                Icon(QsIcons.CheckCircle, contentDescription = null, tint = c.accent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pluralStringResource(R.plurals.overview_review_title, state.reviewCount, state.reviewCount),
                    style = QsTheme.type.bodyStrong,
                    color = c.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    if (state.uncategorizedCount > 0) {
                        pluralStringResource(R.plurals.overview_review_caption_uncat, state.uncategorizedCount, state.uncategorizedCount)
                    } else stringResource(R.string.overview_review_caption),
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
                if (stacked) ReviewAllLink(Modifier.padding(top = 4.dp))
            }
            if (!stacked) ReviewAllLink()
        }
        // Confirmed rows fade and collapse out; the next one grows in.
        AnimatedRows(state.reviewRows, key = { it.id }, dividerBeforeFirst = true) { row ->
            ReviewRow(row, onOpen = { onOpenTransaction(row.id) }, onConfirm = { onConfirm(row.id) })
        }
    }
}

@Composable
internal fun ReviewAllLink(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.overview_review_all), style = QsTheme.type.labelStrong, color = c.accent)
        Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun ReviewRow(row: ReviewRowModel, onOpen: () -> Unit, onConfirm: () -> Unit) {
    val c = QsTheme.colors
    val openLabel = stringResource(R.string.overview_open_a11y)
    val stacked = isLargeFontScale()
    val body = @Composable { m: Modifier ->
        // The row body opens the transaction; the Confirm button is its own target.
        Row(
            m
                .heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                .semantics(mergeDescendants = true) {}
                .padding(start = 16.dp, end = if (stacked) 16.dp else 0.dp, top = 10.dp, bottom = if (stacked) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.merchant, style = QsTheme.type.bodyMedium, color = c.ink)
                Text(
                    if (row.suggestedName != null) stringResource(R.string.overview_suggested, row.suggestedName, row.date)
                    else stringResource(R.string.overview_uncategorized_row, row.date),
                    style = QsTheme.type.caption,
                    color = c.muted,
                )
                if (row.pending) PendingChip(Modifier.padding(top = 4.dp))
            }
            MoneyText(row.amount, muted = row.pending)
        }
    }
    val action = @Composable {
        if (row.suggestedName != null) {
            QsSecondaryButton(
                text = stringResource(R.string.overview_confirm),
                onClick = onConfirm,
                icon = QsIcons.Check,
                emphasis = true,
                size = QsButtonSize.Small,
                accessibilityLabel = stringResource(R.string.overview_confirm_a11y, row.merchant, row.suggestedName),
            )
        } else {
            QsSecondaryButton(
                text = stringResource(R.string.overview_choose),
                onClick = onOpen,
                size = QsButtonSize.Small,
                accessibilityLabel = stringResource(R.string.overview_choose_a11y, row.merchant),
            )
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth()) {
            body(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.End) { action() }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            body(Modifier.weight(1f))
            action()
        }
    }
}
