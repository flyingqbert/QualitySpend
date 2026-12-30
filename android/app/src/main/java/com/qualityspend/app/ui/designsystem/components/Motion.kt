package com.qualityspend.app.ui.designsystem.components

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import com.qualityspend.app.ui.designsystem.theme.LocalStaticVisuals
import com.qualityspend.shared.display.countUpFrom
import com.qualityspend.shared.model.Money

/** How long a count-up (Free to spend, goal totals) and a row's fade/collapse take. */
const val QS_MOTION_MS = 400

/**
 * True when animations should be skipped: the system's "Remove animations" (animator duration scale 0),
 * previews and Paparazzi (which then draw the final state). Every motion in the design system checks this.
 */
@Composable
fun reduceMotion(): Boolean {
    if (LocalInspectionMode.current || LocalStaticVisuals.current) return true
    val context = LocalContext.current
    return remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/**
 * [QsAnimatedVisibility] over [state], for a caller that waits until it's [MutableTransitionState.isIdle] (Bills' tools). Takes
 * [millis] each way.
 */
@Composable
fun ColumnScope.QsAnimatedVisibility(state: MutableTransitionState<Boolean>, millis: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduce = reduceMotion()
    AnimatedVisibility(
        visibleState = state,
        modifier = modifier,
        enter = if (reduce) EnterTransition.None else fadeIn(tween(millis)) + expandVertically(tween(millis), expandFrom = Alignment.Top),
        exit = if (reduce) ExitTransition.None else fadeOut(tween(millis)) + shrinkVertically(tween(millis), shrinkTowards = Alignment.Top),
    ) { content() }
}

/** [AnimatedVisibility] in a column: fades and expands in, fades and collapses out; appears/disappears at once with [reduceMotion]. */
@Composable
fun ColumnScope.QsAnimatedVisibility(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduce = reduceMotion()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduce) EnterTransition.None else fadeIn(tween(QS_MOTION_MS)) + expandVertically(tween(QS_MOTION_MS)),
        exit = if (reduce) ExitTransition.None else fadeOut(tween(QS_MOTION_MS / 2)) + shrinkVertically(tween(QS_MOTION_MS)),
    ) { content() }
}

/** [animateContentSize] with the design system's timing; none with [reduceMotion]. */
@Composable
fun Modifier.qsAnimateContentSize(): Modifier = if (reduceMotion()) this else animateContentSize(tween(QS_MOTION_MS))

/** How long the checkboxes and the action bar take to fade in when selecting starts. */
const val QS_FADE_MS = 150

/** Fades in once, when it first shows; there at once with [reduceMotion]. Takes its place in the layout right away. */
@Composable
fun Modifier.qsFadeIn(): Modifier {
    if (reduceMotion()) return this
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(QS_FADE_MS)) }
    return this.graphicsLayer { this.alpha = alpha.value }
}

/** `Modifier.animateItem()` for a LazyColumn item (fades in/out, slides to its new place); none with [reduceMotion]. */
@Composable
fun LazyItemScope.qsAnimateItem(modifier: Modifier = Modifier): Modifier = if (reduceMotion()) modifier else modifier.animateItem()

/**
 * Rows in a list card that fade and collapse out when they leave [items] (Mark reviewed, a swipe, Confirm)
 * and grow in when they arrive. Rows already there on first show don't animate, so snapshots draw them.
 * A hairline goes between rows ([dividerBeforeFirst] also puts one above the first, under a card header).
 */
@Composable
fun <T> ColumnScope.AnimatedRows(
    items: List<T>,
    key: (T) -> Any,
    dividerBeforeFirst: Boolean = false,
    row: @Composable (T) -> Unit,
) {
    val reduce = reduceMotion()
    // Plain holder (not state): rebuilt from [items] on every composition; [removed] recomposes once an exit ends.
    val holder = remember { RowsHolder<T>() }
    var removed by remember { mutableIntStateOf(0) }
    removed.let { }
    val merged = mergeRows(holder.rows, items, key, appearNow = holder.firstShow || reduce, keepLeaving = !reduce)
    holder.rows = merged
    holder.firstShow = false
    merged.forEachIndexed { i, entry ->
        key(entry.key) {
            AnimatedVisibility(
                visibleState = entry.state,
                enter = if (reduce) EnterTransition.None else fadeIn(tween(QS_MOTION_MS)) + expandVertically(tween(QS_MOTION_MS)),
                exit = if (reduce) ExitTransition.None else fadeOut(tween(QS_MOTION_MS / 2)) + shrinkVertically(tween(QS_MOTION_MS)),
            ) {
                Column {
                    if (i > 0 || dividerBeforeFirst) QsDivider()
                    row(entry.item)
                }
            }
            // Gone for good once its exit finishes.
            val gone = entry.state.isIdle && !entry.state.currentState && !entry.state.targetState
            LaunchedEffect(gone) {
                if (gone) {
                    holder.rows = holder.rows.filterNot { it.key == entry.key }
                    removed++
                }
            }
        }
    }
}

