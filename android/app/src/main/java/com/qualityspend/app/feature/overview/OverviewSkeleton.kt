package com.qualityspend.app.feature.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.QsCard
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.SkeletonBlock
import com.qualityspend.app.ui.designsystem.components.skeletonPulse
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Overview's first load: hairline-toned placeholders shaped like the month summary, Top categories and the
 * review card, pulsing gently (steady with "Remove animations" and in snapshots). One TalkBack stop.
 */
@Composable
internal fun OverviewSkeleton(modifier: Modifier = Modifier) {
    val label = stringResource(R.string.overview_loading)
    Column(
        modifier.fillMaxWidth().skeletonPulse().clearAndSetSemantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SummarySkeleton()
        TopCategoriesSkeleton()
        ReviewSkeleton()
    }
}

@Composable
private fun SummarySkeleton() {
    QsCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(120.dp, 12.dp)
                Spacer(Modifier.weight(1f))
                SkeletonBlock(72.dp, 12.dp, strong = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonBlock(152.dp, 32.dp, shape = QsTheme.shapes.control)
                SkeletonBlock(88.dp, 12.dp, strong = false)
            }
            SkeletonBlock(Dp.Unspecified, 10.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(128.dp, 12.dp)
                Spacer(Modifier.weight(1f))
                SkeletonBlock(80.dp, 12.dp, strong = false)
            }
        }
    }
}

@Composable
private fun TopCategoriesSkeleton() {
    QsListCard {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(132.dp, 16.dp)
            Spacer(Modifier.weight(1f))
            SkeletonBlock(72.dp, 12.dp, strong = false)
        }
        val names = listOf(112.dp, 84.dp, 128.dp, 96.dp)
        names.forEachIndexed { i, w ->
            if (i > 0) QsDivider()
            // Like a budget row: name over its bar on the left, amount over what's left on the right.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SkeletonBlock(w, 12.dp)
                    SkeletonBlock(Dp.Unspecified, 6.dp)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkeletonBlock(if (i % 2 == 0) 112.dp else 96.dp, 12.dp)
                    SkeletonBlock(72.dp, 10.dp, strong = false)
                }
            }
        }
    }
}

@Composable
private fun ReviewSkeleton() {
    QsListCard {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SkeletonBlock(40.dp, 40.dp, strong = false, shape = CircleShape)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonBlock(144.dp, 14.dp)
                SkeletonBlock(184.dp, 10.dp, strong = false)
            }
        }
        repeat(2) { i ->
            QsDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBlock(if (i == 0) 120.dp else 96.dp, 12.dp)
                    SkeletonBlock(152.dp, 10.dp, strong = false)
                }
                SkeletonBlock(56.dp, 12.dp)
                SkeletonBlock(80.dp, 32.dp, strong = false, shape = QsTheme.shapes.control)
            }
        }
    }
}
