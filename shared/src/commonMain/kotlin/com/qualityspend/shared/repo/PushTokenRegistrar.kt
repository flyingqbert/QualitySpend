package com.qualityspend.shared.repo

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.prefs.PushTokenRegistration
import com.qualityspend.shared.prefs.PushTokenStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** What a [PushTokenRegistrar] call did. */
sealed interface PushTokenSyncResult {
    /** The stored registration already matches (same token, same device row, under [PushTokenRegistrar.MAX_AGE] old). */
    data object UpToDate : PushTokenSyncResult
    /** The server accepted the token and it was stored. */
    data object Registered : PushTokenSyncResult
    /** Nothing to do: no registration stored (signed out, or never registered; the next sign-in or start registers). */
    data object NotRegistered : PushTokenSyncResult
    /** Signed out while the call was in flight: the answer is dropped, nothing stored. */
    data object Superseded : PushTokenSyncResult
    /** The call failed; nothing stored, so the next app start tries again. */
    data class Failed(val error: AppError) : PushTokenSyncResult
}

/**
 * This install's push token on the server (delivery.md §4, §6): the register-on-start rule both apps follow. The
 * platform only supplies the token (Firebase `getToken()` / `onNewToken`) and calls these at the right moments:
 * - [sync] after sign-in and on every app start while signed in, with the token and `Me.deviceId`;
 * - [tokenRefreshed] from the platform's new-token callback (registers only if this install is registered);
 * - [unregister] when signing this device out while still online (best effort; the server clears it on revoke anyway);
 * - [signedOut] first thing at every local sign-out (clears the store, so a late answer can't write it back).
 * Registration happens whatever the notification permission is, so granting it later works at once.
 */
interface PushTokenRegistrar {
    suspend fun sync(token: String, deviceId: String): PushTokenSyncResult
    suspend fun tokenRefreshed(token: String): PushTokenSyncResult
    suspend fun unregister(): ApiResult<Unit>?
    suspend fun signedOut()

    companion object {
        /** Re-register at least this often, so a server that lost the token (restore, manual clear) gets it back. */
        val MAX_AGE: Duration = 7.days

        /** True when [token] for [deviceId] should be sent: nothing stored, the token or device row changed, or stale. */
        fun needsRegistration(stored: PushTokenRegistration?, token: String, deviceId: String, now: Instant): Boolean =
            stored == null || stored.token != token || stored.deviceId != deviceId || now - stored.registeredAt >= MAX_AGE
    }
}

class PushTokenRegistrarImpl(
    private val api: QualitySpendApi,
    private val store: PushTokenStore,
    private val clock: AppClock,
) : PushTokenRegistrar {
    // One registration at a time (app start and onNewToken can race). [generation] moves at every sign-out; it and the
    // store write are guarded by [storeLock] (not [mutex], so sign-out never waits for a registration in flight).
    private val mutex = Mutex()
    private val storeLock = Mutex()
    private var generation = 0

    override suspend fun sync(token: String, deviceId: String): PushTokenSyncResult = mutex.withLock {
        if (!PushTokenRegistrar.needsRegistration(store.registration(), token, deviceId, clock.now())) {
            PushTokenSyncResult.UpToDate
        } else {
            register(token, deviceId)
        }
    }

    override suspend fun tokenRefreshed(token: String): PushTokenSyncResult = mutex.withLock {
        val stored = store.registration() ?: return@withLock PushTokenSyncResult.NotRegistered
        if (stored.token == token) PushTokenSyncResult.UpToDate else register(token, stored.deviceId)
    }

    override suspend fun unregister(): ApiResult<Unit>? =
        if (store.registration() == null) null else api.clearPushToken()

    override suspend fun signedOut() = storeLock.withLock {
        generation++
        store.clearRegistration()
    }

    private suspend fun register(token: String, deviceId: String): PushTokenSyncResult {
        val started = storeLock.withLock { generation }
        return when (val r = api.registerPushToken(token)) {
            is ApiResult.Err -> PushTokenSyncResult.Failed(r.error)
            is ApiResult.Ok -> storeLock.withLock {
                if (generation != started) {
                    PushTokenSyncResult.Superseded
                } else {
                    store.setRegistration(PushTokenRegistration(token, clock.now(), deviceId))
                    PushTokenSyncResult.Registered
                }
            }
        }
    }
}
