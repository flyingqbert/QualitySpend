package com.qualityspend

import com.qualityspend.crypto.AesGcmTokenCipher
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.TransactionsSyncResponse
import com.qualityspend.service.Categorizer
import com.qualityspend.service.SavingsJob
import com.qualityspend.service.SyncService
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.RuleDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.testKey
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncConcurrencyTest {

    private suspend fun HttpClient.txns(): List<TransactionDto> = get("/v1/transactions").body<TransactionPage>().items
    private suspend fun HttpClient.categoryId(name: String) = get("/v1/categories").body<List<CategoryDto>>().first { it.name == name }.id

    /** Links BCU without syncing (the test scheduler only records) and returns the item id. */
    private suspend fun HttpClient.link(): UUID =
        UUID.fromString(post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body<ConnectionDto>().id)

    /** A second "server instance": its own SyncService (own in-process mutex) on the same database. */
    private fun otherInstance(plaid: PlaidApi) =
        SyncService(TestDb.db, plaid, AesGcmTokenCipher(testKey), Categorizer(), SavingsJob(TestDb.db))

    /**
     * Plaid where the first-page call (cursor null) waits until [callers] syncs have all fetched, so they race
     * with the same stale cursor. Later cursors get an empty page.
     */
    private class RacingPlaid(private val fake: FakePlaid, private val callers: Int) : PlaidApi by fake {
        private val arrived = AtomicInteger()
        private val allArrived = CompletableDeferred<Unit>()
        val cursors = java.util.Collections.synchronizedList(mutableListOf<String?>())

        override suspend fun syncTransactions(accessToken: String, cursor: String?, count: Int): TransactionsSyncResponse {
            cursors += cursor
            if (cursor != null) return TransactionsSyncResponse(emptyList(), emptyList(), emptyList(), cursor, false)
            if (arrived.incrementAndGet() >= callers) allArrived.complete(Unit)
            withTimeout(10_000) { allArrived.await() }
            return TransactionsSyncResponse(listOf(txn("t1", "Chipotle", 12.5)), emptyList(), emptyList(), "c1", false)
        }
    }

    @Test fun `two instances syncing one item at once apply its pages once`() {
        val fake = FakePlaid()
        apiTest(fake) { services ->
            val itemId = clientFor("matt").link()
            val plaid = RacingPlaid(fake, callers = 2)
            val results = coroutineScope {
                listOf(otherInstance(plaid), otherInstance(plaid)).map { s -> async(Dispatchers.IO) { s.sync(itemId) } }.awaitAll()
            }
            // One applied the page; the other found the cursor moved, re-fetched from it and got nothing new.
            assertEquals(listOf(0, 1), results.map { it.added }.sorted())
            assertTrue("c1" in plaid.cursors)
            assertEquals(1, clientFor("matt").txns().size)
            val stored = services.db.tx { one("SELECT sync_cursor FROM plaid_items WHERE id = ?", itemId) { it.getString("sync_cursor") } }
            assertEquals("c1", stored)
        }
    }

    @Test fun `a sync waits for the item's advisory lock`() {
        val fake = FakePlaid()
        apiTest(fake) { services ->
            val itemId = clientFor("matt").link()
            fake.page(added = listOf(txn("t1", "Chipotle", 12.5)))
            val holderLocked = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coroutineScope {
                // Another instance is mid-apply: it holds the item's lock in an open transaction.
                val holder = async(Dispatchers.IO) {
                    services.db.txBlocking {
                        one("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "plaid_item_sync:$itemId") { }
                        holderLocked.complete(Unit)
                        kotlinx.coroutines.runBlocking { release.await() }
                    }
                }
                holderLocked.await()
                val sync = async(Dispatchers.IO) { services.sync.sync(itemId) }
                delay(500)
                assertFalse(sync.isCompleted, "sync must wait for the lock")
                release.complete(Unit)
                holder.await()
                assertEquals(1, withTimeout(10_000) { sync.await() }.added)
            }
        }
    }

    @Test fun `batched rule writes, reorder and removals behave as before`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val a: LabelDto = matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Car") }) }.body()
            val b: LabelDto = matt.post("/v1/labels") { setBody(buildJsonObject { put("name", "Fuel") }) }.body()
            plaid.page(
                added = listOf(
                    txn("h1", "Holiday Station", 41.07),
                    txn("h2", "Holiday Station", 38.00, date = "2026-11-10"),
                    txn("h3", "Holiday Station", 20.00, date = "2026-11-11"),
                    txn("c1", "Chipotle", 12.50, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                ),
            )
            val item = matt.link()
            matt.post("/v1/connections/$item/sync")

            // A hand-picked category is never touched by rules.
            val manual = matt.txns().first { it.amountCents == 2000L }
            val household = matt.categoryId("Household")
            matt.patch("/v1/transactions/${manual.id}") { setBody(TransactionUpdate(categoryId = household)) }

            val gas = matt.categoryId("Gas & transit")
            val created = matt.post("/v1/rules") {
                setBody(
                    buildJsonObject {
                        put("field", "merchant"); put("op", "contains"); put("value", "Holiday"); put("categoryId", gas)
                        putJsonArray("labelIds") { add(a.id); add(b.id) }
                    },
                )
            }
            assertEquals(HttpStatusCode.Created, created.status)
            val dining = matt.categoryId("Dining out")
            matt.post("/v1/rules") {
                setBody(buildJsonObject { put("field", "merchant"); put("op", "is"); put("value", "Chipotle"); put("categoryId", dining) })
            }
            val rules: List<RuleDto> = matt.get("/v1/rules").body()
            assertEquals(setOf(a.id, b.id), rules.first { it.value == "Holiday" }.labelIds.toSet())

            val first: JsonObject = matt.post("/v1/rules/apply").body()
            assertEquals(3, first["matched"]!!.jsonPrimitive.int)
            assertEquals(3, first["updated"]!!.jsonPrimitive.int)
            val after = matt.txns()
            after.filter { it.merchant == "Holiday Station" && it.amountCents != 2000L }.forEach {
                assertEquals(gas, it.categoryId)
                assertEquals(setOf(a.id, b.id), it.labelIds.toSet())
                assertFalse(it.needsReview)
            }
            val kept = after.first { it.amountCents == 2000L }
            assertEquals(household, kept.categoryId)
            assertEquals("manual", kept.categorySource)
            assertTrue(kept.labelIds.isEmpty())

            // Nothing left to change: labels already there don't count as updates.
            val again: JsonObject = matt.post("/v1/rules/apply").body()
            assertEquals(3, again["matched"]!!.jsonPrimitive.int)
            assertEquals(0, again["updated"]!!.jsonPrimitive.int)

            // Reorder in one statement.
            val reversed = rules.sortedBy { it.position }.map { it.id }.reversed()
            val reorder = matt.post("/v1/rules/reorder") { setBody(buildJsonObject { putJsonArray("ids") { reversed.forEach { add(it) } } }) }
            assertEquals(HttpStatusCode.NoContent, reorder.status)
            assertEquals(reversed, matt.get("/v1/rules").body<List<RuleDto>>().sortedBy { it.position }.map { it.id })

            // Several removals in one sync.
            plaid.page(removed = listOf("h1", "c1", "never-seen"))
            matt.post("/v1/connections/$item/sync")
            assertEquals(setOf(3800L, 2000L), matt.txns().map { it.amountCents }.toSet())
        }
    }

    @Test fun `dev routes are not registered without dev sign-in`() {
        TestDb.reset()
        val services = Services(
            db = TestDb.db, plaid = FakePlaid(), cipher = AesGcmTokenCipher(testKey), plaidWebhookUrl = null,
            verifyWebhooks = false, firebaseProjectId = "qualityspend-test", devAuthEnabled = false, corsOrigins = emptyList(),
            schedulerFactory = { com.qualityspend.support.RecordingScheduler() },
            pushSender = com.qualityspend.support.RecordingPushSender(),
        )
        io.ktor.server.testing.testApplication {
            application { module(services) }
            assertEquals(HttpStatusCode.NotFound, client.post("/v1/dev/reset").status)
            assertEquals(HttpStatusCode.NotFound, client.post("/v1/dev/notifications/test").status)
        }
    }
}
