package com.qualityspend

import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.SignOutOthersResponse
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.DevicePolicy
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
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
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

/** Signed-in devices: sign-out-others with its optional platform filter, and the 60-day idle expiry. */
class DevicesTest {

    private val db get() = TestDb.db
    /** Exactly the idle window, as a Postgres interval of fixed length. */
    private val idle = "${DevicePolicy.IDLE_DAYS * 24} hours"

    private fun ApplicationTestBuilder.device(
        user: String,
        id: String,
        platform: String,
        json: Boolean = true,
    ): HttpClient = createClient {
        install(ContentNegotiation) { json(apiJson) }
        defaultRequest {
            header("Authorization", "Bearer dev-$user")
            header("X-Device-Id", id)
            header("X-Device-Name", "$user $platform")
            header("X-Device-Platform", platform)
            if (json) contentType(ContentType.Application.Json)
        }
    }

    private fun revoked(clientDeviceId: String): Boolean = db.txBlocking {
        one("SELECT revoked_at IS NOT NULL AS r FROM devices WHERE client_device_id = ?", clientDeviceId) { it.getBoolean("r") }!!
    }

    private fun deviceId(clientDeviceId: String): UUID = db.txBlocking {
        one("SELECT id FROM devices WHERE client_device_id = ?", clientDeviceId) { it.getObject("id", UUID::class.java) }!!
    }

