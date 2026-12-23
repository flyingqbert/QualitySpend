package com.qualityspend

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.qualityspend.cloud.FcmPushSender
import com.qualityspend.cloud.GcloudAccessTokens
import com.qualityspend.service.notify.PushDevice
import com.qualityspend.service.notify.PushMessage
import com.qualityspend.service.notify.SendOutcome
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.support.TestClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.time.Duration as JavaDuration
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** delivery.md §9 "Backend, sender": FCM HTTP v1 request shape per platform, the §3.3 error table, and token caching. */
class FcmPushSenderTest {
    private val android = PushDevice(UUID.randomUUID(), "android", "android-secret-token")
    private val ios = PushDevice(UUID.randomUUID(), "ios", "ios-secret-token")
    private val nid = UUID.randomUUID().toString()
    private val sentAt = 1_766_000_000_000L

    private fun message(type: PushType = PushType.OverBudget, high: Boolean = true, to: PushDevice = android) = PushMessage(
        PushPayload(
            type = type, nid = nid, to = to.id.toString(), channel = if (type.passive) "review" else "over_budget",
            title = "Groceries is over by $42.18", body = "$642.18 of $600.00 in December", publicTitle = "Over budget",
            action = "Mute Groceries for this month", actionKind = PushActionKind.Mute, categoryId = "c1",
            categoryName = "Groceries", month = "2026-12", sentAt = sentAt,
        ),
        highPriority = high, ttl = 2.hours,
    )

    private class Seen(val url: String, val auth: String?, val quota: String?, val body: JsonObject)

    private fun sender(
        seen: MutableList<Seen> = mutableListOf(),
        quotaProject: String? = null,
        token: suspend () -> String = { "access-1" },
        respond: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { ok() },
    ) = FcmPushSender(
        HttpClient(MockEngine { req ->
            seen += Seen(
                req.url.toString(), req.headers[HttpHeaders.Authorization], req.headers["x-goog-user-project"],
                Json.parseToJsonElement((req.body as TextContent).text).jsonObject,
            )
            respond(req)
        }),
        projectId = "qualityspend", accessToken = token, quotaProject = quotaProject, callTimeout = 300.milliseconds,
    )

    private fun JsonObject.obj(vararg path: String): JsonObject = path.fold(this) { o, k -> o[k]!!.jsonObject }
    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.content

    @Test fun `android gets a data-only message with priority, ttl and the nid as collapse key`() = runBlocking {
        val seen = mutableListOf<Seen>()
        assertEquals(SendOutcome.Accepted, sender(seen).send(android, message()))
        val s = seen.single()
        assertEquals("https://fcm.googleapis.com/v1/projects/qualityspend/messages:send", s.url)
        assertEquals("Bearer access-1", s.auth)
        assertNull(s.quota)
        val m = s.body.obj("message")
        assertEquals(setOf("token", "data", "android"), m.keys) // no `notification` block: the app draws it
        assertEquals(android.token, m.str("token"))
        assertEquals(message().payload.build(), m.obj("data").mapValues { it.value.jsonPrimitive.content })
        val a = m.obj("android")
        assertEquals("HIGH", a.str("priority"))
        assertEquals("7200s", a.str("ttl"))
        assertEquals(nid, a.str("collapse_key"))
        assertEquals(PushPayload.parse(m.obj("data").mapValues { it.value.jsonPrimitive.content }), message().payload)

        sender(seen).send(android, message(PushType.ReviewDigest, high = false))
        assertEquals("NORMAL", seen.last().body.obj("message", "android").str("priority"))
    }

