package com.qualityspend

import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.PushTokenRequest
import com.qualityspend.shared.api.SignOutOthersRequest
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.support.RecordingHooks
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** delivery.md §4: the push-token endpoints, the registration rule, and clearing on every sign-out path. */
class PushTokenTest {
    private val db get() = TestDb.db
    private val hooks = RecordingHooks()
    /** Moved a second per registration, so the per-person rate limit only bites where a test means it to. */
    private val clock = TestClock()

    private fun test(block: suspend ApplicationTestBuilder.(Services) -> Unit) =
        apiTest(clock = clock, notificationHooks = hooks, block = block)

    private fun ApplicationTestBuilder.device(user: String, id: String, platform: String = "android"): HttpClient = createClient {
        install(ContentNegotiation) { json(apiJson) }
        defaultRequest {
            header("Authorization", "Bearer dev-$user")
            header("X-Device-Id", id)
            header("X-Device-Name", "$user $platform")
            header("X-Device-Platform", platform)
            contentType(ContentType.Application.Json)
        }
    }

    private suspend fun HttpClient.register(token: String, wait: Boolean = true): HttpResponse {
        if (wait) synchronized(clock) { clock.now = clock.now.plusSeconds(1) }
        return post("/v1/devices/push-token") { setBody(PushTokenRequest(token)) }
    }
    private suspend fun HttpResponse.code(): String = body<ErrorResponse>().code

    /** The token stored on the device row for [clientDeviceId] (null: none). */
    private fun token(clientDeviceId: String): String? =
        db.txBlocking { one("SELECT push_token FROM devices WHERE client_device_id = ?", clientDeviceId) { it.getString(1) } }

    private fun revoked(clientDeviceId: String): Boolean =
        db.txBlocking { one("SELECT revoked_at IS NOT NULL FROM devices WHERE client_device_id = ?", clientDeviceId) { it.getBoolean(1) }!! }

