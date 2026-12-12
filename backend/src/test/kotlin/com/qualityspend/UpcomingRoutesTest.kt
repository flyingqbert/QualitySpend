package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.service.RecurringDetector
import com.qualityspend.shared.api.UpcomingDismissResult
import com.qualityspend.shared.api.UpcomingListDto
import com.qualityspend.service.UpcomingService
import com.qualityspend.service.rekeyRecurringDismissals
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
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
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** design/upcoming-expenses/plan.md §7 routes, over the real app with a fake Plaid. The server's date is 2026-12-11. */
class UpcomingRoutesTest {
    private val clock = TestClock().apply { set("2026-12-11T12:00:00Z") }

    private fun monthly(prefix: String, merchant: String, cents: Double, day: Int, account: String = "acc-bcu") =
        listOf(9, 10, 11).map { m -> txn("$prefix-$m", merchant, cents, date = "2026-%02d-%02d".format(m, day), account = account) }

    private suspend fun HttpClient.link(plaid: FakePlaid): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        assertEquals(HttpStatusCode.OK, post("/v1/connections/${item.id}/sync").status)
        return item
    }

    private suspend fun HttpClient.upcoming(today: String? = null): UpcomingListDto =
        get("/v1/upcoming" + (today?.let { "?today=$it" } ?: "")).body()

    private suspend fun HttpClient.txns(search: String): List<TransactionDto> =
        get("/v1/transactions?search=$search&limit=200").body<TransactionPage>().items

    private suspend fun HttpClient.recurringLabel(): LabelDto = get("/v1/labels").body<List<LabelDto>>().single { it.name == "Recurring" }

    private suspend fun HttpClient.dismiss(id: String) = post("/v1/upcoming/$id/dismiss")
    private suspend fun HttpClient.restore(id: String) = post("/v1/upcoming/$id/restore")

    private fun ownerId(s: Services, user: String): UUID =
        s.db.txBlocking { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject("id", UUID::class.java) } }!!

    @Test fun `lists from Overview charges only, and charges uses the same filter`() {
        val plaid = FakePlaid().apply {
            accounts = listOf(
                PlaidAccount("acc-bcu", "BCU Visa", null, "4417", "credit", "credit card"),
                PlaidAccount("acc-hidden", "Old card", null, "1111", "credit", "credit card"),
                PlaidAccount("acc-off", "Work card", null, "2222", "credit", "credit card"),
            )
            page(
                added = monthly("nf", "Netflix", 15.49, 15) + monthly("hulu", "Hulu", 17.99, 20, "acc-hidden") +
                    monthly("sp", "Spotify", 11.99, 3, "acc-off") + monthly("x", "Xcel Energy", 84.00, 17),
            )
        }
        apiTest(plaid, clock = clock) { s ->
            val matt = clientFor("matt")
            val item = matt.link(plaid)
            val owner = ownerId(s, "matt")
            val accounts = item.accounts.associateBy { it.name }
            // Hidden account; account not counted on Overview; Xcel's rows excluded (not spending).
            matt.patch("/v1/accounts/${accounts.getValue("Old card").id}") { setBody(com.qualityspend.shared.api.AccountUpdate(shown = false)) }
            matt.patch("/v1/accounts/${accounts.getValue("Work card").id}") { setBody(com.qualityspend.shared.api.AccountUpdate(inOverview = false)) }
            matt.txns("Xcel").forEach { matt.patch("/v1/transactions/${it.id}") { setBody(TransactionUpdate(excluded = true)) } }
            // Spotify is labeled (the tagger reads every shown account) but Upcoming never sees it.
            assertTrue(matt.txns("Spotify").all { matt.recurringLabel().id in it.labelIds })

            val list = matt.upcoming("2026-12-11")
            assertEquals("2026-12-11", list.today)
            assertEquals(30, list.horizonDays)
            val nf = list.items.single()
            assertEquals("Netflix", nf.merchant)
            assertEquals(UpcomingService.seriesId(owner, "netflix"), nf.id)
            assertEquals(listOf("upcoming", "next30", "monthly", "2026-12-15", "single", "detected"), listOf(nf.status, nf.section, nf.cadence, nf.expectedOn, nf.dateKind, nf.source))
            assertEquals(1_549L, nf.usualCents)
            assertTrue(nf.onCard)
            assertEquals(1_549L, list.totalCents)

            val charges: List<TransactionDto> = matt.get("/v1/upcoming/${nf.id}/charges?today=2026-12-11").body()
            assertEquals(listOf("2026-11-15", "2026-10-15", "2026-09-15"), charges.map { it.date })
            for (key in listOf("spotify", "hulu", "xcel energy")) {
                assertEquals(HttpStatusCode.NotFound, matt.get("/v1/upcoming/${UpcomingService.seriesId(owner, key)}/charges").status, key)
            }

            // Gone (late past its grace) at the server's own date: off the list, and charges is a 404.
            clock.set("2027-02-01T12:00:00Z")
            assertTrue(matt.upcoming().items.isEmpty())
            assertEquals(HttpStatusCode.NotFound, matt.get("/v1/upcoming/${nf.id}/charges").status)
        }
    }

    @Test fun `today - the client's date within 2 days is used, anything else falls back to the server's`() {
        apiTest(clock = clock) { _ ->
            val matt = clientFor("matt")
            assertEquals("2026-12-11", matt.upcoming().today)
            assertEquals("2026-12-13", matt.upcoming("2026-12-13").today)
            assertEquals("2026-12-09", matt.upcoming("2026-12-09").today)
            assertEquals("2026-12-11", matt.upcoming("2026-12-14").today)
            assertEquals("2026-12-11", matt.upcoming("2026-12-08").today)
            assertEquals("2026-12-11", matt.upcoming("12/12/2026").today)
            assertEquals("2026-12-11", matt.upcoming("2026-13-01").today)
            assertEquals(0L, matt.upcoming().totalCents)
        }
    }

    @Test fun `a family member reads and hides the owner's series, others get 404, dismiss and restore are idempotent`() {
        val plaid = FakePlaid().apply { page(added = monthly("nf", "Netflix", 15.49, 15)) }
        apiTest(plaid, clock = clock) { s ->
            val matt = clientFor("matt")
            matt.link(plaid)
            val kim = clientFor("kim")
            kim.get("/v1/me")
            val invite: CreatedInviteDto = matt.post("/v1/family/invites") { setBody(CreateInviteRequest("kim@example.dev")) }.body()
            assertEquals(HttpStatusCode.OK, kim.post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
            val ana = clientFor("ana")

            val id = kim.upcoming().items.single().id
            assertEquals(UpcomingService.seriesId(ownerId(s, "matt"), "netflix"), id)
            assertTrue(ana.upcoming().items.isEmpty())
            for (r in listOf(ana.get("/v1/upcoming/$id/charges"), ana.dismiss(id), ana.restore(id))) assertEquals(HttpStatusCode.NotFound, r.status)
            for (r in listOf(matt.get("/v1/upcoming/s_AAAAAAAAAAAAAAAA/charges"), matt.dismiss("s_AAAAAAAAAAAAAAAA"), matt.restore("nope"))) {
                assertEquals(HttpStatusCode.NotFound, r.status)
            }

            // Kim hides it (twice: a no-op), stored for the owner, by Kim.
            assertEquals(UpcomingDismissResult(id, true), kim.dismiss(id).body<UpcomingDismissResult>())
            assertEquals(UpcomingDismissResult(id, true), kim.dismiss(id).body<UpcomingDismissResult>())
            val stored = s.db.txBlocking {
                query("SELECT owner_id, dismissed_by, merchant FROM recurring_dismissals") {
                    Triple(it.getObject("owner_id", UUID::class.java), it.getObject("dismissed_by", UUID::class.java), it.getString("merchant"))
                }
            }
            assertEquals(listOf(Triple(ownerId(s, "matt"), ownerId(s, "kim"), "Netflix")), stored)
            val hidden = matt.upcoming()
            assertTrue(hidden.items.isEmpty())
            assertEquals(listOf(id to "Netflix"), hidden.dismissed.map { it.id to it.merchant })
            // A hidden merchant's charges still open.
            assertEquals(3, matt.get("/v1/upcoming/$id/charges").body<List<TransactionDto>>().size)

            // Matt brings it back; Kim's Undo afterwards is a no-op 200.
            assertEquals(UpcomingDismissResult(id, false), matt.restore(id).body<UpcomingDismissResult>())
            val undo = kim.restore(id)
            assertEquals(HttpStatusCode.OK, undo.status)
            assertEquals(UpcomingDismissResult(id, false), undo.body<UpcomingDismissResult>())
            assertEquals(listOf(id), matt.upcoming().items.map { it.id })
            assertTrue(matt.upcoming().dismissed.isEmpty())
        }
    }

    @Test fun `the tagger skips a hidden merchant and labels what it missed after restore`() {
        val plaid = FakePlaid().apply { page(added = monthly("nf", "Netflix", 15.49, 15)) }
        apiTest(plaid, clock = clock) { _ ->
            val matt = clientFor("matt")
            val item = matt.link(plaid)
            val recurring = matt.recurringLabel().id
            val id = matt.upcoming().items.single().id
            matt.dismiss(id)

            plaid.page(added = listOf(txn("nf-12", "Netflix", 15.49, date = "2026-12-15")))
            matt.post("/v1/connections/${item.id}/sync")
            fun List<TransactionDto>.dec() = single { it.date == "2026-12-15" }
            assertTrue(recurring !in matt.txns("Netflix").dec().labelIds)

            matt.restore(id)
            assertTrue(recurring in matt.txns("Netflix").dec().labelIds)
        }
    }

    @Test fun `labeling a hidden merchant Recurring by hand brings it back, removing every label drops it without a dismissal`() {
        val plaid = FakePlaid().apply { page(added = monthly("nf", "Netflix", 15.49, 15)) }
        apiTest(plaid, clock = clock) { s ->
            val matt = clientFor("matt")
            matt.link(plaid)
            val recurring = matt.recurringLabel().id
            val other: LabelDto = matt.post("/v1/labels") { setBody(com.qualityspend.shared.api.CreateLabelRequest("Kids")) }.body()
            val id = matt.upcoming().items.single().id
            val nov = matt.txns("Netflix").single { it.date == "2026-11-15" }
            fun dismissals() = s.db.txBlocking { one("SELECT count(*) AS n FROM recurring_dismissals") { it.getInt("n") } }

            // Editing other labels while Recurring stays on doesn't bring it back.
            matt.dismiss(id)
            matt.patch("/v1/transactions/${nov.id}") { setBody(TransactionUpdate(labelIds = listOf(recurring, other.id))) }
            assertEquals(1, dismissals())
            // Off and on again by hand (PATCH): back.
            matt.patch("/v1/transactions/${nov.id}") { setBody(TransactionUpdate(labelIds = listOf(other.id))) }
            matt.patch("/v1/transactions/${nov.id}") { setBody(TransactionUpdate(labelIds = listOf(recurring))) }
            assertEquals(0, dismissals())
            assertEquals(listOf(id), matt.upcoming().items.map { it.id })

            // The same through bulk add-label.
            matt.dismiss(id)
            matt.post("/v1/transactions/bulk") { setBody(BulkTransactionUpdate(ids = listOf(nov.id), removeLabelIds = listOf(recurring))) }
            assertEquals(1, dismissals())
            matt.post("/v1/transactions/bulk") { setBody(BulkTransactionUpdate(ids = listOf(nov.id), addLabelIds = listOf(recurring))) }
            assertEquals(0, dismissals())

            // Removing the Recurring label from every charge: no longer listed, and nothing stored.
            matt.txns("Netflix").forEach { matt.patch("/v1/transactions/${it.id}") { setBody(TransactionUpdate(labelIds = emptyList())) } }
            val list = matt.upcoming()
            assertTrue(list.items.isEmpty())
            assertTrue(list.dismissed.isEmpty())
            assertEquals(0, dismissals())
        }
    }

    @Test fun `stored keys match merchantKey, and a version bump re-keys them keeping the older of two that collapse`() {
        apiTest(clock = clock) { s ->
            clientFor("matt").get("/v1/me")
            val owner = ownerId(s, "matt")
            s.db.txBlocking {
                fun add(merchant: String, at: String) = update(
                    "INSERT INTO recurring_dismissals (owner_id, merchant_key, merchant, created_at) VALUES (?, ?, ?, ?::timestamptz)",
                    owner, RecurringDetector.merchantKey(merchant), merchant, at,
                )
                add("Trader Joe's #552", "2026-12-02T00:00:00Z")
                add("TRADER JOES", "2026-12-01T00:00:00Z")
                add("Netflix", "2026-12-03T00:00:00Z")
            }
            fun rows() = s.db.txBlocking {
                query("SELECT merchant_key, merchant, key_version, created_at FROM recurring_dismissals ORDER BY merchant_key") {
                    listOf(it.getString("merchant_key"), it.getString("merchant"), it.getInt("key_version"), it.getTimestamp("created_at").toInstant().toString())
                }
            }
            // At the current version nothing changes, and every key is merchantKey(merchant).
            assertEquals(0, s.db.txBlocking { rekeyRecurringDismissals() })
            rows().forEach { (key, merchant) -> assertEquals(RecurringDetector.merchantKey(merchant as String), key) }

            // A new normalization that drops apostrophes: the two Trader Joe's rows collapse; the older is kept.
            val v2 = RecurringDetector.MERCHANT_KEY_VERSION + 1
            val key: (String) -> String = { RecurringDetector.merchantKey(it).replace("'", "") }
            assertEquals(3, s.db.txBlocking { rekeyRecurringDismissals(v2, key) })
            assertEquals(
                listOf(
                    listOf("netflix", "Netflix", v2, "2026-12-03T00:00:00Z"),
                    listOf("trader joes", "TRADER JOES", v2, "2026-12-01T00:00:00Z"),
                ),
                rows(),
            )
            rows().forEach { (k, merchant) -> assertEquals(key(merchant as String), k) }
        }
    }
}