    @Test fun `ios gets an alert with category, thread, level and collapse id, and only routing keys beside aps`() = runBlocking {
        val seen = mutableListOf<Seen>()
        assertEquals(SendOutcome.Accepted, sender(seen).send(ios, message(to = ios)))
        val m = seen.single().body.obj("message")
        assertEquals(setOf("token", "data", "apns"), m.keys)
        val headers = m.obj("apns", "headers")
        assertEquals("alert", headers.str("apns-push-type"))
        assertEquals("10", headers.str("apns-priority"))
        assertEquals((sentAt / 1000 + 7200).toString(), headers.str("apns-expiration"))
        assertEquals(nid, headers.str("apns-collapse-id"))
        val aps = m.obj("apns", "payload", "aps")
        assertEquals("Groceries is over by $42.18", aps.obj("alert").str("title"))
        assertEquals("$642.18 of $600.00 in December", aps.obj("alert").str("body"))
        assertEquals("OVER_BUDGET", aps.str("category"))
        assertEquals("over-budget", aps.str("thread-id"))
        assertEquals("active", aps.str("interruption-level"))
        assertEquals("default", aps.str("sound"))
        assertFalse("badge" in aps)
        val data = m.obj("data")
        assertTrue(data.keys.all { it in PushPayload.ROUTING_KEYS }, data.keys.toString())
        assertEquals(setOf("v", "type", "nid", "to", "categoryId", "categoryName", "month"), data.keys)
        assertEquals(ios.id.toString(), data.str("to"))
        val route = PushPayload.parseRouting(data.mapValues { it.value.jsonPrimitive.content })!!
        assertEquals(PushType.OverBudget, route.type)
        assertEquals("c1", route.categoryId)

        sender(seen).send(ios, message(PushType.ReviewDigest, high = false, to = ios))
        val digest = seen.last().body.obj("message", "apns")
        assertEquals("5", digest.obj("headers").str("apns-priority"))
        assertEquals("passive", digest.obj("payload", "aps").str("interruption-level"))
        assertEquals("REVIEW", digest.obj("payload", "aps").str("category"))
        assertFalse("sound" in digest.obj("payload", "aps"))
    }

    @Test fun `the gcloud token source bills our project`() = runBlocking {
        val seen = mutableListOf<Seen>()
        sender(seen, quotaProject = "qualityspend").send(android, message())
        assertEquals("qualityspend", seen.single().quota)
    }

