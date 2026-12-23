package com.qualityspend.cloud

import com.qualityspend.service.notify.PushDevice
import com.qualityspend.service.notify.PushMessage
import com.qualityspend.service.notify.PushSender
import com.qualityspend.service.notify.SendOutcome
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [PushSender] over FCM HTTP v1 (design/push-notifications/delivery.md §2.2, §2.3, §3.3): one `messages:send` per device,
 * no Firebase Admin SDK. Android gets a data-only message (the app draws it); iOS gets an APNs alert through FCM's bridge.
 * Every answer becomes a [SendOutcome]; nothing is thrown, and a token is never logged (only [PushDevice.tokenPrefix]).
 *
 * [accessToken] is the service account's (`MetadataAccessTokens`) on Cloud Run, or Matt's `gcloud` login locally
 * ([GcloudAccessTokens]); with the latter, [quotaProject] sends `x-goog-user-project` so the call is billed to (and
 * enabled on) our project rather than gcloud's own OAuth client project.
 */
class FcmPushSender(
    private val http: HttpClient,
    private val projectId: String,
    private val accessToken: suspend () -> String,
    private val quotaProject: String? = null,
    /** Below the dispatcher's 5 s per call, so a slow FCM answers `timeout` here rather than there. */
    private val callTimeout: Duration = 4.seconds,
    private val clock: Clock = Clock.systemUTC(),
) : PushSender {
    private val log = LoggerFactory.getLogger(FcmPushSender::class.java)

    private class Answer(val status: Int, val body: String, val retryAfter: String?)

    override suspend fun send(device: PushDevice, message: PushMessage): SendOutcome {
        val token = try {
            accessToken()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("FCM: no access token ({}): {}", e.javaClass.simpleName, e.message?.take(200))
            return SendOutcome.Transient("auth")
        }
        val body = request(device, message).toString()
        val answer = try {
            withTimeoutOrNull(callTimeout) {
                val r = http.post("$API/projects/$projectId/messages:send") {
                    bearerAuth(token)
                    quotaProject?.let { header("x-goog-user-project", it) }
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                Answer(r.status.value, r.bodyAsText(), r.headers[HttpHeaders.RetryAfter])
            } ?: return SendOutcome.Transient("timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("FCM: network error for device {} ({}): {}", device.id, e.javaClass.simpleName, e.message?.take(200))
            return SendOutcome.Transient("network")
        }
        return outcome(device, answer)
    }

    /** delivery.md §3.3's table. */
    private fun outcome(device: PushDevice, a: Answer): SendOutcome {
        if (a.status in 200..299) return SendOutcome.Accepted
        val error = runCatching { json.parseToJsonElement(a.body).jsonObject["error"]?.jsonObject }.getOrNull()
        val status = error?.get("status")?.jsonPrimitive?.contentOrNull
        val details = error?.get("details") as? JsonArray ?: JsonArray(emptyList())
        val fcmCode = details.firstNotNullOfOrNull { d ->
            d.jsonObject["errorCode"]?.jsonPrimitive?.contentOrNull?.takeIf { d.jsonObject.type().endsWith("FcmError") }
        }
        val fields = details.filter { it.jsonObject.type().endsWith("BadRequest") }.flatMap { d ->
            (d.jsonObject["fieldViolations"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject["field"]?.jsonPrimitive?.contentOrNull }
        }
        // FCM's messages name the field, never echo its value (so no token or notification text lands in a log).
        val detail = (listOfNotNull(fcmCode ?: status, error?.get("message")?.jsonPrimitive?.contentOrNull) + fields)
            .joinToString(": ").take(300)
        val code = fcmCode ?: status ?: "http_${a.status}"
        return when {
            code == "UNREGISTERED" || code == "SENDER_ID_MISMATCH" -> SendOutcome.TokenDead
            code == "INVALID_ARGUMENT" || a.status == 400 ->
                if (fields.any { it == "message.token" }) SendOutcome.TokenDead else SendOutcome.BadPayload(detail)
            code == "THIRD_PARTY_AUTH_ERROR" -> {
                log.error("FCM: the APNs key is missing or revoked in the Firebase console (device {}): {}", device.id, detail)
                SendOutcome.Transient(code)
            }
            a.status == 401 || a.status == 403 -> {
                log.error("FCM refused our credential ({}): {}", a.status, detail)
                SendOutcome.Transient(code)
            }
            a.status == 404 -> {
                // NOT_FOUND without UNREGISTERED is our URL or project, not the token: never clear tokens on it.
                log.error("FCM answered 404 without UNREGISTERED (project {}?): {}", projectId, detail)
                SendOutcome.Transient(code)
            }
            else -> SendOutcome.Transient(code, retryAfter(a.retryAfter)) // 429 QUOTA_EXCEEDED, 500 INTERNAL, 503 UNAVAILABLE…
        }
    }

    private fun JsonObject.type() = this["@type"]?.jsonPrimitive?.contentOrNull.orEmpty()

    /** `Retry-After`: seconds or an HTTP date. */
    private fun retryAfter(raw: String?): Duration? {
        val v = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        v.toLongOrNull()?.let { return it.coerceAtLeast(0).seconds }
        val at = runCatching { ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull() ?: return null
        return (at.epochSecond - clock.instant().epochSecond).coerceAtLeast(0).seconds
    }

    /** The `messages:send` body for [device]'s platform (delivery.md §2.3, §2.4). */
    internal fun request(device: PushDevice, message: PushMessage): JsonObject {
        val p = message.payload
        val ttlSeconds = message.ttl.inWholeSeconds.coerceAtLeast(0)
        return buildJsonObject {
            putJsonObject("message") {
                put("token", device.token)
                if (device.platform == "ios") {
                    putJsonObject("data") { p.routing().forEach { (k, v) -> put(k, v) } }
                    putJsonObject("apns") {
                        putJsonObject("headers") {
                            put("apns-push-type", "alert")
                            put("apns-priority", if (message.highPriority) "10" else "5")
                            put("apns-expiration", (p.sentAt / 1000 + ttlSeconds).toString())
                            put("apns-collapse-id", p.nid)
                        }
                        putJsonObject("payload") {
                            putJsonObject("aps") {
                                putJsonObject("alert") {
                                    put("title", p.title)
                                    put("body", p.body)
                                }
                                put("category", p.type.iosCategory)
                                put("thread-id", p.type.threadId)
                                put("interruption-level", if (p.type.passive) "passive" else "active")
                                if (!p.type.passive) put("sound", "default")
                            }
                        }
                    }
                } else {
                    // Data-only: no `notification` block, so the app's onMessageReceived always runs and draws it.
                    putJsonObject("data") { p.build().forEach { (k, v) -> put(k, v) } }
                    putJsonObject("android") {
                        put("priority", if (message.highPriority) "HIGH" else "NORMAL")
                        put("ttl", "${ttlSeconds}s")
                        put("collapse_key", p.nid)
                    }
                }
            }
        }
    }

    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())

    companion object {
        private const val API = "https://fcm.googleapis.com/v1"
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    }
}
