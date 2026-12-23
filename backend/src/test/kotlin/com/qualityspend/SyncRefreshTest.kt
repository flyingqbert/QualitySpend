package com.qualityspend

import com.qualityspend.plaid.PlaidException
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sync now asks Plaid to check the bank (/transactions/refresh), and every sync records when Plaid last did. */
class SyncRefreshTest {
    private suspend fun HttpClient.link(): ConnectionDto =
        post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()

    private suspend fun HttpClient.syncNow(id: String): SyncResultDto = post("/v1/connections/$id/sync").let {
        assertEquals(HttpStatusCode.OK, it.status); it.body()
    }

    @Test fun `a sync stores when Plaid last checked the bank, and keeps it when Plaid doesn't say`() {
        val plaid = FakePlaid().apply { bankCheckedAt = "2026-12-23T05:55:00Z" }
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            assertNull(bank.bankCheckedAt)
            matt.syncNow(bank.id)
            val listed: List<ConnectionDto> = matt.get("/v1/connections").body()
            assertEquals("2026-12-23T05:55:00Z", listed.single().bankCheckedAt)

            plaid.bankCheckedAt = null
            matt.syncNow(bank.id)
            plaid.itemGetError = RuntimeException("Plaid down")
            matt.syncNow(bank.id) // /item/get failing never fails the sync
            val again: List<ConnectionDto> = matt.get("/v1/connections").body()
            assertEquals("2026-12-23T05:55:00Z", again.single().bankCheckedAt)
        }
    }

    @Test fun `Sync now asks Plaid to refresh, at most once every 10 minutes per bank`() {
        val plaid = FakePlaid().apply { refreshError = null }
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            val bank = matt.link()
            assertTrue(matt.syncNow(bank.id).refreshing)
            assertTrue(matt.syncNow(bank.id).refreshing) // still in flight: no second call
            assertEquals(1, plaid.refreshCalls.size)
        }
    }

    @Test fun `where Plaid refuses refresh, Sync now still syncs and stops asking`() {
        val plaid = FakePlaid() // refused like the Trial plan
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            assertEquals(SyncResultDto(0, 0, 0, refreshing = false), matt.syncNow(bank.id))
            matt.syncNow(bank.id)
            assertEquals(1, plaid.refreshCalls.size)
        }
    }

    @Test fun `a refresh that fails for another reason doesn't fail Sync now, and is tried again next time`() {
        val plaid = FakePlaid().apply { refreshError = PlaidException(429, "RATE_LIMIT_EXCEEDED", "RATE_LIMIT", "slow down") }
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            assertFalse(matt.syncNow(bank.id).refreshing)
            plaid.refreshError = null
            assertTrue(matt.syncNow(bank.id).refreshing)
            assertEquals(2, plaid.refreshCalls.size)
        }
    }

    @Test fun `a bank needing re-auth isn't refreshed`() {
        val plaid = FakePlaid().apply { refreshError = null }
        apiTest(plaid) { _ ->
            val matt = clientFor("matt")
            val bank = matt.link()
            TestDb.db.tx { update("UPDATE plaid_items SET status = 'login_required'") }
            plaid.syncError = PlaidException(400, "ITEM_ERROR", "ITEM_LOGIN_REQUIRED", "sign in")
            assertEquals(HttpStatusCode.Conflict, matt.post("/v1/connections/${bank.id}/sync").status)
            assertEquals(0, plaid.refreshCalls.size)
        }
    }
}
