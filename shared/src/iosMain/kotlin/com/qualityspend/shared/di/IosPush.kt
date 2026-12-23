package com.qualityspend.shared.di

import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.prefs.PushTokenRegistration
import com.qualityspend.shared.prefs.PushTokenStore
import com.qualityspend.shared.repo.MuteRunner
import com.qualityspend.shared.repo.PushTokenRegistrar
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import platform.Foundation.NSUserDefaults
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * iOS's [PushTokenStore] (delivery.md §5): `UserDefaults`, under the same keys as Android's DataStore. [deviceIdNow] is
 * the recipient guard's synchronous read (the notification delegate runs before any coroutine could).
 */
class UserDefaultsPushTokenStore(private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults) : PushTokenStore {
    override suspend fun registration(): PushTokenRegistration? {
        val token = defaults.stringForKey(PushTokenStore.TOKEN_KEY) ?: return null
        val device = defaults.stringForKey(PushTokenStore.DEVICE_KEY) ?: return null
        val at = defaults.doubleForKey(PushTokenStore.AT_KEY).toLong()
        return PushTokenRegistration(token, Instant.fromEpochMilliseconds(at), device)
    }

    override suspend fun setRegistration(registration: PushTokenRegistration) {
        defaults.setObject(registration.token, PushTokenStore.TOKEN_KEY)
        defaults.setDouble(registration.registeredAt.toEpochMilliseconds().toDouble(), PushTokenStore.AT_KEY)
        defaults.setObject(registration.deviceId, PushTokenStore.DEVICE_KEY)
    }

    override suspend fun clearRegistration() {
        defaults.removeObjectForKey(PushTokenStore.DEVICE_KEY)
        defaults.removeObjectForKey(PushTokenStore.TOKEN_KEY)
        defaults.removeObjectForKey(PushTokenStore.AT_KEY)
    }

    /** The registered device row (a push's `to`), or null when signed out or not registered. */
    fun deviceIdNow(): String? =
        if (defaults.stringForKey(PushTokenStore.TOKEN_KEY) != null) defaults.stringForKey(PushTokenStore.DEVICE_KEY) else null
}

/**
 * The push pieces Swift needs (design/push-notifications/delivery.md §6.2), resolved from Koin after
 * [startQualitySpend] (not available on the fake graph): the shared register-on-start rule, the recipient guard's
 * device id, and the mute / undo work behind a notification's actions.
 */
class IosPush : KoinComponent {
    val registrar: PushTokenRegistrar by inject()
    private val store: UserDefaultsPushTokenStore by inject()
    private val api: QualitySpendApi by inject()

    fun registeredDeviceId(): String? = store.deviceIdNow()

    /** `PUT`/`DELETE /v1/notifications/mutes/{categoryId}/{month}` per category; "signed in" = a stored registration. */
    fun muteRunner(): MuteRunner = MuteRunner(
        setMuted = { id, month, muted -> api.setCategoryMuted(id, month, muted) },
        signedIn = { store.registration() != null },
        now = { Clock.System.now().toEpochMilliseconds() },
    )
}
