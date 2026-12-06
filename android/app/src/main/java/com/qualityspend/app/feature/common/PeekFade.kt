package com.qualityspend.app.feature.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.PeekButton
import com.qualityspend.app.ui.designsystem.components.reduceMotion

/**
 * Hide balances: a peek group's content crossfades between masked and real (150 ms; at once with reduced motion), keyed
 * on [Hideable.hidden] only, so other updates (a slider drag) recompose in place.
 */
@Composable
fun <T> PeekFade(item: Hideable<T>, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val ms = if (reduceMotion()) 0 else 150
    AnimatedContent(
        item,
        modifier,
        transitionSpec = { (fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))).using(null) },
        contentKey = { it.hidden },
        label = "peek",
    ) { content(it.value) }
}

/** The Eye of a group with no row action of its own: "Show amounts" (masked) / "Hide amounts" (peeked). Nothing when off. */
@Composable
fun AmountsPeekButton(item: Hideable<*>, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    if (!item.peekable) return
    PeekButton(
        hidden = item.hidden,
        label = stringResource(if (item.hidden) R.string.peek_show_amounts else R.string.peek_hide_amounts),
        onClick = onToggle,
        modifier = modifier,
    )
}
