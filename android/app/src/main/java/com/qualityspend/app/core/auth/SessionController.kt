package com.qualityspend.app.core.auth

import com.qualityspend.app.core.push.PushTokenSync
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.SessionEvent
import com.qualityspend.shared.repo.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** What screens need to sign this device out (lets ViewModel tests use a fake). */
fun interface SignOutThisDevice {
    suspend fun signOutThisDevice()
}

/** Delete account (lets ViewModel tests use a fake). On success this device is signed out. */
fun interface DeleteAccount {
    suspend fun deleteAccount(): ApiResult<Unit>
}

/**
 * Ties local credentials ([AuthManager]) to the server session ([SessionRepository]):
 * - when any API call says this device is no longer signed in (401 after refresh, or
 *   `device_signed_out` because it was signed out from another device), drop credentials and
 *   caches and return to Sign in with the reason;
 * - right after sign-in (and on every start while signed in), register this device (`GET /v1/me`), then its push
 *   token ([PushTokenSync]);
 * - "Sign out of this device": clear the push token and revoke this device's session on the server, then sign out locally.
 * - every local sign-out clears the push token store first ([PushTokenSync.signedOut]).
 * - "Delete account": delete everything on the server, then the Firebase user, then sign out locally.
 *
 * Kept separate from AuthManager because SessionRepository itself depends on AuthProvider.
 */
class SessionController(
    private val auth: AuthManager,
    private val session: SessionRepository,
    private val scope: CoroutineScope,
    private val pushTokens: PushTokenSync,
) : SignOutThisDevice, DeleteAccount {
    fun start() {
        session.events
            .filterIsInstance<SessionEvent.SignedOut>()
            // Requests still in flight when this device signs out fail with 401; once signed out, the
            // first reason ("Your account was deleted") stays on the sign-in screen.
            .filter { auth.state.value !is AuthState.SignedOut }
            .onEach { signOutLocally(it.reason.message) }
            .launchIn(scope)
    }

    /** Registers this device with the backend; call once after a successful sign-in. */
    fun onSignedIn() {
        scope.launch {
            val me = session.refreshMe()
            if (me is ApiResult.Ok) pushTokens.signedIn(me.value.deviceId)
        }
    }

    override suspend fun signOutThisDevice() {
        val deviceId = session.me.value.value?.deviceId
        pushTokens.unregister() // best effort and bounded; revoking the device clears the token on the server too
        if (deviceId != null) session.signOutDevice(deviceId) // best effort: offline still signs out locally
        signOutLocally(null)
    }

    override suspend fun deleteAccount(): ApiResult<Unit> {
        val r = session.deleteAccount()
        if (r is ApiResult.Ok) {
            auth.deleteFirebaseUser()
            signOutLocally(AppError.AccountDeleted.message)
        }
        return r
    }

    private suspend fun signOutLocally(message: String?) {
        pushTokens.signedOut() // first: nothing arriving from here on may pass N3's recipient guard
        session.clear()
        auth.signOutLocally(message)
    }
}