    @Test fun `FCM errors map to the outcomes the dispatcher expects`() = runBlocking {
        fun outcome(status: HttpStatusCode, body: String, retryAfter: String? = null) = runBlocking {
            sender { fcmError(status, body, retryAfter) }.send(android, message())
        }
        assertEquals(SendOutcome.TokenDead, outcome(HttpStatusCode.NotFound, err(404, "NOT_FOUND", "UNREGISTERED")))
        assertEquals(SendOutcome.TokenDead, outcome(HttpStatusCode.Forbidden, err(403, "PERMISSION_DENIED", "SENDER_ID_MISMATCH")))
        assertEquals(SendOutcome.TokenDead, outcome(HttpStatusCode.BadRequest, err(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT", field = "message.token")))
        val bad = outcome(HttpStatusCode.BadRequest, err(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT", field = "message.android.ttl"))
        assertTrue(bad is SendOutcome.BadPayload && "message.android.ttl" in bad.detail, bad.toString())
        assertEquals(SendOutcome.Transient("QUOTA_EXCEEDED", 600.seconds), outcome(HttpStatusCode.TooManyRequests, err(429, "RESOURCE_EXHAUSTED", "QUOTA_EXCEEDED"), "600"))
        assertEquals(SendOutcome.Transient("UNAVAILABLE"), outcome(HttpStatusCode.ServiceUnavailable, err(503, "UNAVAILABLE", "UNAVAILABLE")))
        assertEquals(SendOutcome.Transient("INTERNAL"), outcome(HttpStatusCode.InternalServerError, err(500, "INTERNAL", "INTERNAL")))
        assertEquals(SendOutcome.Transient("THIRD_PARTY_AUTH_ERROR"), outcome(HttpStatusCode.Unauthorized, err(401, "UNAUTHENTICATED", "THIRD_PARTY_AUTH_ERROR")))
        // Our own credential refused: retried (and logged as an ERROR), never a dead token.
        assertEquals(SendOutcome.Transient("UNAUTHENTICATED"), outcome(HttpStatusCode.Unauthorized, err(401, "UNAUTHENTICATED", null)))
        assertEquals(SendOutcome.Transient("PERMISSION_DENIED"), outcome(HttpStatusCode.Forbidden, err(403, "PERMISSION_DENIED", null)))
        // A 404 that isn't UNREGISTERED is our URL or project: keep every token.
        assertEquals(SendOutcome.Transient("NOT_FOUND"), outcome(HttpStatusCode.NotFound, err(404, "NOT_FOUND", null)))
        // A body that isn't FCM's JSON (a proxy's 502) is still an outcome.
        assertEquals(SendOutcome.Transient("http_502"), outcome(HttpStatusCode.BadGateway, "<html>bad gateway</html>"))
        // Retry-After as an HTTP date.
        val dated = sender { fcmError(HttpStatusCode.ServiceUnavailable, err(503, "UNAVAILABLE", "UNAVAILABLE"), "Wed, 21 Oct 2015 07:28:00 GMT") }
        assertTrue((dated.send(android, message()) as SendOutcome.Transient).code == "UNAVAILABLE")
    }

    @Test fun `timeouts, network errors and a failed token fetch are transient, and nothing throws`() = runBlocking {
        assertEquals(SendOutcome.Transient("timeout"), sender { delay(2_000); ok() }.send(android, message()))
        assertEquals(SendOutcome.Transient("network"), sender { throw java.io.IOException("connection reset") }.send(android, message()))
        val seen = mutableListOf<Seen>()
        assertEquals(SendOutcome.Transient("auth"), sender(seen, token = { error("no metadata server") }).send(android, message()))
        assertTrue(seen.isEmpty())
    }

    @Test fun `no log line carries the device token or the notification text`() = runBlocking {
        val logger = LoggerFactory.getLogger(FcmPushSender::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            sender { fcmError(HttpStatusCode.Unauthorized, err(401, "UNAUTHENTICATED", "THIRD_PARTY_AUTH_ERROR")) }.send(android, message())
            sender { throw java.io.IOException("reset") }.send(android, message())
            sender { fcmError(HttpStatusCode.Forbidden, err(403, "PERMISSION_DENIED", null)) }.send(android, message())
        } finally {
            logger.detachAppender(appender)
        }
        assertTrue(appender.list.isNotEmpty())
        for (line in appender.list.map { it.formattedMessage }) {
            assertFalse(android.token in line, line)
            assertFalse("Groceries" in line, line)
        }
    }

    @Test fun `gcloud access tokens are reused for 50 minutes`() = runBlocking {
        val clock = TestClock()
        var calls = 0
        val tokens = GcloudAccessTokens(clock, JavaDuration.ofMinutes(50)) { calls++; "token-$calls\n" }
        assertEquals("token-1", tokens.get())
        clock.now = clock.now.plus(JavaDuration.ofMinutes(49))
        assertEquals("token-1", tokens.get())
        clock.now = clock.now.plus(JavaDuration.ofMinutes(1))
        assertEquals("token-2", tokens.get())
        assertEquals(2, calls)
        // A failed fetch caches nothing and surfaces as the sender's `auth` outcome.
        val failing = GcloudAccessTokens(clock) { "" }
        assertEquals(SendOutcome.Transient("auth"), sender(token = failing::get).send(android, message()))
    }

    companion object {
        fun MockRequestHandleScope.ok() =
            respond("""{"name":"projects/qualityspend/messages/0:1"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

        fun MockRequestHandleScope.fcmError(status: HttpStatusCode, body: String, retryAfter: String? = null) = respond(
            body, status,
            if (retryAfter != null) {
                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf(retryAfter))
            } else {
                headersOf(HttpHeaders.ContentType, "application/json")
            },
        )

        /** FCM v1's error body: google.rpc.Status with an FcmError and, for field errors, a BadRequest. */
        fun err(code: Int, status: String, fcmCode: String?, field: String? = null): String {
            val details = listOfNotNull(
                fcmCode?.let { """{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"$it"}""" },
                field?.let { """{"@type":"type.googleapis.com/google.rpc.BadRequest","fieldViolations":[{"field":"$it","description":"Invalid value"}]}""" },
            )
            return """{"error":{"code":$code,"message":"Request failed","status":"$status","details":[${details.joinToString(",")}]}}"""
        }
    }
}
