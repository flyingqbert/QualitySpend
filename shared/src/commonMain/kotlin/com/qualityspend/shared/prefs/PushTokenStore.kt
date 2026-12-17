package com.qualityspend.shared.prefs

import kotlin.time.Instant

/**
 * The push token this install last registered with `POST /v1/devices/push-token`: [token] (the FCM registration
 * token), when ([registeredAt]) and for which server device row ([deviceId], `Me.deviceId`; also the push payload's
 * `to`, so N3's recipient guard compares against it without the network).
 */
data class PushTokenRegistration(val token: String, val registeredAt: Instant, val deviceId: String)

/**
 * Per device (delivery.md §5): what [com.qualityspend.shared.repo.PushTokenRegistrar] last registered. Nothing stored =
 * not registered (signed out, or not yet). Written only after the server accepted the token; cleared at sign-out
 * **before** anything else, so nothing arriving afterwards passes the recipient guard. Excluded from backup (a restored
 * copy would name another install's token and device row). Android: `AppPreferences` (DataStore, keys
 * [TOKEN_KEY] / [AT_KEY] (epoch ms) / [DEVICE_KEY]); iOS later: `UserDefaults`, same keys. [MemoryPushTokenStore] for
 * tests and previews.
 */
interface PushTokenStore {
    suspend fun registration(): PushTokenRegistration?
    suspend fun setRegistration(registration: PushTokenRegistration)
    suspend fun clearRegistration()

    companion object {
        const val TOKEN_KEY = "push_registered_token"
        const val AT_KEY = "push_registered_at"
        const val DEVICE_KEY = "push_registered_device_id"
    }
}

/** In-memory [PushTokenStore] (tests, previews). */
class MemoryPushTokenStore(var value: PushTokenRegistration? = null) : PushTokenStore {
    override suspend fun registration(): PushTokenRegistration? = value
    override suspend fun setRegistration(registration: PushTokenRegistration) { value = registration }
    override suspend fun clearRegistration() { value = null }
}
