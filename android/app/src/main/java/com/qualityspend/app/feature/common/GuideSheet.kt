package com.qualityspend.app.feature.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.ExampleChip
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsStepProgress
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.reduceMotion
import com.qualityspend.app.ui.designsystem.components.rememberTalkBackFocus
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One page of a [GuideSheet]: one idea. [picture]: the app's own components with made-up data, next to a tag that says so;
 * it ignores taps, and TalkBack skips it, so the words must say the same thing.
 */
@Immutable
class GuidePage(val title: String, val text: String, val helper: String? = null, val picture: @Composable () -> Unit)

/**
 * The header's text button on a page before the last, in place of × ("Skip to alerts"). [jumpToPage]: the page it moves
 * to; null closes the sheet ([GuideSheet]'s `onClose`). [spokenLabel]: what TalkBack says, when it isn't [label].
 */
@Immutable
class GuideSkip(val label: String, val spokenLabel: String = label, val jumpToPage: Int? = null)

@Immutable
class GuideButton(val label: String, val onClick: () -> Unit)

/**
 * The last page's footer in place of Back and "Got it" (Getting started's "Turn on notifications" / "Not now"). Side by
 * side, [secondary] first; stacked at large text, [primary] on top.
 */
@Immutable
class GuideFinish(val primary: GuideButton, val secondary: GuideButton? = null)

/** How long Next ignores taps after a page change, so a double tap can't skip a page or close the sheet. */
private const val NEXT_PAUSE_MS = 300L

/**
 * A walkthrough: short pages in a [FeatureSheet], moved with Next, Back or a sideways swipe. ×, a tap outside, a swipe down
 * and the system Back leave it from any page ([onClose], as "Got it" does).
 *
 * Every page is as tall as the tallest, so the buttons stay put. A page that doesn't fit scrolls, with "Scroll for more"
 * above the pinned buttons until its end; at large text the words come before the picture. It starts at the first page each
 * time it opens ([initialPage] is for previews) and keeps its page over a rotation.
 *
 * [skip]: the header's text button on [page] (null for that page, or no [skip] at all: ×). [finish]: the last page's
 * buttons. [closeLabel]: what TalkBack says for ×. [onPageShown]: a page has settled on screen (the first one too).
 */
