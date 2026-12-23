package com.qualityspend.service.notify

import com.qualityspend.db.Tx
import com.qualityspend.db.uuid
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.shared.model.PushPayload
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.util.UUID
import kotlin.time.Duration

/** A device that can receive a push: its row id (the payload's `to`), platform and FCM token. */
data class PushDevice(val id: UUID, val platform: String, val token: String) {
    /** For logs: never the token itself (delivery.md §4.1). */
    val tokenPrefix: String get() = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(8)
}

/**
 * One notification for one device (delivery.md §2.3, §2.4). [payload] is the data map (Android draws it; iOS shows
 * its title and body as an alert); the rest is FCM / APNs metadata the sender maps onto its own request.
 */
data class PushMessage(
    val payload: PushPayload,
    /** FCM `android.priority` HIGH (and `apns-priority` 10), else NORMAL (5). */
    val highPriority: Boolean,
    /** FCM `ttl` / `apns-expiration`. */
    val ttl: Duration,
)

/** What one send did (delivery.md §3.3's table). */
sealed interface SendOutcome {
    /** FCM accepted it. */
    data object Accepted : SendOutcome

    /** The token is dead (`UNREGISTERED`, a token `INVALID_ARGUMENT`, `SENDER_ID_MISMATCH`): clear it, not a failure. */
    data object TokenDead : SendOutcome

    /** FCM rejected our payload: a bug in the builder. Never retried. */
    data class BadPayload(val detail: String) : SendOutcome

    /** Worth retrying (`QUOTA_EXCEEDED`, `UNAVAILABLE`, `INTERNAL`, a timeout, the network, an auth error). */
    data class Transient(val code: String, val retryAfter: Duration? = null) : SendOutcome
}

/**
 * Sends one message to one device. `LogPushSender` locally (the default, `PUSH_SENDER=log`), `RecordingPushSender`
 * in tests, `FcmPushSender` (`PUSH_SENDER=fcm`) for real. Implementations never throw for a send that failed: they return an outcome.
 */
interface PushSender {
    suspend fun send(device: PushDevice, message: PushMessage): SendOutcome
}

/**
 * `PUSH_SENDER=log`: writes one INFO line per device (type, notification id, device id, title) and accepts, so the whole
 * pipeline runs locally against Sandbox data. Never logs a token.
 */
class LogPushSender : PushSender {
    private val log = LoggerFactory.getLogger(LogPushSender::class.java)

    override suspend fun send(device: PushDevice, message: PushMessage): SendOutcome {
        val p = message.payload
        // Type and ids only: titles carry categories and amounts, and in a Cloud dark launch these lines land in Cloud Logging.
        log.info("Push (log only) {} nid={} device={} ({})", p.type.wire, p.nid, device.id, device.platform)
        return SendOutcome.Accepted
    }
}

/**
 * The person's devices that get pushes (delivery.md §3.3, one place): signed in, with a token, active within
 * [DevicePolicy.IDLE_DAYS], on a phone platform.
 */
internal fun Tx.pushDevices(personId: UUID): List<PushDevice> = query(
    """SELECT id, platform, push_token FROM devices
       WHERE user_id = ? AND revoked_at IS NULL AND push_token IS NOT NULL
         AND last_active_at > now() - make_interval(days => ?) AND platform IN ('android', 'ios')
       ORDER BY created_at, id""",
    personId, DevicePolicy.IDLE_DAYS,
) { PushDevice(it.uuid("id"), it.getString("platform"), it.getString("push_token")) }
