package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * Empty state inside a card ("Nothing to review", "No transactions match").
 * Icon in an accent-soft circle, title, body, optional action and a quieter second one under it ("Show suggestions").
 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = QsIcons.CheckCircle,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondActionLabel: String? = null,
    onSecondAction: (() -> Unit)? = null,
    /** For the action's button (a [TalkBackFocus] target). */
    actionModifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconTile(size = 48.dp, shape = CircleShape, background = c.accentSoft, border = null) {
                Icon(icon, contentDescription = null, tint = c.accent, modifier = Modifier.size(24.dp))
            }
            Text(title, style = QsTheme.type.bodyStrong, color = c.ink, textAlign = TextAlign.Center)
            Text(body, style = QsTheme.type.caption, color = c.muted, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) {
                QsSecondaryButton(actionLabel, onAction, emphasis = true, modifier = Modifier.padding(top = 4.dp).then(actionModifier))
            }
            if (secondActionLabel != null && onSecondAction != null) QsTextButton(secondActionLabel, onSecondAction)
        }
    }
}

/**
 * Needs review is empty (Overview's review card, the Needs review list): a check in an accent-soft circle and
 * one short sentence. Calm on purpose: no title. TalkBack announces it when it appears. Overview adds a muted
 * [detail] and an [actionLabel] when transactions still wait in Review on accounts it doesn't count.
 */
@Composable
fun CaughtUpState(
    text: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconTile(size = 48.dp, shape = CircleShape, background = c.accentSoft, border = null, modifier = Modifier.padding(bottom = 8.dp)) {
                    Icon(QsIcons.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(24.dp))
                }
                Text(text, style = QsTheme.type.bodyMedium, color = c.ink, textAlign = TextAlign.Center)
                if (detail != null) Text(detail, style = QsTheme.type.caption, color = c.muted, textAlign = TextAlign.Center)
            }
            if (actionLabel != null && onAction != null) QsTextButton(actionLabel, onAction)
        }
    }
}

/**
 * One placeholder bar or block for a loading skeleton: [strong] is hairline-toned, otherwise ground-toned.
 * [width] unspecified fills the width (a progress bar).
 */
@Composable
fun SkeletonBlock(width: Dp, height: Dp, modifier: Modifier = Modifier, strong: Boolean = true, shape: Shape = QsTheme.shapes.pill) {
    val c = QsTheme.colors
    Box(
        modifier
            .then(if (width.isSpecified) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(height)
            .clip(shape)
            .background(if (strong) c.hairline else c.ground),
    )
}

/** First-load state: a centered spinner with a label TalkBack announces. Prefer [SkeletonList] for lists. */
@Composable
fun LoadingState(modifier: Modifier = Modifier, label: String = "Loading") {
    Box(modifier.fillMaxSize().semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = QsTheme.colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
    }
}

/** Placeholder rows (hairline-colored bars) shaped like transaction rows, for first load of a list. */
@Composable
fun SkeletonList(rows: Int = 5, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    QsListCard(modifier.semantics { contentDescription = "Loading" }.skeletonPulse()) {
        repeat(rows) { i ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(if (i % 2 == 0) 140.dp else 104.dp).height(12.dp).clip(QsTheme.shapes.pill).background(c.hairline))
                    Box(Modifier.width(80.dp).height(18.dp).clip(QsTheme.shapes.pill).background(c.ground))
                }
                Box(Modifier.width(56.dp).height(12.dp).clip(QsTheme.shapes.pill).background(c.hairline))
            }
            if (i < rows - 1) QsDivider()
        }
    }
}

/** Placeholder shaped like an account card (40dp tile, two lines, status line, button block). */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    QsCard(modifier.semantics { contentDescription = "Loading" }.skeletonPulse()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).clip(QsTheme.shapes.control).background(c.ground))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(180.dp).height(14.dp).clip(QsTheme.shapes.pill).background(c.hairline))
                    Box(Modifier.width(140.dp).height(12.dp).clip(QsTheme.shapes.pill).background(c.ground))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(96.dp).height(12.dp).clip(QsTheme.shapes.pill).background(c.hairline))
                    Box(Modifier.width(200.dp).height(12.dp).clip(QsTheme.shapes.pill).background(c.ground))
                }
                Box(Modifier.width(96.dp).height(48.dp).clip(QsTheme.shapes.control).background(c.ground))
            }
        }
    }
}

/**
 * Full error state (nothing cached to show): message + "Try again".
 * When cached data exists, keep showing it and use [InlineErrorBanner] instead.
 */
@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Couldn't load this",
    icon: ImageVector = QsIcons.Offline,
) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconTile(size = 48.dp, shape = CircleShape) {
                Icon(icon, contentDescription = null, tint = c.ink, modifier = Modifier.size(24.dp))
            }
            Text(title, style = QsTheme.type.bodyStrong, color = c.ink, textAlign = TextAlign.Center)
            Text(message, style = QsTheme.type.caption, color = c.muted, textAlign = TextAlign.Center)
            QsSecondaryButton("Try again", onRetry, icon = QsIcons.Sync, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Compact one-line error above cached content ("You're offline. Showing what was last synced."). */
@Composable
fun InlineErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = QsIcons.Offline,
    onRetry: (() -> Unit)? = null,
) {
    val c = QsTheme.colors
    QsCard(modifier, contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            Text(message, style = QsTheme.type.caption, color = c.ink, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            if (onRetry != null) QsTextButton("Retry", onRetry)
        }
    }
}
