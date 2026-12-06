package com.qualityspend.app.feature.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.HiddenAmounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Hide balances: one peek group's model. The mapper builds [value] with [AmountVisibility.Hidden] unless this group is
 * peeking, so a masked group never holds its real text. [hidden] picks the Eye (masked) vs EyeOff (peeked);
 * [peekable] is false when Hide balances is off (no Eye at all).
 */
@Immutable
data class Hideable<out T>(val value: T, val hidden: Boolean, val peekable: Boolean = hidden) {
    companion object {
        /** Maps one group: [map] runs once, with the mask unless the pref is known off or [peeking] (shared rules). */
        inline fun <T> of(hideBalances: Boolean?, peeking: Boolean, map: (AmountVisibility) -> T): Hideable<T> {
            val v = HiddenAmounts.visibility(hideBalances, peeking)
            return Hideable(map(v), hidden = v.isHidden, peekable = hideBalances != false)
        }
    }
}

/**
 * Hide balances peek state for one screen's ViewModel ([HiddenAmounts] has the rules): one group of type [G] at a time,
 * tapping the peeking group's Eye masks it at once, a peek ends after the duration the screen sends, and everything
 * masks again on [maskAll] (the screen's ON_STOP) and whenever the pref changes. Never saved (no SavedStateHandle).
 * The timeout is a `delay` in [scope] (the VM's `viewModelScope`), so tests advance virtual time.
 */
class AmountPeekController<G : Any>(private val scope: CoroutineScope, hideBalances: Flow<Boolean?>) {
    private val _peeking = MutableStateFlow<G?>(null)
    private var timer: Job? = null

    /** The pref: null until read (masked), then on/off. Any change clears a peek. */
    val hideBalances: StateFlow<Boolean?> = hideBalances
        .distinctUntilChanged()
        .onEach { maskAll() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The group showing its real amounts, or null. */
    val peeking: StateFlow<G?> = _peeking.asStateFlow()

    /** Whether a peek's timeout is still pending (tests). */
    val timerRunning: Boolean get() = timer?.isActive == true

    /** The Eye on [group]: show it for [millis] (replacing any other peek), or mask it if it's the one showing. */
    fun toggle(group: G, millis: Long) {
        if (hideBalances.value != true) return
        timer?.cancel()
        timer = null
        val next = HiddenAmounts.togglePeek(_peeking.value, group)
        _peeking.value = next
        if (next != null) {
            timer = scope.launch {
                delay(millis)
                _peeking.compareAndSet(next, null)
            }
        }
    }

    /** Masks everything now (screen stopped, pref changed). */
    fun maskAll() {
        timer?.cancel()
        timer = null
        _peeking.value = null
    }
}

/**
 * How long a peek shows: [HiddenAmounts.PEEK_MILLIS], stretched by Android's "Time to take action" accessibility setting.
 */
@Composable
fun rememberPeekMillis(): Long {
    val a11y = LocalAccessibilityManager.current
    return a11y?.calculateRecommendedTimeoutMillis(HiddenAmounts.PEEK_MILLIS, containsIcons = true, containsText = true)
        ?: HiddenAmounts.PEEK_MILLIS
}

/**
 * For a screen with peek groups: sends [onMaskAll] when its lifecycle owner (the nav back stack entry) stops: app to the
 * background, rotation, or navigating forward. Returns the peek duration ([rememberPeekMillis]).
 */
@Composable
fun rememberAmountPeek(onMaskAll: () -> Unit): Long {
    val owner = LocalLifecycleOwner.current
    val mask by rememberUpdatedState(onMaskAll)
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) mask() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return rememberPeekMillis()
}
