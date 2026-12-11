package com.qualityspend.app.feature.yearreview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.MonthAmountGrid
import com.qualityspend.app.ui.designsystem.components.MonthAmountGridSkeleton
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SkeletonBlock
import com.qualityspend.app.ui.designsystem.components.SyncRefreshBox
import com.qualityspend.app.ui.designsystem.components.skeletonPulse
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.display.YearReviewModel
import com.qualityspend.shared.display.YearSwitcherModel
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.datetime.YearMonth
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun YearInReviewRoute(
    onBack: () -> Unit,
    /** A month's card: Overview on that month. */
    onOpenMonth: (YearMonth) -> Unit,
    vm: YearInReviewViewModel = koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, onShown = { vm.onAction(YearInReviewAction.MessageShown) })
    YearInReviewScreen(state, vm::onAction, onBack, onOpenMonth)
}

/** A calendar year: its total, then a card per month. Stateless. */
@Composable
fun YearInReviewScreen(
    state: YearInReviewUiState,
    onAction: (YearInReviewAction) -> Unit,
    onBack: () -> Unit,
    onOpenMonth: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(YearReviewDisplay.TITLE, onBack = onBack, backLabel = YearReviewDisplay.BACK_LABEL)
        SyncRefreshBox(syncing = state.syncing, onSync = { onAction(YearInReviewAction.Sync) }, modifier = Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                YearSwitcher(state.switcher, onAction)
                when {
                    state.error != null -> ErrorState(state.error, onRetry = { onAction(YearInReviewAction.Retry) })
                    state.review == null -> YearSkeleton()
                    else -> {
                        state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(YearInReviewAction.Retry) }) }
                        YearTotalCard(state.review)
                        MonthAmountGrid(state.review.months, onOpenMonth)
                    }
                }
            }
        }
    }
}

/** Budgets' month switcher, for years. */
@Composable
private fun YearSwitcher(s: YearSwitcherModel, onAction: (YearInReviewAction) -> Unit) {
    val c = QsTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsIconButton(
            QsIcons.ChevronLeft, s.previousLabel, { onAction(YearInReviewAction.PreviousYear) },
            outlined = true, enabled = s.previousYear != null, tint = if (s.previousYear != null) c.ink else c.hairline,
        )
        Text(
            s.title,
            style = QsTheme.type.monthTitle,
            color = c.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        QsIconButton(
            QsIcons.ChevronRight, s.nextLabel, { onAction(YearInReviewAction.NextYear) },
            outlined = true, enabled = s.nextYear != null, tint = if (s.nextYear != null) c.ink else c.hairline,
        )
    }
}

@Composable
private fun YearTotalCard(review: YearReviewModel) {
    val c = QsTheme.colors
    QsCard {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(review.heading, style = QsTheme.type.captionMedium, color = c.muted)
            MoneyText(review.total, style = QsTheme.type.heroAmount)
            review.emptyText?.let { Text(it, style = QsTheme.type.caption, color = c.muted) }
        }
    }
}

/** A year's first load, shaped like the total and the grid. One TalkBack stop. */
@Composable
private fun YearSkeleton() {
    Column(
        Modifier.fillMaxWidth().skeletonPulse().clearAndSetSemantics { contentDescription = YearReviewDisplay.LOADING_LABEL },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        QsCard {
            Column(Modifier.heightIn(min = 65.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                SkeletonBlock(120.dp, 12.dp)
                SkeletonBlock(176.dp, 32.dp, shape = QsTheme.shapes.control)
            }
        }
        MonthAmountGridSkeleton()
    }
}

/** State from the shared fake data, for previews and Paparazzi. */
fun previewYearInReviewState(year: Int = 2026, backend: FakeBackend = FakeBackend()): YearInReviewUiState =
    yearInReviewUiState(ShownYear(year, Loadable(backend.overview.spendingYear(year).value.value)), backend.data.today)

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun YearInReviewPreview() {
    QualitySpendTheme { YearInReviewScreen(previewYearInReviewState(), {}, {}, {}) }
}
