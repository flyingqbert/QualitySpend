package com.qualityspend

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.qualityspend.FcmPushSenderTest.Companion.err
import com.qualityspend.FcmPushSenderTest.Companion.fcmError
import com.qualityspend.FcmPushSenderTest.Companion.ok
import com.qualityspend.cloud.FcmPushSender
import com.qualityspend.service.notify.LogPushSender
import com.qualityspend.service.notify.Person
import com.qualityspend.service.notify.PushDevice
import com.qualityspend.service.notify.PushMessage
import com.qualityspend.service.notify.PushSender
import com.qualityspend.service.notify.SendOutcome
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.support.RecordingPushSender
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * delivery.md §9's sender contract: every [PushSender] answers with a [SendOutcome] and never throws; the scripted
 * [RecordingPushSender] the pipeline tests use and [FcmPushSender] against a fake FCM give the same outcome for each
 * case, so the fake can't drift from FCM; [LogPushSender] always accepts and never logs a token. Plus the zone rules the tick relies
 * on (events.md §3.2, §4.1: quiet hours across midnight, DST).
 */
class PushSenderContractTest {
    private val device = PushDevice(UUID.randomUUID(), "android", "secret-fcm-token-value")
    private val message = PushMessage(
        PushPayload(PushType.OverBudget, UUID.randomUUID().toString(), device.id.toString(), "over_budget", "Groceries is over by $1.00", "b", "Over budget", sentAt = 0),
        highPriority = true, ttl = 1.hours,
    )

    private fun contract(sender: PushSender, expected: SendOutcome) = runBlocking { assertEquals(expected, sender.send(device, message)) }

    @Test fun `the recording sender answers each scripted outcome`() {
        val outcomes = listOf(
            SendOutcome.Accepted, SendOutcome.TokenDead, SendOutcome.BadPayload("message.data"),
            SendOutcome.Transient("QUOTA_EXCEEDED", retryAfter = 10.minutes), SendOutcome.Transient("UNAVAILABLE"),
            SendOutcome.Transient("timeout"), SendOutcome.Transient("THIRD_PARTY_AUTH_ERROR"),
        )
        for (o in outcomes) contract(RecordingPushSender(default = o), o)
        val scripted = RecordingPushSender().apply { script(device.token, SendOutcome.Transient("UNAVAILABLE"), SendOutcome.Accepted) }
        contract(scripted, SendOutcome.Transient("UNAVAILABLE"))
        contract(scripted, SendOutcome.Accepted)
        contract(scripted, SendOutcome.Accepted)
    }

    /** Each case the pipeline tests script, with the FCM answer that produces it. */
    private val cases: List<Pair<SendOutcome, suspend MockRequestHandleScope.() -> HttpResponseData>> = listOf(
        SendOutcome.Accepted to { ok() },
        SendOutcome.TokenDead to { fcmError(HttpStatusCode.NotFound, err(404, "NOT_FOUND", "UNREGISTERED")) },
        SendOutcome.TokenDead to { fcmError(HttpStatusCode.Forbidden, err(403, "PERMISSION_DENIED", "SENDER_ID_MISMATCH")) },
        SendOutcome.TokenDead to { fcmError(HttpStatusCode.BadRequest, err(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT", field = "message.token")) },
        SendOutcome.BadPayload("INVALID_ARGUMENT: Request failed: message.data") to
            { fcmError(HttpStatusCode.BadRequest, err(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT", field = "message.data")) },
        SendOutcome.Transient("QUOTA_EXCEEDED", retryAfter = 10.minutes) to
            { fcmError(HttpStatusCode.TooManyRequests, err(429, "RESOURCE_EXHAUSTED", "QUOTA_EXCEEDED"), "600") },
        SendOutcome.Transient("UNAVAILABLE") to { fcmError(HttpStatusCode.ServiceUnavailable, err(503, "UNAVAILABLE", "UNAVAILABLE")) },
        SendOutcome.Transient("timeout") to { delay(2_000); ok() },
        SendOutcome.Transient("THIRD_PARTY_AUTH_ERROR") to
            { fcmError(HttpStatusCode.Unauthorized, err(401, "UNAUTHENTICATED", "THIRD_PARTY_AUTH_ERROR")) },
    )

    @Test fun `the FCM sender answers the same outcomes as the recording sender`() {
        for ((expected, answer) in cases) {
            contract(RecordingPushSender(default = expected), expected)
            val fcm = FcmPushSender(HttpClient(MockEngine { answer() }), "qualityspend", { "access" }, callTimeout = 300.milliseconds)
            contract(fcm, expected)
        }
    }

    @Test fun `the log sender accepts and logs only the type and ids, never the token or the text`() {
        val logger = LoggerFactory.getLogger(LogPushSender::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            contract(LogPushSender(), SendOutcome.Accepted)
        } finally {
            logger.detachAppender(appender)
        }
        val line = appender.list.single().formattedMessage
        assertFalse(device.token in line, line)
        assertFalse(device.tokenPrefix.isEmpty())
        assertFalse("Groceries" in line || "$" in line, line)
        assertEquals(true, device.id.toString() in line, line)
    }

    private fun person(zone: String, quietStart: String = "22:00", quietEnd: String = "07:00", quiet: Boolean = true) = Person(
        id = UUID.randomUUID(), ownerId = UUID.randomUUID(), zone = ZoneId.of(zone), overBudget = true, warnPercent = null,
        reauth = true, upcoming = true, daysBefore = 2, minCents = 2500, includeWeekly = false, upcomingTime = LocalTime.of(9, 0),
        digest = false, digestTime = LocalTime.of(19, 0), quiet = quiet, quietStart = LocalTime.parse(quietStart),
        quietEnd = LocalTime.parse(quietEnd), creditLimit = true, lowBalance = true, upcomingRanOn = null, digestRanOn = null, lastDigestAt = null,
    )

    @Test fun `quiet hours cross midnight, end at the local wall-clock time, and can be off`() {
        val chicago = person("America/Chicago")
        assertEquals(Instant.parse("2026-12-17T13:00:00Z"), chicago.quietUntil(Instant.parse("2026-12-17T05:00:00Z"))) // 23:00
        assertEquals(Instant.parse("2026-12-17T13:00:00Z"), chicago.quietUntil(Instant.parse("2026-12-17T09:00:00Z"))) // 03:00
        assertNull(chicago.quietUntil(Instant.parse("2026-12-17T13:00:00Z"))) // 07:00: over
        assertNull(chicago.quietUntil(Instant.parse("2026-12-17T03:59:00Z"))) // 21:59
        assertNull(person("America/Chicago", quiet = false).quietUntil(Instant.parse("2026-12-17T05:00:00Z")))
        val afternoon = person("Asia/Tokyo", "13:00", "15:00")
        assertEquals(Instant.parse("2026-12-17T06:00:00Z"), afternoon.quietUntil(Instant.parse("2026-12-17T05:00:00Z"))) // 14:00 → 15:00
        // Quiet hours that end across the spring-forward night still end at 07:00 local (now CDT, UTC−5).
        assertEquals(Instant.parse("2027-03-14T12:00:00Z"), chicago.quietUntil(Instant.parse("2027-03-14T05:00:00Z")))
    }

    @Test fun `a time in the spring-forward gap moves forward, and fall-back resolves once`() {
        val chicago = person("America/Chicago")
        assertEquals(Instant.parse("2027-03-14T08:00:00Z"), chicago.at(LocalDate.of(2027, 3, 14), LocalTime.of(2, 30))) // 03:00 CDT
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), chicago.at(LocalDate.of(2026, 11, 1), LocalTime.of(1, 30))) // the first 01:30
    }
}
