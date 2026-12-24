package com.qualityspend.app.core.welcome

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Replays Getting started (Accounts › Getting started, Developer options › Show Getting started) in the one sheet the
 * signed-in shell hosts (`WelcomeHost` in AppRoot), over whatever screen asked. A replay never marks it seen.
 */
class WelcomeRequests {
    private val _replays = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val replays: SharedFlow<Unit> = _replays.asSharedFlow()

    fun replay() {
        _replays.tryEmit(Unit)
    }
}