@Composable
fun GuideSheet(
    title: String,
    pages: List<GuidePage>,
    onClose: () -> Unit,
    asSheet: Boolean = true,
    initialPage: Int = 0,
    skip: ((page: Int) -> GuideSkip?)? = null,
    finish: GuideFinish? = null,
    closeLabel: String = "Close",
    onPageShown: (page: Int) -> Unit = {},
) {
    val pager = rememberPagerState(initialPage) { pages.size }
    val scrolls = pages.map { rememberScrollState() }
    val scope = rememberCoroutineScope()
    val reduce = reduceMotion()
    val focus = rememberTalkBackFocus()
    // The page being moved to, so the words and buttons change with the tap and not halfway through the slide.
    val shown = pager.targetPage
    val last = shown == pages.lastIndex

    var paused by remember { mutableStateOf(false) }
    var pause by remember { mutableStateOf<Job?>(null) }
    fun pauseNext() {
        paused = true
        pause?.cancel()
        pause = scope.launch { delay(NEXT_PAUSE_MS); paused = false }
    }
    var settled by remember { mutableIntStateOf(shown) }
    LaunchedEffect(shown) {
        if (shown == settled) return@LaunchedEffect
        settled = shown
        pauseNext()
        focus.moveTo(pageKey(shown))
    }
    fun go(page: Int) {
        scope.launch { if (reduce) pager.scrollToPage(page) else pager.animateScrollToPage(page) }
    }
    val pageShown by rememberUpdatedState(onPageShown)
    LaunchedEffect(pager.settledPage) { pageShown(pager.settledPage) }
    val headerSkip = skip?.invoke(shown)

    FeatureSheet(
        title = title,
        subtitle = stringResource(R.string.guide_position, shown + 1, pages.size),
        onDismiss = onClose,
        asSheet = asSheet,
        closeLabel = closeLabel,
        headerAction = headerSkip?.let { s ->
            {
                QsTextButton(
                    s.label,
                    onClick = {
                        val to = s.jumpToPage
                        if (to == null) onClose() else if (to != shown) { pauseNext(); go(to) }
                    },
                    accessibilityLabel = s.spokenLabel.takeIf { it != s.label },
                )
            }
        },
        footer = {
            ScrollHint(scrolls[shown])
            if (last && finish != null) {
                FinishButtons(finish, enabled = { !paused })
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shown > 0) {
                    QsSecondaryButton(stringResource(R.string.common_back), onClick = { go(shown - 1) }, modifier = Modifier.weight(1f))
                }
                QsPrimaryButton(
                    stringResource(if (last) R.string.guide_got_it else R.string.guide_next),
                    onClick = {
                        if (!paused) {
                            if (last) onClose() else {
                                // Set here too: a second tap can come before the page change is drawn.
                                pauseNext()
                                go(shown + 1)
                            }
                        }
                    },
                    size = QsButtonSize.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) {
        QsStepProgress(done = shown + 1, total = pages.size)
        HorizontalPager(
            pager,
            // All pages are measured, so the pager is as tall as the tallest.
            beyondViewportPageCount = pages.size,
            pageSpacing = 16.dp,
            verticalAlignment = Alignment.Top,
            modifier = Modifier.weight(1f, fill = false).testTag(GUIDE_PAGER_TAG),
        ) { i ->
            val page = pages[i]
            val spoken = listOfNotNull("${stringResource(R.string.guide_position, i + 1, pages.size)}.", "${page.title}.", page.text, page.helper).joinToString(" ")
            Column(Modifier.fillMaxWidth().verticalScroll(scrolls[i])) {
                // One stop per page; the ones off screen aren't there.
                Column(
                    focus.target(pageKey(i)).clearAndSetSemantics { if (i == shown) contentDescription = spoken },
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (isLargeFontScale()) {
                        Words(page)
                        Picture(page)
                    } else {
                        Picture(page)
                        Words(page)
                    }
                }
            }
        }
    }
}

const val GUIDE_PAGER_TAG = "guide-pager"

/** The last page's [GuideFinish]: secondary then primary side by side; at large text stacked, primary on top. */
@Composable
private fun FinishButtons(finish: GuideFinish, enabled: () -> Boolean) {
    val primary = @Composable { m: Modifier ->
        QsPrimaryButton(finish.primary.label, onClick = { if (enabled()) finish.primary.onClick() }, size = QsButtonSize.Medium, modifier = m)
    }
    val secondary = finish.secondary?.let { b ->
        @Composable { m: Modifier -> QsSecondaryButton(b.label, onClick = { if (enabled()) b.onClick() }, modifier = m) }
    }
    if (isLargeFontScale() || secondary == null) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            primary(Modifier.fillMaxWidth())
            secondary?.invoke(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            secondary(Modifier.weight(1f))
            // The longer label ("Turn on notifications") gets the room.
            primary(Modifier.weight(1.6f))
        }
    }
}

private fun pageKey(page: Int) = "page-$page"

@Composable
private fun Words(page: GuidePage) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(page.title, style = QsTheme.type.cardTitle, color = QsTheme.colors.ink)
        Text(page.text, style = QsTheme.type.body, color = QsTheme.colors.ink)
        page.helper?.let { Text(it, style = QsTheme.type.caption, color = QsTheme.colors.muted, modifier = Modifier.padding(top = 2.dp)) }
    }
}

@Composable
private fun Picture(page: GuidePage) {
    val large = isLargeFontScale()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(QsTheme.shapes.card)
            .background(QsTheme.colors.accentSoft)
            .inert()
            .heightIn(min = if (large) 0.dp else 248.dp)
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        ExampleChip(stringResource(R.string.guide_example), Modifier.align(Alignment.TopStart))
        // Centered in what's left under the tag.
        Box(Modifier.fillMaxWidth().padding(top = if (large) 42.dp else 32.dp), contentAlignment = Alignment.Center) { page.picture() }
    }
}

/** Real buttons in a picture: no taps (a swipe still turns the page) and no keyboard focus. */
private fun Modifier.inert() = this
    .focusProperties { onEnter = { cancelFocusChange() } }
    .focusGroup()
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (it.changedToDown()) it.consume() }
        }
    }

/** "Scroll for more" while the open page has more below. A page that scrolls keeps the line's space at its end too. */
@Composable
private fun ScrollHint(scroll: ScrollState) {
    val scrolls = scroll.maxValue in 1 until Int.MAX_VALUE
    if (!scrolls) return
    val c = QsTheme.colors
    Row(
        Modifier.fillMaxWidth().alpha(if (scroll.canScrollForward) 1f else 0f).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(QsIcons.ChevronDown, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
        Text(stringResource(R.string.guide_scroll), style = QsTheme.type.caption, color = c.muted)
    }
}