    private fun personId(user: String): UUID =
        db.txBlocking { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject(1, UUID::class.java) }!! }

    private fun deviceId(clientDeviceId: String): UUID =
        db.txBlocking { one("SELECT id FROM devices WHERE client_device_id = ?", clientDeviceId) { it.getObject(1, UUID::class.java) }!! }

    @Test fun `registering sets the current device only, is never returned, and baselines only the first device`() = test { _ ->
        val phone = device("matt", "matt-phone-0001")
        val tablet = device("matt", "matt-tablet-001", "ios")
        tablet.get("/v1/me")
        assertEquals(HttpStatusCode.NoContent, phone.register("tok-phone").status)
        assertEquals("tok-phone", token("matt-phone-0001"))
        assertNull(token("matt-tablet-001"))
        assertEquals(listOf("firstDevice:${personId("matt")}"), hooks.calls)

        // A refresh on the same phone, and a second device, aren't first registrations.
        phone.register("tok-phone-2")
        tablet.register("tok-tablet")
        assertEquals(1, hooks.calls.size)
        assertEquals("tok-phone-2", token("matt-phone-0001"))
        val listed = phone.get("/v1/devices").bodyAsText()
        assertFalse("tok-" in listed, listed)
        assertFalse("push" in listed, listed)
    }

    @Test fun `a token that moves to another person's device clears and signs out the old row`() = test { _ ->
        val anna = device("anna", "shared-phone-anna")
        val bob = device("bob", "shared-phone-bob")
        anna.register("tok-shared")
        bob.register("tok-shared")
        assertEquals("tok-shared", token("shared-phone-bob"))
        assertNull(token("shared-phone-anna"))
        assertTrue(revoked("shared-phone-anna"))
        assertEquals("device_signed_out", anna.get("/v1/me").code())
        assertFalse(revoked("shared-phone-bob"))
        // Both were first registrations for their person.
        assertEquals(listOf("firstDevice:${personId("anna")}", "firstDevice:${personId("bob")}"), hooks.calls)
    }

    @Test fun `a token that moves between the person's own rows clears the old one without signing it out`() = test { _ ->
        val old = device("matt", "matt-install-old")
        val new = device("matt", "matt-install-new")
        old.register("tok-1")
        new.register("tok-1")
        assertNull(token("matt-install-old"))
        assertFalse(revoked("matt-install-old"))
        assertEquals("tok-1", token("matt-install-new"))
        assertEquals(1, hooks.calls.size)
    }

    @Test fun `web is refused, tokens are validated, and DELETE is idempotent`() = test { _ ->
        val web = device("matt", "matt-chrome-0001", "web")
        assertEquals("push_unsupported", web.register("tok-web").code())
        assertEquals("push_unsupported", web.delete("/v1/devices/push-token").code())
        assertNull(token("matt-chrome-0001"))

        val phone = device("matt", "matt-phone-0001")
        assertEquals(HttpStatusCode.BadRequest, phone.register("").status)
        assertEquals(HttpStatusCode.BadRequest, phone.register("x".repeat(4097)).status)
        assertEquals(HttpStatusCode.NoContent, phone.register("x".repeat(4096)).status)
        repeat(2) { assertEquals(HttpStatusCode.NoContent, phone.delete("/v1/devices/push-token").status) }
        assertNull(token("matt-phone-0001"))
    }

    @Test fun `push-token calls are rate limited per person`() = test { _ ->
        val phone = device("matt", "matt-phone-0001")
        repeat(Services.PUSH_TOKENS_PER_SECOND) { assertEquals(HttpStatusCode.NoContent, phone.register("tok-$it", wait = false).status) }
        val limited = phone.register("tok-x", wait = false)
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertEquals("rate_limited", limited.code())
    }

    @Test fun `every sign-out path clears the token`() = test { s ->
        val phone = device("matt", "matt-phone-0001")
        val tablet = device("matt", "matt-tablet-001", "ios")
        val other = device("matt", "matt-other-0001")
        phone.register("tok-phone")
        tablet.register("tok-tablet")
        other.register("tok-other")

        // One device signed out.
        assertEquals(HttpStatusCode.NoContent, phone.delete("/v1/devices/${deviceId("matt-other-0001")}").status)
        assertNull(token("matt-other-0001"))
        // Sign out others, by platform and then all.
        phone.post("/v1/devices/sign-out-others") { setBody(SignOutOthersRequest("android")) }
        assertEquals("tok-tablet", token("matt-tablet-001"))
        phone.post("/v1/devices/sign-out-others")
        assertNull(token("matt-tablet-001"))
        assertEquals("tok-phone", token("matt-phone-0001"))

        // Idle: marked by the list, and by the device's own next request.
        val idleHours = DevicePolicy.IDLE_DAYS * 24
        tablet.get("/v1/me") // signed out; a fresh sign-in would re-admit, so re-admit it directly
        val person = personId("matt")
        assertNotNull(s.users.touchDevice(person, "matt-tablet-001", "matt ios", "ios", Instant.now().plusSeconds(5)))
        assertNull(token("matt-tablet-001")) // re-admitted with no token
        tablet.register("tok-tablet")
        db.txBlocking { update("UPDATE devices SET last_active_at = now() - make_interval(hours => ?) WHERE client_device_id = ?", idleHours, "matt-tablet-001") }
        s.users.listDevices(person, deviceId("matt-phone-0001"))
        assertNull(token("matt-tablet-001"))

        other.get("/v1/me")
        assertNotNull(s.users.touchDevice(person, "matt-other-0001", "matt android", "android", Instant.now().plusSeconds(5)))
        other.register("tok-other")
        db.txBlocking { update("UPDATE devices SET last_active_at = now() - make_interval(hours => ?) WHERE client_device_id = ?", idleHours, "matt-other-0001") }
        assertNull(s.users.touchDevice(person, "matt-other-0001", "matt android", "android", Instant.now().minusSeconds(100L * 86_400)))
        assertNull(token("matt-other-0001"))

        // An idle row that still holds a token (never marked) loses it when a fresh sign-in re-admits it.
        db.txBlocking { update("UPDATE devices SET revoked_at = NULL, push_token = 'tok-stale' WHERE client_device_id = ?", "matt-other-0001") }
        assertNotNull(s.users.touchDevice(person, "matt-other-0001", "matt android", "android", Instant.now().plusSeconds(5)))
        assertNull(token("matt-other-0001"))

        // Delete account: the rows go with the person.
        assertEquals(HttpStatusCode.NoContent, phone.delete("/v1/me").status)
        assertEquals(0, db.txBlocking { one("SELECT count(*) FROM devices WHERE push_token IS NOT NULL") { it.getInt(1) } })
    }

    @Test fun `two people registering one token at once end with exactly one holder`() = test { _ ->
        repeat(5) { i ->
            val a = device("anna$i", "race-anna-$i")
            val b = device("bob$i", "race-bob-$i")
            a.get("/v1/me"); b.get("/v1/me")
            val statuses = coroutineScope {
                listOf(a, b).map { c -> async(Dispatchers.IO) { c.register("tok-race-$i").status } }.awaitAll()
            }
            assertEquals(listOf(HttpStatusCode.NoContent, HttpStatusCode.NoContent), statuses, "iteration $i")
            val holders = listOf("race-anna-$i", "race-bob-$i").filter { token(it) != null }
            assertEquals(1, holders.size, "iteration $i: $holders")
            val loser = listOf("race-anna-$i", "race-bob-$i").single { it !in holders }
            assertTrue(revoked(loser), "iteration $i")
        }
    }

    @Test fun `a unique collision is retried once, and a second one is 409`() = test { _ ->
        db.txBlocking {
            update("CREATE SEQUENCE collide_once")
            update(
                """CREATE FUNCTION collide() RETURNS trigger AS $$
                   BEGIN
                     IF NEW.push_token = 'tok-always' THEN
                       RAISE EXCEPTION 'collision' USING ERRCODE = 'unique_violation';
                     END IF;
                     IF NEW.push_token = 'tok-once' AND OLD.push_token IS DISTINCT FROM 'tok-once' THEN
                       IF nextval('collide_once') = 1 THEN
                         RAISE EXCEPTION 'collision' USING ERRCODE = 'unique_violation';
                       END IF;
                     END IF;
                     RETURN NEW;
                   END $$ LANGUAGE plpgsql""",
            )
            update("CREATE TRIGGER collide BEFORE UPDATE ON devices FOR EACH ROW EXECUTE FUNCTION collide()")
        }
        val phone = device("matt", "matt-phone-0001")
        assertEquals(HttpStatusCode.NoContent, phone.register("tok-once").status)
        assertEquals("tok-once", token("matt-phone-0001"))
        val conflict = phone.register("tok-always")
        assertEquals(HttpStatusCode.Conflict, conflict.status)
        assertEquals("push_token_conflict", conflict.code())
        assertEquals("tok-once", token("matt-phone-0001"))
        assertEquals(1, hooks.calls.size)
    }
}
