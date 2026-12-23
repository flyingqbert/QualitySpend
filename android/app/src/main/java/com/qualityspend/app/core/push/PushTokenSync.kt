package com.qualityspend.app.core.push

import android.util.Log
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.PushTokenRegistrar
import com.qualityspend.shared.repo.PushTokenSyncResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android's side of the register-on-start rule (delivery.md §6.1; the rule itself is shared [PushTokenRegistrar]).
 * Display is [QsMessagingService] (N3). With no [source] (no `google-services.json`) every call is a no-op
 * apart from clearing the store at sign-out.
 * - [signedIn]: `SessionController.onSignedIn` (after sign-in and on every start while signed in), with `Me.deviceId`.
 * - [onNewToken]: `QsMessagingService.onNewToken`; registers only if this install is already registered.
 * - [unregister]: "Sign out of this device" while still online (`DELETE /v1/devices/push-token`, bounded wait).
 * - [signedOut]: first thing at every local sign-out: clears the store, then deletes the token at FCM.
 * A failed registration stores nothing, so the next app start tries again (WorkManager retries arrive with N3).
 */
class PushTokenSync(
    private val registrar: PushTokenRegistrar,
    private val source: PushTokenSource?,
    private val scope: CoroutineScope,
    private val logLine: (String) -> Unit = { Log.i(TAG, it) },
    /** After the store is cleared at sign-out: remove the shown notifications and pending mutes (N3, [PushNotifier.clearAll]). */
    private val clearNotifications: () -> Unit = {},
) {
    suspend fun signedIn(deviceId: String): PushTokenSyncResult? {
        val token = source?.token() ?: return null
        return registrar.sync(token, deviceId).also(::log)
    }

    fun onNewToken(token: String) {
        if (source == null) return
        scope.launch { log(registrar.tokenRefreshed(token)) }
    }

    suspend fun unregister(): ApiResult<Unit>? = withTimeoutOrNull(UNREGISTER_WAIT_MS) { registrar.unregister() }

    suspend fun signedOut() = withContext(NonCancellable) {
        registrar.signedOut()
        clearNotifications()
        // Not awaited: offline it would stall sign-out. A failure leaves the token alive at FCM; the server already
        // dropped it (revoke / the next person's registration), and N3's WorkManager job retries it.
        source?.let { s -> scope.launch { s.deleteToken() } }
    }

    private fun log(r: PushTokenSyncResult) {
        // Never the token itself.
        logLine(if (r is PushTokenSyncResult.Failed) "Push token not registered: ${r.error}" else "Push token: $r")
    }

    companion object {
        private const val TAG = "PushTokenSync"
        const val UNREGISTER_WAIT_MS = 3_000L
    }
}