    private fun personId(user: String): UUID = db.txBlocking {
        one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject("id", UUID::class.java) }!!
    }

    /** Ages a device: its last activity [sql] ago (a Postgres interval, e.g. "60 days"). */
    private fun idleFor(clientDeviceId: String, sql: String) = db.txBlocking {
        update("UPDATE devices SET last_active_at = now() - ?::interval WHERE client_device_id = ?", sql, clientDeviceId)
    }

    private suspend fun HttpResponse.signedOut(): Int = body<SignOutOthersResponse>().signedOut

    // Matt: this web browser (the caller), two other browsers, a phone, a tablet; Kelly: a browser of her own.
    private class Fleet(val me: HttpClient, val meNoJson: HttpClient)

    private suspend fun ApplicationTestBuilder.fleet(): Fleet {
        val me = device("matt", "matt-web-current", "web")
        listOf(
            me,
            device("matt", "matt-web-0002", "web"),
            device("matt", "matt-web-0003", "web"),
            device("matt", "matt-ios-0001", "ios"),
            device("matt", "matt-android-01", "android"),
            device("kelly", "kelly-web-0001", "web"),
        ).forEach { assertEquals(HttpStatusCode.OK, it.get("/v1/me").status) }
        return Fleet(me, device("matt", "matt-web-current", "web", json = false))
    }

    private val mattOthers = listOf("matt-web-0002", "matt-web-0003", "matt-ios-0001", "matt-android-01")

    private fun assertAllOthersSignedOut() {
        mattOthers.forEach { assertTrue(revoked(it), it) }
        assertFalse(revoked("matt-web-current"))
        assertFalse(revoked("kelly-web-0001"))
    }

    private fun assertNothingRevoked() {
        (mattOthers + "matt-web-current" + "kelly-web-0001").forEach { assertFalse(revoked(it), it) }
    }

    // ---------- POST /v1/devices/sign-out-others ----------

    @Test fun `no body signs out every other device`() = apiTest { _ ->
        val f = fleet()
        val r = f.me.post("/v1/devices/sign-out-others")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(4, r.signedOut())
        assertAllOthersSignedOut()
    }

    @Test fun `an empty body signs out every other device`() = apiTest { _ ->
        val f = fleet()
        val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("", ContentType.Application.Json)) }
        assertEquals(4, r.signedOut())
        assertAllOthersSignedOut()
    }

    @Test fun `no Content-Type and no body signs out every other device`() = apiTest { _ ->
        val f = fleet()
        val r = f.meNoJson.post("/v1/devices/sign-out-others")
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(4, r.signedOut())
        assertAllOthersSignedOut()
    }

    @Test fun `an empty object signs out every other device`() = apiTest { _ ->
        val f = fleet()
        val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("{}", ContentType.Application.Json)) }
        assertEquals(4, r.signedOut())
        assertAllOthersSignedOut()
    }

    @Test fun `a null platform signs out every other device`() = apiTest { _ ->
        val f = fleet()
        val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("""{"platform":null}""", ContentType.Application.Json)) }
        assertEquals(4, r.signedOut())
        assertAllOthersSignedOut()
    }

    @Test fun `a platform signs out only that platform's other devices`() = apiTest { _ ->
        val f = fleet()
        val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("""{"platform":"web"}""", ContentType.Application.Json)) }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(2, r.signedOut())
        assertTrue(revoked("matt-web-0002"))
        assertTrue(revoked("matt-web-0003"))
        // Never the calling device (itself web), never another platform, never another person's.
        assertFalse(revoked("matt-web-current"))
        assertFalse(revoked("matt-ios-0001"))
        assertFalse(revoked("matt-android-01"))
        assertFalse(revoked("kelly-web-0001"))
        assertEquals(HttpStatusCode.OK, f.me.get("/v1/me").status)

        // Again: nothing left to sign out on web.
        val again = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("""{"platform":"web"}""", ContentType.Application.Json)) }
        assertEquals(0, again.signedOut())
        val ios = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("""{"platform":"ios"}""", ContentType.Application.Json)) }
        assertEquals(1, ios.signedOut())
        assertFalse(revoked("matt-android-01"))
    }

    @Test fun `an unknown or blank platform is a 400 on platform and signs nothing out`() = apiTest { _ ->
        val f = fleet()
        for (bad in listOf("other", "tv", "")) {
            val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent("""{"platform":"$bad"}""", ContentType.Application.Json)) }
            assertEquals(HttpStatusCode.BadRequest, r.status, bad)
            val e = r.body<ErrorResponse>()
            assertEquals("bad_request", e.code, bad)
            assertEquals("platform", e.field, bad)
        }
        assertNothingRevoked()
    }

    @Test fun `malformed JSON is a 400 and never falls through to all`() = apiTest { _ ->
        val f = fleet()
        for (bad in listOf("""{"platform":""", """{"platform":3}""", """[]""", "web")) {
            val r = f.me.post("/v1/devices/sign-out-others") { setBody(TextContent(bad, ContentType.Application.Json)) }
            assertEquals(HttpStatusCode.BadRequest, r.status, bad)
        }
        assertNothingRevoked()
    }

    // ---------- One platform list ----------

    @Test fun `the server's platforms are the clients' DevicePlatform values`() {
        assertEquals(
            ClientPlatform.entries.filter { it != ClientPlatform.Other }.map { it.wire }.toSet(),
            DevicePlatform.entries.map { it.header }.toSet(),
        )
    }

    @Test fun `an unknown X-Device-Platform is stored as web`() = apiTest { _ ->
        device("matt", "matt-tv-000001", "tv").get("/v1/me")
        device("matt", "matt-ios-000001", " IOS ").get("/v1/me")
        val platforms = db.txBlocking {
            query("SELECT client_device_id, platform FROM devices ORDER BY client_device_id") { it.getString(1) to it.getString(2) }
        }.toMap()
        assertEquals("web", platforms["matt-tv-000001"])
        assertEquals("ios", platforms["matt-ios-000001"])
    }

    // ---------- 60-day expiry: listDevices ----------

    @Test fun `listDevices signs out devices idle 60 days, at the moment they became idle`() = apiTest { s ->
        val me = device("matt", "matt-phone-0001", "ios")
        val old = device("matt", "matt-web-old001", "web")
        val recent = device("matt", "matt-web-new001", "web")
        listOf(me, old, recent).forEach { it.get("/v1/me") }
        idleFor("matt-web-old001", idle)
        idleFor("matt-web-new001", "$idle -1 second")
        idleFor("matt-phone-0001", "90 days") // the caller: never expired by its own list

        val listed = s.users.listDevices(personId("matt"), deviceId("matt-phone-0001"))
        assertEquals(setOf(deviceId("matt-phone-0001"), deviceId("matt-web-new001")).map { it.toString() }.toSet(), listed.map { it.id }.toSet())
        assertTrue(revoked("matt-web-old001"))
        assertFalse(revoked("matt-web-new001"))
        assertFalse(revoked("matt-phone-0001"))
        val exact = db.txBlocking {
            one(
                "SELECT revoked_at = last_active_at + interval '$idle' AS ok FROM devices WHERE client_device_id = ?",
                "matt-web-old001",
            ) { it.getBoolean("ok") }!!
        }
        assertTrue(exact, "revoked_at is last_active_at + IDLE_DAYS")

        // A second list changes nothing.
        val revokedAt = { db.txBlocking { one("SELECT revoked_at FROM devices WHERE client_device_id = 'matt-web-old001'") { it.getTimestamp(1) } } }
        val first = revokedAt()
        val again = s.users.listDevices(personId("matt"), deviceId("matt-phone-0001"))
        assertEquals(listed.map { it.id }.toSet(), again.map { it.id }.toSet())
        assertEquals(first, revokedAt())
    }

    @Test fun `one person's list never expires another person's devices`() = apiTest { s ->
        device("matt", "matt-phone-0001", "ios").get("/v1/me")
        device("kelly", "kelly-web-0001", "web").get("/v1/me")
        device("kelly", "kelly-phone-001", "android").get("/v1/me")
        idleFor("kelly-web-0001", "100 days")
        s.users.listDevices(personId("matt"), deviceId("matt-phone-0001"))
        assertFalse(revoked("kelly-web-0001"))
        s.users.listDevices(personId("kelly"), deviceId("kelly-phone-001"))
        assertTrue(revoked("kelly-web-0001"))
    }

    @Test fun `GET devices drops idle devices and DELETE on one is 404`() = apiTest { _ ->
        val me = device("matt", "matt-phone-0001", "ios")
        device("matt", "matt-web-old001", "web").get("/v1/me")
        me.get("/v1/me")
        idleFor("matt-web-old001", "61 days")
        val oldId = deviceId("matt-web-old001")

        val devices: List<DeviceDto> = me.get("/v1/devices").body()
        assertEquals(listOf(true), devices.map { it.current })
        assertEquals(HttpStatusCode.NotFound, me.delete("/v1/devices/$oldId").status)
    }

    // ---------- 60-day expiry: touchDevice ----------

    private suspend fun ApplicationTestBuilder.idleDevice(days: String = "61 days"): Pair<UUID, String> {
        device("matt", "matt-web-idle01", "web").get("/v1/me")
        idleFor("matt-web-idle01", days)
        return personId("matt") to "matt-web-idle01"
    }

    private suspend fun com.qualityspend.Services.touch(person: UUID, client: String, authTime: Instant?) =
        users.touchDevice(person, client, "matt web", "web", authTime)

    @Test fun `an idle device with an old sign-in is signed out and marked`() = apiTest { s ->
        val (person, client) = idleDevice()
        assertNull(s.touch(person, client, Instant.now().minusSeconds(200L * 86_400)))
        assertTrue(revoked(client))
        assertNull(s.touch(person, client, null))
        val exact = db.txBlocking {
            one("SELECT revoked_at = last_active_at + interval '$idle' AS ok FROM devices WHERE client_device_id = ?", client) { it.getBoolean("ok") }!!
        }
        assertTrue(exact)
    }

    @Test fun `a device idle exactly 60 days with an old sign-in is signed out`() = apiTest { s ->
        val (person, client) = idleDevice(idle)
        assertNull(s.touch(person, client, Instant.now().minusSeconds(100L * 86_400)))
        assertTrue(revoked(client))
    }

    @Test fun `a fresh sign-in after the list re-admits an expired device`() = apiTest { s ->
        val (person, client) = idleDevice()
        device("matt", "matt-phone-0001", "ios").get("/v1/me")
        s.users.listDevices(person, deviceId("matt-phone-0001"))
        assertTrue(revoked(client))
        assertNotNull(s.touch(person, client, Instant.now()))
        assertFalse(revoked(client))
        assertTrue(s.users.listDevices(person, deviceId("matt-phone-0001")).any { it.id == deviceId(client).toString() })
    }

    @Test fun `a fresh sign-in without a prior list re-admits an idle device`() = apiTest { s ->
        val (person, client) = idleDevice()
        assertNotNull(s.touch(person, client, Instant.now()))
        assertFalse(revoked(client))
    }

    @Test fun `a list racing a re-admitting sign-in always ends admitted`() = apiTest { s ->
        val (person, client) = idleDevice()
        device("matt", "matt-phone-0001", "ios").get("/v1/me")
        val current = deviceId("matt-phone-0001")
        val id = deviceId(client)
        repeat(50) { i ->
            idleFor(client, "61 days")
            db.txBlocking { update("UPDATE devices SET revoked_at = NULL WHERE id = ?", id) }
            val auth = Instant.now()
            coroutineScope {
                listOf(
                    async(Dispatchers.IO) { s.users.listDevices(person, current); Unit },
                    async(Dispatchers.IO) { assertNotNull(s.touch(person, client, auth), "iteration $i: re-admitted"); Unit },
                ).awaitAll()
            }
            assertFalse(revoked(client), "iteration $i: admitted")
            assertTrue(s.users.listDevices(person, current).any { it.id == id.toString() }, "iteration $i: listed")
        }
    }

    // ---------- a device we've never seen: touchDevice ----------

    private fun known(clientDeviceId: String): Boolean = db.txBlocking {
        exists("SELECT 1 FROM devices WHERE client_device_id = ?", clientDeviceId)
    }

    @Test fun `a new device needs a sign-in from the last 10 minutes`() = apiTest { s ->
        device("matt", "matt-web-0001", "web").get("/v1/me")
        val person = personId("matt")
        assertNull(s.touch(person, "matt-new-old01", Instant.now().minusSeconds(10 * 60 + 5)))
        assertNull(s.touch(person, "matt-new-none1", null), "no sign-in time")
        assertFalse(known("matt-new-old01"), "a refused device leaves no row")
        assertNotNull(s.touch(person, "matt-new-fresh", Instant.now().minusSeconds(9 * 60)))
    }

    @Test fun `a known device keeps working however old its sign-in is`() = apiTest { s ->
        val signedIn = Instant.now()
        device("matt", "matt-web-0001", "web").get("/v1/me")
        val person = personId("matt")
        val id = assertNotNull(s.touch(person, "matt-web-0002", signedIn))
        assertEquals(id, s.touch(person, "matt-web-0002", signedIn.minusSeconds(50L * 86_400)))
    }

    @Test fun `a signed-out session can't come back under a new device id`() = apiTest { s ->
        val me = device("matt", "matt-web-0001", "web")
        me.get("/v1/me")
        val person = personId("matt")
        // Signed in two minutes ago, so still inside the 10 minutes: the sign-out alone must keep it out.
        val stolen = Instant.now().minusSeconds(120)
        assertNotNull(s.touch(person, "matt-web-stolen", stolen))
        assertEquals(HttpStatusCode.NoContent, me.delete("/v1/devices/${deviceId("matt-web-stolen")}").status)

        assertNull(s.touch(person, "matt-web-stolen", stolen))
        assertNull(s.touch(person, "matt-web-invented", stolen))
        assertFalse(known("matt-web-invented"))
        // Really signing in again still works, on a new device too.
        assertNotNull(s.touch(person, "matt-web-invented", Instant.now().plusSeconds(1)))
    }

    @Test fun `someone else's sign-out doesn't affect a new device`() = apiTest { s ->
        device("matt", "matt-web-0001", "web").get("/v1/me")
        val kelly = device("kelly", "kelly-web-0001", "web")
        kelly.get("/v1/me")
        val auth = Instant.now().minusSeconds(60)
        kelly.delete("/v1/devices/${deviceId("kelly-web-0001")}")
        assertNotNull(s.touch(personId("matt"), "matt-web-0002", auth))
    }

    @Test fun `dev users have no sign-in time and may add devices`() = apiTest { s ->
        device("matt", "matt-web-0001", "web").get("/v1/me")
        assertNotNull(s.users.touchDevice(personId("matt"), "matt-web-0002", "matt web", "web", null, isDevUser = true))
    }

    // ---------- the last sign-out is remembered ----------

    @Test fun `a copied session stays out after the person signs in again on the same device`() = apiTest { s ->
        val me = device("matt", "matt-web-0001", "web")
        me.get("/v1/me")
        val person = personId("matt")
        val copied = Instant.now().minusSeconds(120)
        assertNotNull(s.touch(person, "matt-web-laptop", copied))
        me.delete("/v1/devices/${deviceId("matt-web-laptop")}")

        val again = Instant.now().plusSeconds(1)
        assertNotNull(s.touch(person, "matt-web-laptop", again))
        assertNull(s.touch(person, "matt-web-laptop", copied), "same device id")
        assertNull(s.touch(person, "matt-web-laptop", null), "no sign-in time")
        assertNull(s.touch(person, "matt-web-another", copied), "new device id")
        // The copy's attempts change nothing for the real session.
        assertFalse(revoked("matt-web-laptop"))
        assertNotNull(s.touch(person, "matt-web-laptop", again))

        // Signed out a second time: both older sessions are out.
        me.delete("/v1/devices/${deviceId("matt-web-laptop")}")
        assertNotNull(s.touch(person, "matt-web-laptop", Instant.now().plusSeconds(2)))
        assertNull(s.touch(person, "matt-web-laptop", copied))
    }

    @Test fun `an idle sign-out is remembered too, marked or not`() = apiTest { s ->
        val old = Instant.now().minusSeconds(200L * 86_400)
        val (person, client) = idleDevice()
        assertNotNull(s.touch(person, client, Instant.now()))
        assertNull(s.touch(person, client, old), "re-admitted before anything marked it")

        idleFor(client, "61 days")
        assertNull(s.touch(person, client, old))
        assertTrue(revoked(client))
        assertNotNull(s.touch(person, client, Instant.now()))
        assertNull(s.touch(person, client, old), "re-admitted after it was marked")
    }

    @Test fun `a request racing a sign-out never undoes it`() = apiTest { s ->
        device("matt", "matt-web-0001", "web").get("/v1/me")
        val person = personId("matt")
        val auth = Instant.now()
        val id = assertNotNull(s.touch(person, "matt-web-0002", auth))
        repeat(50) { i ->
            // Quiet for 10 minutes, so each request wants to write its activity.
            db.txBlocking {
                update("UPDATE devices SET revoked_at = NULL, last_active_at = now() - interval '10 minutes' WHERE id = ?", id)
            }
            coroutineScope {
                (List(4) { async(Dispatchers.IO) { s.touch(person, "matt-web-0002", auth); Unit } } +
                    async(Dispatchers.IO) { s.users.revokeDevice(person, id) }).awaitAll()
            }
            assertTrue(revoked("matt-web-0002"), "iteration $i: still signed out")
        }
    }
}
