package com.qualityspend

import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateLabelRequest
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class BillsTest {

    @Test fun `bill cards keep their order, imported entries win, and labeled transactions fill later months`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("x-dec", "City Power", 180.25, date = "2026-12-03"),
                    txn("x-nov", "City Power", 99.00, date = "2026-11-03"),
                ),
            )
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            val userId = s.db.tx { one("SELECT id FROM users WHERE firebase_uid = 'dev-matt'") { it.getObject("id", UUID::class.java) } }!!

            // What the import script writes: types in order, entries, the month's balance.
            val (electric, phone, mortgage) = s.db.tx {
                fun type(name: String, kind: String, pos: Int) =
                    one("INSERT INTO bill_types (user_id, name, kind, position) VALUES (?, ?, ?, ?) RETURNING id", userId, name, kind, pos) { it.getObject("id", UUID::class.java) }!!
                val e = type("Electric", "bill", 0)
                val p = type("Phone", "bill", 1)
                val m = type("Mortgage holdout", "withholding", 0)
                fun entry(t: UUID, month: String, cents: Long, payee: String? = null) =
                    update("INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid) VALUES (?, ?, ?, ?, true)", t, LocalDate.parse("$month-01"), cents, payee)
                entry(e, "2026-11", 14210, "City Power")
                entry(p, "2026-10", 0, "Verizon")
                entry(p, "2026-11", 15500, "AT&T")
                entry(m, "2026-11", 85000)
                update("INSERT INTO bill_months (user_id, month, balance_before_cents) VALUES (?, ?, ?)", userId, LocalDate.parse("2026-11-01"), 460000)
                Triple(e, p, m)
            }

            // Tie Electric to a label and label both power payments.
            val label: LabelDto = matt.post("/v1/labels") { setBody(CreateLabelRequest("Bill: Electric")) }.body()
            assertEquals("Bill: Electric", matt.patch("/v1/bill-types/$electric") { setBody(BillTypeUpdate(labelId = label.id)) }.body<com.qualityspend.shared.api.BillCardDto>().labelName)
            for (t in matt.get("/v1/transactions").body<TransactionPage>().items) {
                matt.patch("/v1/transactions/${t.id}") { setBody(TransactionUpdate(labelIds = listOf(label.id))) }
            }

            // November: the imported entry wins over the labeled $99 payment; bills first, then withholding.
            val nov: BillMonthDto = matt.get("/v1/bills/2026-11").body()
            assertEquals(listOf("Electric", "Phone", "Mortgage holdout"), nov.cards.map { it.name })
            assertEquals(14210L to "entry", nov.cards[0].amountCents to nov.cards[0].source)
            assertEquals("AT&T", nov.cards[1].payee)
            assertEquals(460000L, nov.balanceBeforeCents)

            // December: no entries, so Electric comes from its label; Phone and Mortgage keep their places, empty.
            val dec: BillMonthDto = matt.get("/v1/bills/2026-12").body()
            assertEquals(listOf("Electric", "Phone", "Mortgage holdout"), dec.cards.map { it.name })
            assertEquals(Triple(18025L, "label", "City Power"), Triple(dec.cards[0].amountCents, dec.cards[0].source, dec.cards[0].payee))
            assertEquals(null, dec.cards[1].amountCents)
            assertEquals(null, dec.balanceBeforeCents)
            // A month with nothing before or in it shows no cards.
            assertEquals(0, matt.get("/v1/bills/2027-06").body<BillMonthDto>().cards.size)

            // History: 12 months ending at the one asked for; the payee follows the month.
            val history: List<BillPointDto> = matt.get("/v1/bill-types/$phone/history?month=2026-11").body()
            assertEquals(12, history.size)
            assertEquals("2025-12", history.first().month)
            assertEquals(listOf(0L to "Verizon", 15500L to "AT&T"), history.takeLast(2).map { it.amountCents to it.payee })

            // Someone else's bill types and labels: 404.
            val ana = clientFor("ana")
            assertEquals(HttpStatusCode.NotFound, ana.get("/v1/bill-types/$mortgage/history?month=2026-11").status)
            val anaLabel: LabelDto = ana.post("/v1/labels") { setBody(CreateLabelRequest("Mine")) }.body()
            assertEquals(HttpStatusCode.NotFound, matt.patch("/v1/bill-types/$electric") { setBody(BillTypeUpdate(labelId = anaLabel.id)) }.status)
            assertEquals(0, ana.get("/v1/bills/2026-11").body<BillMonthDto>().cards.size)
        }
    }
}
