package com.qualityspend

import com.qualityspend.plaid.PlaidException
import com.qualityspend.service.ItemStatus
import com.qualityspend.service.NotificationPeriods
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.RecordingHooks
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import org.flywaydb.core.Flyway
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** events.md §2.2: `SyncService.markStatus` is the only status writer and keeps `reauth_since`; V29's backfill. */
class ReauthSinceTest {
    private val hooks = RecordingHooks()

    private suspend fun HttpClient.link(): UUID {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        return UUID.fromString(item.id)
    }

    private suspend fun HttpClient.webhook(code: String, error: String? = null) {
        val err = error?.let { ""","error":{"error_code":"$it"}""" } ?: ""
        val r = post("/webhooks/plaid") { setBody("""{"webhook_type":"ITEM","webhook_code":"$code","item_id":"item-pub1"$err}""") }
        assertEquals(HttpStatusCode.OK, r.status)
    }

    private fun state(item: UUID): Pair<String, Instant?> = TestDb.db.txBlocking {
        one("SELECT status, reauth_since FROM plaid_items WHERE id = ?", item) { it.getString(1) to it.getTimestamp(2)?.toInstant() }!!
    }

    @Test fun `an episode starts once, survives duplicates and pending-to-login, and ends only on connected`() {
        val plaid = FakePlaid()
        apiTest(plaid, notificationHooks = hooks) { s ->
            val matt = clientFor("matt")
            val item = matt.link()
            assertEquals("connected" to null, state(item))

            client.webhook("PENDING_DISCONNECT")
            val (status, since) = state(item)
            assertEquals("pending_disconnect", status)
            assertNotNull(since)
            assertEquals(0, since.nano) // whole seconds, so the log's period string round-trips
            assertEquals(listOf("reauth:$item"), hooks.calls)

            // A sync that works leaves a pending disconnect (and its episode) alone.
            assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/$item/sync").status)
            assertEquals("pending_disconnect" to since, state(item))

            // Same episode: pending -> login required, duplicate webhooks, a sync hitting ITEM_LOGIN_REQUIRED.
            Thread.sleep(1100)
            client.webhook("ERROR", "ITEM_LOGIN_REQUIRED")
            client.webhook("ERROR", "ITEM_LOGIN_REQUIRED")
            plaid.syncError = PlaidException(400, "ITEM_ERROR", "ITEM_LOGIN_REQUIRED", "login")
            assertEquals(HttpStatusCode.Conflict, matt.post("/v1/connections/$item/sync").status)
            assertEquals("login_required" to since, state(item))
            assertEquals(1, hooks.calls.size)

            // Fixed: re-auth complete clears it. A new break is a new episode, and the hook fires again.
            plaid.syncError = null
            assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/$item/reauth-complete").status)
            assertEquals("connected" to null, state(item))
            client.webhook("ERROR", "ITEM_LOGIN_REQUIRED")
            assertNotNull(state(item).second)
            assertEquals(2, hooks.calls.size)

            // LOGIN_REPAIRED, and a successful sync, also end it.
            client.webhook("LOGIN_REPAIRED")
            assertEquals("connected" to null, state(item))
            s.sync.markStatus(item, ItemStatus.LoginRequired)
            assertEquals(3, hooks.calls.size)
            assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/$item/sync").status)
            assertEquals("connected" to null, state(item))
            // Connected -> connected and an unknown item are no-ops.
            assertEquals(ItemStatus.Connected, s.sync.markStatus(item, ItemStatus.Connected))
            assertNull(s.sync.markStatus(UUID.randomUUID(), ItemStatus.LoginRequired))
            assertEquals(3, hooks.calls.size)
        }
    }

    @Test fun `nothing but markStatus writes plaid_items status`() {
        val writes = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            Regex("""UPDATE plaid_items\b[\s\S]*?\bWHERE\b""").findAll(f.readText())
                .filter { Regex("""\bstatus\s*=""").containsMatchIn(it.value) }
                .map { "${f.name}: ${it.value.lines().first().trim()}" }
        }.toList()
        assertEquals(1, writes.size, "$writes")
        assertTrue(writes.single().startsWith("SyncService.kt: UPDATE plaid_items p"), "$writes")
    }

    @Test fun `V29 backfills broken items with silent rows and leaves connected ones alone`() {
        fun flyway(target: String? = null) = Flyway.configure().dataSource(TestDb.db.dataSource).locations("classpath:db/migration")
            .cleanDisabled(false).apply { if (target != null) target(target) }.load()
        flyway().clean()
        flyway("28").migrate()
        val (owner, broken, fine) = TestDb.db.txBlocking {
            val owner = one("INSERT INTO users (firebase_uid) VALUES ('dev-matt') RETURNING id") { it.getObject(1, UUID::class.java) }!!
            fun item(id: String, status: String) = one(
                "INSERT INTO plaid_items (user_id, plaid_item_id, access_token_enc, status) VALUES (?, ?, ?, ?) RETURNING id",
                owner, id, byteArrayOf(1), status,
            ) { it.getObject(1, UUID::class.java) }!!
            Triple(owner, item("item-broken", "login_required"), item("item-fine", "connected"))
        }
        flyway().migrate()

        assertNull(state(fine).second)
        val since = assertNotNull(state(broken).second)
        val rows = TestDb.db.txBlocking {
            query("SELECT person_id, event, ref_id, period, status FROM notification_log") {
                listOf(it.getObject(1, UUID::class.java).toString(), it.getString(2), it.getString(3), it.getString(4), it.getString(5))
            }
        }
        assertEquals(listOf(listOf(owner.toString(), "reauth", broken.toString(), NotificationPeriods.reauth(since), "silent")), rows)
        assertEquals(1, TestDb.db.txBlocking { one("SELECT count(*) FROM notification_settings WHERE person_id = ?", owner) { it.getInt(1) } })
        TestDb.reset()
    }
}
