package com.qualityspend.app.ui.designsystem.components

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.qualityspend.app.ui.designsystem.theme.LocalStaticVisuals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Moves TalkBack to another element after an action took the focused one away (a hidden suggestion, a guide's page). Mark
 * places with [target], then call [moveTo]. TalkBack follows input focus, so a target can take input focus, but only while
 * touch exploration is on: otherwise nothing changes, for touch or for a keyboard.
 */
@Stable
class TalkBackFocus internal constructor(private val scope: CoroutineScope) {
    internal var on by mutableStateOf(false)
    private val targets = HashMap<String, FocusRequester>()

    /** Put it before the element's own click and semantics modifiers. */
    fun target(key: String): Modifier =
        if (on) Modifier.focusRequester(targets.getOrPut(key) { FocusRequester() }).focusable() else Modifier

    /** [afterMillis]: the default leaves time for the new content to show, or for a closing sheet to give the window back. */
    fun moveTo(key: String, afterMillis: Long = 300) {
        if (!on) return
        scope.launch {
            delay(afterMillis)
            // Not on screen (any more): leave the focus where TalkBack put it.
            runCatching { targets[key]?.requestFocus() }
        }
    }
}

@Composable
fun rememberTalkBackFocus(): TalkBackFocus {
    val scope = rememberCoroutineScope()
    val focus = remember { TalkBackFocus(scope) }
    if (LocalInspectionMode.current || LocalStaticVisuals.current) return focus
    val context = LocalContext.current
    DisposableEffect(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { focus.on = it }
        focus.on = manager?.isTouchExplorationEnabled == true
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return focus
}
