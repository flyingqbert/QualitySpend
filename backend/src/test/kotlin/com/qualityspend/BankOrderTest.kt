package com.qualityspend

import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/** V25: the list matches the bank's: purchase dates, and the bank's order within a day. */
class BankOrderTest {
    private suspend fun HttpClient.page(q: String = ""): TransactionPage = get("/v1/transactions$q").body()
    private suspend fun HttpClient.merchants(q: String = "") = page(q).items.map { it.merchant }
    private suspend fun HttpClient.link(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return item
    }

    @Test fun `a posted charge shows on the day of the purchase, and a day keeps Plaid's order`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(
                // In the bank's order, as Plaid sends them.
                added = listOf(
                    txn("a", "Apple", 16.27, date = "2026-11-24", authorized = "2026-11-23"),
                    txn("r", "Rvt Hrdt", 38.79, date = "2026-11-22"),
                    txn("c", "Chipotle", 5.53, date = "2026-11-23"),
                    txn("cub", "Cub Foods", 53.26, date = "2026-11-25", authorized = "2026-11-23"),
                    txn("n", "Nothing Bundt Cakes", 8.00, date = "2026-11-23"),
                ),
            )
            val item = matt.link()
            assertEquals(listOf("Apple", "Chipotle", "Cub Foods", "Nothing Bundt Cakes", "Rvt Hrdt"), matt.merchants())
            assertEquals("2026-11-23", matt.page().items.single { it.merchant == "Cub Foods" }.date)

            // The next sync's charges on the same day follow the earlier ones, in their own order.
            plaid.page(added = listOf(txn("b", "Bruegger's Bagels", 45.76, date = "2026-11-23"), txn("d", "Dunkin'", 43.38, date = "2026-11-23")))
            matt.post("/v1/connections/${item.id}/sync")
            assertEquals(listOf("Apple", "Chipotle", "Cub Foods", "Nothing Bundt Cakes", "Bruegger's Bagels", "Dunkin'"), matt.merchants().take(6))

            // Paging (2 a page) walks the same order with no repeats or gaps.
            val seen = mutableListOf<String>()
            var cursor: String? = null
            do {
                val p = matt.page("?limit=2" + (cursor?.let { "&cursor=$it" } ?: ""))
                seen += p.items.map { it.merchant }
                cursor = p.nextCursor
            } while (cursor != null)
            assertEquals(matt.merchants(), seen)
            // Other sorts still page through everything once.
            val byAmount = mutableListOf<String>()
            cursor = null
            do {
                val p = matt.page("?limit=3&sort=amount" + (cursor?.let { "&cursor=$it" } ?: ""))
                byAmount += p.items.map { it.merchant }
                cursor = p.nextCursor
            } while (cursor != null)
            assertEquals(7, byAmount.toSet().size)
            assertEquals(7, byAmount.size)
        }
    }

    @Test fun `a page cursor from before V25 carries on from the next day`() {
        val plaid = FakePlaid()
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("z", "Day 1", 1.0, date = "2026-11-01"), txn("y", "Day 2", 1.0, date = "2026-11-02"), txn("x", "Day 3", 1.0, date = "2026-11-03")))
            matt.link()
            val day3 = matt.page().items.first()
            val old = Base64.getUrlEncoder().withoutPadding().encodeToString("${day3.date}|${day3.id}".toByteArray())
            assertEquals(listOf("Day 2", "Day 1"), matt.merchants("?cursor=$old"))
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?cursor=nonsense").status)
        }
    }

    @Test fun `a bank linked before V25 re-reads its history once, changing only dates and order`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("c", "Chipotle", 5.53, date = "2026-11-23"), txn("a", "Apple", 16.27, date = "2026-11-24")))
            val item = matt.link()
            val apple = matt.page().items.single { it.merchant == "Apple" }
            val other = matt.get("/v1/categories").body<List<CategoryDto>>().first()
            matt.patch("/v1/transactions/${apple.id}") { setBody(TransactionUpdate(categoryId = other.id, note = "case")) }
            // As stored before V25: no purchase date, no order.
            s.db.tx {
                update("UPDATE transactions SET bank_order = 0, posted_date = NULL")
                update("UPDATE plaid_items SET dates_backfilled = false")
            }

            // Plaid sends the whole history again (from no cursor), now with purchase dates, plus one new charge.
            plaid.page(
                added = listOf(
                    txn("c", "Chipotle", 5.53, date = "2026-11-23"),
                    txn("a", "Apple", 99.99, date = "2026-11-24", authorized = "2026-11-23", primary = "TRAVEL"),
                    txn("n", "Nothing Bundt Cakes", 8.00, date = "2026-11-25"),
                ),
            )
            val before = plaid.syncCursors.size
            val result: SyncResultDto = matt.post("/v1/connections/${item.id}/sync").body()
            assertEquals(1, result.added) // only Nothing Bundt Cakes is new
            assertEquals(listOf<String?>(null), plaid.syncCursors.drop(before))
            assertEquals(listOf("Nothing Bundt Cakes", "Chipotle", "Apple"), matt.merchants())
            val after: TransactionDto = matt.get("/v1/transactions/${apple.id}").body()
            assertEquals("2026-11-23", after.date)
            assertEquals(apple.amountCents, after.amountCents)
            assertEquals(other.id, after.categoryId)
            assertEquals("case", after.note)
            val posted = s.db.tx { one("SELECT posted_date FROM transactions WHERE id = ?", UUID.fromString(apple.id)) { it.getString("posted_date") } }
            assertEquals("2026-11-24", posted)

            // Once: the next sync carries on from the saved cursor.
            plaid.page()
            matt.post("/v1/connections/${item.id}/sync")
            assertEquals(true, plaid.syncCursors.last() != null)
        }
    }
}
