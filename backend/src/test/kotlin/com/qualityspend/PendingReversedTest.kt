package com.qualityspend

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** "Pending charges come in reversed" (V23): BCU's Visa reports pending charges negative. */
class PendingReversedTest {
    @Test fun `the switch flips stored pending charges, later pending syncs, and a post replaces them with no review`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("tgt-p", "Target", -9.96, pending = true),
                    txn("cost", "Costco", 50.00), // posted: never flipped
                ),
            )
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            val account = s.db.tx { one("SELECT id FROM accounts WHERE plaid_account_id = 'acc-bcu'") { it.getString("id") } }!!
            suspend fun amounts() = matt.get("/v1/transactions").body<TransactionPage>().items.associate { it.merchant to it.amountCents }
            assertEquals(mapOf("Target" to -996L, "Costco" to 5000L), amounts())

            // On: the stored pending charge flips; the posted one doesn't. A repeat changes nothing.
            val dto: AccountDto = matt.patch("/v1/accounts/$account") { setBody(AccountUpdate(pendingReversed = true)) }.body()
            assertEquals(true, dto.pendingReversed)
            matt.patch("/v1/accounts/$account") { setBody(AccountUpdate(pendingReversed = true)) }
            assertEquals(mapOf("Target" to 996L, "Costco" to 5000L), amounts())

            // A new pending charge comes in flipped.
            plaid.page(added = listOf(txn("hy-p", "Hy-Vee", -18.41, pending = true)))
            matt.post("/v1/connections/${item.id}/sync")
            assertEquals(1841L, amounts()["Hy-Vee"])

            // Target posts at the same amount (correct sign): it replaces the pending row without asking for a review
            // over a "changed" amount, and the breadcrumb keeps the amount as Plaid sent it.
            val pendingTarget = matt.get("/v1/transactions").body<TransactionPage>().items.single { it.merchant == "Target" }
            matt.patch("/v1/transactions/${pendingTarget.id}") { setBody(com.qualityspend.shared.api.TransactionUpdate(reviewed = true)) }
            plaid.page(added = listOf(txn("tgt", "Target", 9.96, pendingId = "tgt-p")), removed = listOf("tgt-p"))
            matt.post("/v1/connections/${item.id}/sync")
            val posted = matt.get("/v1/transactions").body<TransactionPage>().items.single { it.merchant == "Target" }
            assertEquals(996L, posted.amountCents)
            assertFalse(posted.needsReview)
            assertEquals(-996L, s.db.tx { one("SELECT pending_amount_cents FROM transactions WHERE plaid_txn_id = 'tgt'") { it.getLong(1) } })

            // Off again: the remaining pending charge flips back.
            matt.patch("/v1/accounts/$account") { setBody(AccountUpdate(pendingReversed = false)) }
            assertEquals(-1841L, amounts()["Hy-Vee"])
        }
    }
}
