package com.qualityspend

import kotlin.test.assertTrue
import io.ktor.client.request.put
import com.qualityspend.shared.api.BillBalanceUpdate
import com.qualityspend.shared.api.BillAmountUpdate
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
import io.ktor.client.request.delete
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

    @Test fun `withholding carries to the next month until it's set, and Balance before is the person's own`() {
        apiTest { s ->
            val matt = clientFor("matt")
            matt.get("/v1/me")
            val userId = s.db.tx { one("SELECT id FROM users WHERE firebase_uid = 'dev-matt'") { it.getObject("id", UUID::class.java) } }!!
            val (minimum, mortgage, spring) = s.db.tx {
                fun type(name: String, pos: Int) =
                    one("INSERT INTO bill_types (user_id, name, kind, position) VALUES (?, ?, 'withholding', ?) RETURNING id", userId, name, pos) { it.getObject("id", UUID::class.java) }!!
                fun entry(t: UUID, month: String, cents: Long) =
                    update("INSERT INTO bill_entries (type_id, month, amount_cents) VALUES (?, ?, ?)", t, LocalDate.parse("$month-01"), cents)
                val mn = type("Account Min Balance", 0); val mo = type("Mortgage holdout", 1); val sp = type("Spring ball", 2)
                // History: Spring ball only in October; each month has its own set.
                entry(mn, "2026-10", 20000); entry(mo, "2026-10", 80000); entry(sp, "2026-10", 170000)
                entry(mn, "2026-11", 20000); entry(mo, "2026-11", 85000)
                Triple(mn, mo, sp)
            }
            suspend fun month(m: String): BillMonthDto = matt.get("/v1/bills/$m").body()
            // November is history: Spring ball doesn't carry into it.
            assertEquals(listOf("Account Min Balance" to 20000L, "Mortgage holdout" to 85000L), month("2026-11").cards.filter { it.amountCents != null }.map { it.name to it.amountCents })
            // December and January show November's set until it's changed.
            assertEquals(listOf(20000L, 85000L), month("2027-01").cards.filter { it.amountCents != null }.map { it.amountCents })
            // Setting December's mortgage saves the whole set for December; January now carries December's.
            val dec: BillMonthDto = matt.put("/v1/bills/2026-12/types/$mortgage") { setBody(BillAmountUpdate(90000)) }.body()
            assertEquals(listOf("entry" to 20000L, "entry" to 90000L), dec.cards.filter { it.amountCents != null }.map { it.source to it.amountCents })
            assertEquals(listOf("carried" to 20000L, "carried" to 90000L), month("2027-01").cards.filter { it.amountCents != null }.map { it.source to it.amountCents })
            assertTrue(month("2026-12").cards.none { it.typeId == spring.toString() }) // not in the set: not shown
            assertEquals(HttpStatusCode.BadRequest, matt.put("/v1/bills/2026-12/types/$minimum") { setBody(BillAmountUpdate(-1)) }.status)

            // Balance before: the person's own number, per month; null clears it.
            assertEquals(null, month("2026-12").balanceBeforeCents)
            assertEquals(480000L, matt.put("/v1/bills/2026-12/balance") { setBody(BillBalanceUpdate(480000)) }.body<BillMonthDto>().balanceBeforeCents)
            assertEquals(null, month("2027-01").balanceBeforeCents) // doesn't carry
            assertEquals(null, matt.put("/v1/bills/2026-12/balance") { setBody(BillBalanceUpdate(null)) }.body<BillMonthDto>().balanceBeforeCents)

            // Withholding is set by hand, never from a label.
            val label: LabelDto = matt.post("/v1/labels") { setBody(CreateLabelRequest("Mortgage")) }.body()
            assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/bill-types/$mortgage") { setBody(BillTypeUpdate(labelId = label.id)) }.status)
        }
    }

    @Test fun `a typed bill amount holds until its labeled transaction posts, then can't be changed`() {
        val plaid = FakePlaid()
        apiTest(plaid) { s ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("p-1", "City Power", 175.40, date = "2026-12-04", pending = true)))
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            val userId = s.db.tx { one("SELECT id FROM users WHERE firebase_uid = 'dev-matt'") { it.getObject("id", UUID::class.java) } }!!
            val electric = s.db.tx {
                one("INSERT INTO bill_types (user_id, name, kind, position) VALUES (?, 'Electric', 'bill', 0) RETURNING id", userId) { it.getObject("id", UUID::class.java) }!!
            }
            val label: LabelDto = matt.post("/v1/labels") { setBody(CreateLabelRequest("Bill: Electric")) }.body()
            matt.patch("/v1/bill-types/$electric") { setBody(BillTypeUpdate(labelId = label.id)) }
            val pending = matt.get("/v1/transactions").body<TransactionPage>().items.single()
            matt.patch("/v1/transactions/${pending.id}") { setBody(TransactionUpdate(labelIds = listOf(label.id))) }
            suspend fun card() = matt.get("/v1/bills/2026-12").body<BillMonthDto>().cards.single()

            // Paying it: the typed amount shows (not paid), and a pending labeled charge doesn't replace it.
            matt.put("/v1/bills/2026-12/types/$electric") { setBody(BillAmountUpdate(17000)) }
            assertEquals(Triple(17000L, "manual", false), card().let { Triple(it.amountCents, it.source, it.paid) })
            // Removing it: the card is empty again; typing it back works.
            assertEquals(null, matt.delete("/v1/bills/2026-12/types/$electric").body<BillMonthDto>().cards.singleOrNull()?.amountCents)
            matt.put("/v1/bills/2026-12/types/$electric") { setBody(BillAmountUpdate(17000)) }

            // It posts: the card flips to the transaction, paid, and the amount can't be typed over.
            s.db.tx { update("UPDATE transactions SET pending = false WHERE id = ?", UUID.fromString(pending.id)) }
            assertEquals(Triple(17540L, "label", true), card().let { Triple(it.amountCents, it.source, it.paid) })
            assertEquals(HttpStatusCode.BadRequest, matt.put("/v1/bills/2026-12/types/$electric") { setBody(BillAmountUpdate(18000)) }.status)
        }
    }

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

            // December: no entries, so Electric comes from its label, Phone keeps its place empty, and Mortgage carries November's.
            val dec: BillMonthDto = matt.get("/v1/bills/2026-12").body()
            assertEquals(listOf("Electric", "Phone", "Mortgage holdout"), dec.cards.map { it.name })
            assertEquals(Triple(18025L, "label", "City Power"), Triple(dec.cards[0].amountCents, dec.cards[0].source, dec.cards[0].payee))
            assertEquals(null, dec.cards[1].amountCents)
            assertEquals(85000L to "carried", dec.cards[2].amountCents to dec.cards[2].source)
            assertEquals(null, dec.balanceBeforeCents)
            // Months later: bills without an amount drop off; withholding keeps carrying until it's changed.
            assertEquals(listOf("Mortgage holdout" to "carried"), matt.get("/v1/bills/2027-06").body<BillMonthDto>().cards.map { it.name to it.source })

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
