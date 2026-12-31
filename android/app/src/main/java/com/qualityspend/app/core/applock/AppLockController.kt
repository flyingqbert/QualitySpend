package com.qualityspend.app.core.applock

import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockMethod
import com.qualityspend.shared.display.AppLockStep
import com.qualityspend.shared.display.AppLockView
import com.qualityspend.shared.prefs.AppLockStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What [AppLockController] drives: the Activity's windows and the system prompt. Both are called synchronously. */
interface AppLockHost {
    fun render(lock: AppLock)
    fun showPrompt(askId: Int, ask: AppLockAsk)
}

/**
 * App lock's one instance for the process (design/app-lock/mobile.md §3, §6.2): keeps the shared [AppLock], feeds it the
 * events in CONTRACT.md's order, and carries out what each one asks for. Main thread only.
 *
 * [signedIn]: null while the session is still being restored. [now]: a clock that counts during sleep and ignores date
 * changes (`SystemClock.elapsedRealtime()`). [hasScreenLock]: the phone has a PIN, pattern or password.
 */
class AppLockController(
    private val store: AppLockStore,
    signedIn: Flow<Boolean?>,
    private val scope: CoroutineScope,
    private val hasScreenLock: () -> Boolean,
    private val now: () -> Long,
) {
    private val _state = MutableStateFlow(AppLock.Start)
    val state: StateFlow<AppLock> = _state.asStateFlow()

    /** Notification taps, join links and Link tokens wait for this. */
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open.asStateFlow()

    /**
     * For an effect that opens what arrived: what arrived stays pending meanwhile, so Getting started still sees it. Reads
     * the lock itself, not a copy collected with the lifecycle, which can still say open just after coming back locked.
     */
    suspend fun awaitOpen() { open.first { it } }

    /** The snackbar for a switch that didn't work, or for App lock turned off at sign-in. */
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    /** "Set a screen lock first": the switch was tapped on a phone without one. */
    private val _needsScreenLock = MutableStateFlow(false)
    val needsScreenLock: StateFlow<Boolean> = _needsScreenLock.asStateFlow()

    /** The credential screen's ask. Here, not in the Activity: Android may destroy that while the screen is up. */
    val credentialAsk = CredentialAsk()

    private var host: AppLockHost? = null
    private var lateAnswer: Job? = null

    init {
        scope.launch { store.appLock.filterNotNull().distinctUntilChanged().collect { take(_state.value.loaded(it)) } }
        scope.launch {
            signedIn.filterNotNull().distinctUntilChanged().collect { take(_state.value.auth(it, hasScreenLock(), AppLockMethod.Android)) }
        }
    }

    fun attach(host: AppLockHost) {
        this.host = host
        host.render(_state.value)
    }

    /** Ignored if a newer Activity has attached since. */
    fun detach(host: AppLockHost) {
        if (this.host === host) this.host = null
    }

    fun left() {
        lateAnswer?.cancel()
        set(_state.value.left(now()))
    }

    fun returned() = set(_state.value.returned(now()))

    fun active() {
        set(_state.value.active())
        val stale = _state.value.staleAskId ?: return
        lateAnswer?.cancel()
        lateAnswer = scope.launch {
            delay(AppLock.LATE_ANSWER_MILLIS)
            set(_state.value.noAnswer(stale))
        }
    }

    fun inactive() {
        lateAnswer?.cancel()
        set(_state.value.inactive())
    }

    fun closed() {
        credentialAsk.askId = null
        set(_state.value.closed())
    }

    /** The lock screen's button. */
    fun unlock() = ask(AppLockAsk.Unlock)

    /** The Accounts switch: it moves only once the prompt is verified. */
    fun setOn(on: Boolean) = ask(if (on) AppLockAsk.TurnOn else AppLockAsk.TurnOff)

    fun answered(askId: Int, answer: AppLockAnswer) = take(_state.value.answered(askId, answer))

    fun messageShown() { _message.value = null }
    fun needsScreenLockDismissed() { _needsScreenLock.value = false }

    private fun ask(ask: AppLockAsk) {
        val next = _state.value.ask(ask)
        set(next)
        if (hasScreenLock()) host?.showPrompt(next.askId, ask) else answered(next.askId, AppLockAnswer.NoScreenLock)
    }

    private fun take(step: AppLockStep) {
        step.save?.let { on -> scope.launch { store.setAppLock(on) } }
        step.snackbar?.let { _message.value = UiMessage.error(it) }
        if (step.needsScreenLock) _needsScreenLock.value = true
        set(step.next)
    }

    private fun set(next: AppLock) {
        _state.value = next
        _open.value = next.view == AppLockView.Open
        host?.render(next)
        if (next.shouldAsk) ask(AppLockAsk.Unlock)
    }
}