private class RowsHolder<T> {
    var rows: List<AnimatedRow<T>> = emptyList()
    var firstShow = true
}

/** A [QsListCard] whose rows fade and collapse out when they leave [items] ([AnimatedRows]). */
@Composable
fun <T> QsAnimatedListCard(items: List<T>, key: (T) -> Any, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    QsListCard(modifier) { AnimatedRows(items, key, row = row) }
}

private class AnimatedRow<T>(val key: Any, val item: T, val state: MutableTransitionState<Boolean>)

/** The current rows in order, with rows that just left kept in their old place (fading out) until their exit ends. */
private fun <T> mergeRows(old: List<AnimatedRow<T>>, items: List<T>, key: (T) -> Any, appearNow: Boolean, keepLeaving: Boolean): List<AnimatedRow<T>> {
    val byKey = old.associateBy { it.key }
    val newKeys = items.map(key).toSet()
    val current = items.map { item ->
        val k = key(item)
        val was = byKey[k]
        when {
            was == null -> AnimatedRow(k, item, MutableTransitionState(appearNow).apply { targetState = true })
            was.item == item && was.state.targetState -> was
            else -> AnimatedRow(k, item, was.state.apply { targetState = true })
        }
    }.toMutableList()
    // Leaving rows go back after the row that was before them.
    old.forEachIndexed { i, leaving ->
        if (leaving.key in newKeys || !keepLeaving) return@forEachIndexed
        leaving.state.targetState = false
        val before = old.subList(0, i).lastOrNull { prev -> current.any { it.key == prev.key } }
        val at = if (before == null) 0 else current.indexOfFirst { it.key == before.key } + 1
        current.add(at, leaving)
    }
    return if (current.size == old.size && current.indices.all { current[it] === old[it] }) old else current
}

/**
 * Money that counts to its value with a short tween on first show and whenever it changes ("$434.07").
 * [text] is the final, pre-formatted text (what's shown at rest and what TalkBack reads); [format] formats
 * the in-between amounts with the same shared formatter (`Money::format`, `Money::formatShort`, …).
 */
@Composable
fun CountUpText(
    value: Money,
    text: String,
    format: (Money) -> String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val reduce = reduceMotion()
    val shown = countUp(value, reduce)
    Text(
        if (reduce || shown == value) text else format(shown),
        style = style,
        color = color,
        maxLines = maxLines,
        modifier = modifier.clearAndSetSemantics { contentDescription = text },
    )
}

/** The amount to show now while counting from the last value (or $0 on first show) to [value]. */
@Composable
fun countUp(value: Money, reduce: Boolean = reduceMotion()): Money {
    var from by remember { mutableStateOf(if (reduce) value else Money.ZERO) }
    var target by remember { mutableStateOf(value) }
    val progress = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(value, reduce) {
        if (reduce) {
            from = value; target = value
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (value != target) {
            // Count on from what's showing now.
            from = target.countUpFrom(from, progress.value)
            target = value
            progress.snapTo(0f)
        }
        progress.animateTo(1f, tween(QS_MOTION_MS, easing = FastOutSlowInEasing))
        from = value
    }
    return target.countUpFrom(from, progress.value)
}

/** A gentle alpha pulse for loading placeholders (no shimmer); steady with [reduceMotion]. */
@Composable
fun Modifier.skeletonPulse(): Modifier {
    if (reduceMotion()) return this
    val alpha by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 1f,
        targetValue = 0.5f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "skeleton alpha",
    )
    return this.graphicsLayer { this.alpha = alpha }
}
