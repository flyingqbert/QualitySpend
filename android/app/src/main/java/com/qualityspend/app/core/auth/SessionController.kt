package com.qualityspend.app.core.auth

import com.qualityspend.shared.repo.SessionEvent
import com.qualityspend.shared.repo.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** What screens need to sign this device out (lets ViewModel tests use a fake). */
fun interface SignOutThisDevice {
    suspend fun signOutThisDevice()
}

/**
 * Ties local credentials ([AuthManager]) to the server session ([SessionRepository]):
 * - when any API call says this device is no longer signed in (401 after refresh, or
 *   `device_signed_out` because it was signed out from another device), drop credentials and
 *   caches and return to Sign in with the reason;
 * - right after sign-in, register this device (`GET /v1/me`);
 * - "Sign out of this device": revoke this device's session on the server, then sign out locally.
 *
 * Kept separate from AuthManager because SessionRepository itself depends on AuthProvider.
 */
class SessionController(
    private val auth: AuthManager,
    private val session: SessionRepository,
    private val scope: CoroutineScope,
) : SignOutThisDevice {
    fun start() {
        session.events
            .filterIsInstance<SessionEvent.SignedOut>()
            .onEach { signOutLocally(it.reason.message) }
            .launchIn(scope)
    }

    /** Registers this device with the backend; call once after a successful sign-in. */
    fun onSignedIn() {
        scope.launch { session.refreshMe() }
    }

    override suspend fun signOutThisDevice() {
        val deviceId = session.me.value.value?.deviceId
        if (deviceId != null) session.signOutDevice(deviceId) // best effort: offline still signs out locally
        signOutLocally(null)
    }

    private suspend fun signOutLocally(message: String?) {
        session.clear()
        auth.signOutLocally(message)
    }
}
