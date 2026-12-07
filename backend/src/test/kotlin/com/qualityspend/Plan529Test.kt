package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** design/529-projection/projection.md §7.3 and §9.4: the 529 plan on PATCH /v1/accounts/{id} and GET /v1/connections. */
class Plan529Test {
    /** Today is November 2026 (UTC): draw starts 2016-10 … 2066-12 are allowed (the range plus a month of slack). */
    private val clock = TestClock()
    private val plan = Plan529Dto(600, 25_000, "2031-08", 4)

    private fun plaid() = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card", PlaidBalances(412.38, 4587.62, 5000.0)),
            PlaidAccount("acc-529", "Kids 529", null, "5521", "investment", "529", PlaidBalances(32410.0, null, null)),
        )
    }

    private suspend fun HttpClient.link(token: String = "pub1"): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest(token, institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return item
    }

    private suspend fun HttpClient.accounts(): Map<String, AccountDto> =
        get("/v1/connections").body<List<ConnectionDto>>().flatMap { it.accounts }.associateBy { it.name }

    private suspend fun HttpClient.patchAccount(id: String, u: AccountUpdate): HttpResponse = patch("/v1/accounts/$id") { setBody(u) }

    private suspend fun HttpClient.join(owner: HttpClient, email: String) {
        val invite: CreatedInviteDto = owner.post("/v1/family/invites") { setBody(CreateInviteRequest(email)) }.body()
        assertEquals(HttpStatusCode.OK, post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
    }

    private fun planRows(): Int = kotlinx.coroutines.runBlocking {
        TestDb.db.tx { one("SELECT count(*) FROM account_529_plans") { it.getInt(1) }!! }
    }

    private suspend fun HttpResponse.error(): ErrorResponse = body()

    @Test fun `save, read, replace and clear a plan`() = apiTest(plaid(), clock = clock) { _ ->
        val matt = clientFor("matt")
        matt.link()
        val kids = matt.accounts().getValue("Kids 529")
        assertNull(kids.plan529)
        assertNull(matt.accounts().getValue("BCU Visa Signature").plan529)

        val saved: AccountDto = matt.patchAccount(kids.id, AccountUpdate(plan529 = plan)).body()
        assertEquals(plan, saved.plan529)
        assertEquals(3_241_000L, saved.balanceCents)
        assertEquals(plan, matt.accounts().getValue("Kids 529").plan529)

        // Upsert: the whole plan is replaced; other fields leave it alone.
        val next = Plan529Dto(0, 0, "2016-10", 10)
        assertEquals(next, matt.patchAccount(kids.id, AccountUpdate(plan529 = next)).body<AccountDto>().plan529)
        assertEquals(next, matt.patchAccount(kids.id, AccountUpdate(inOverview = false)).body<AccountDto>().plan529)
        assertEquals(1, planRows())

        val cleared: AccountDto = matt.patchAccount(kids.id, AccountUpdate(clearPlan529 = true)).body()
        assertNull(cleared.plan529)
        assertNull(matt.accounts().getValue("Kids 529").plan529)
        assertEquals(0, planRows())
    }

    @Test fun `invalid plans are 400s with the shared messages and nothing is saved`() = apiTest(plaid(), clock = clock) { _ ->
        val matt = clientFor("matt")
        matt.link()
        val kids = matt.accounts().getValue("Kids 529").id
        val cases = listOf(
            plan.copy(growthBp = 625) to ("growthBp" to "Growth must be 0% to 12% in 0.5% steps."),
            plan.copy(growthBp = 1250) to ("growthBp" to "Growth must be 0% to 12% in 0.5% steps."),
            plan.copy(growthBp = -50) to ("growthBp" to "Growth must be 0% to 12% in 0.5% steps."),
            plan.copy(monthlyContributionCents = -1) to ("monthlyContributionCents" to "Monthly amount must be \$0 to \$100,000."),
            plan.copy(monthlyContributionCents = 10_000_001) to ("monthlyContributionCents" to "Monthly amount must be \$0 to \$100,000."),
            plan.copy(drawYears = 0) to ("drawYears" to "Years of draws must be 1 to 10."),
            plan.copy(drawYears = 11) to ("drawYears" to "Years of draws must be 1 to 10."),
            plan.copy(drawStartMonth = "2031-8") to ("drawStartMonth" to "Draw start must be a month like 2031-08."),
            plan.copy(drawStartMonth = "2031-13") to ("drawStartMonth" to "Draw start must be a month like 2031-08."),
            plan.copy(drawStartMonth = "Aug 2031") to ("drawStartMonth" to "Draw start must be a month like 2031-08."),
            plan.copy(drawStartMonth = "2067-01") to ("drawStartMonth" to "Draw start must be within 10 years before and 40 years after this month."),
            plan.copy(drawStartMonth = "2016-09") to ("drawStartMonth" to "Draw start must be within 10 years before and 40 years after this month."),
        )
        for ((bad, expected) in cases) {
            val r = matt.patchAccount(kids, AccountUpdate(plan529 = bad))
            assertEquals(HttpStatusCode.BadRequest, r.status, bad.toString())
            assertEquals(ErrorResponse("invalid", expected.second, expected.first), r.error(), bad.toString())
        }
        // The range edges, slack included, are fine.
        for (edge in listOf("2066-12", "2016-10")) {
            assertEquals(HttpStatusCode.OK, matt.patchAccount(kids, AccountUpdate(plan529 = plan.copy(drawStartMonth = edge))).status, edge)
        }

        val both = matt.patchAccount(kids, AccountUpdate(plan529 = plan, clearPlan529 = true))
        assertEquals(HttpStatusCode.BadRequest, both.status)
        assertEquals(ErrorResponse("invalid", "Send a plan or clearPlan529, not both.", "plan529"), both.error())
        // A rejected request changes nothing else either.
        val withShown = matt.patchAccount(kids, AccountUpdate(shown = false, plan529 = plan.copy(drawYears = 0)))
        assertEquals(HttpStatusCode.BadRequest, withShown.status)
        val after = matt.accounts().getValue("Kids 529")
        assertEquals(true, after.shown)
        assertEquals("2016-10", after.plan529?.drawStartMonth)
    }

    @Test fun `only 529 accounts take a plan`() = apiTest(plaid(), clock = clock) { _ ->
        val matt = clientFor("matt")
        matt.link()
        val card = matt.accounts().getValue("BCU Visa Signature").id
        for (u in listOf(AccountUpdate(plan529 = plan), AccountUpdate(clearPlan529 = true))) {
            val r = matt.patchAccount(card, u)
            assertEquals(HttpStatusCode.BadRequest, r.status)
            assertEquals(ErrorResponse("not_529", "Only 529 plans have a projection.", null), r.error())
        }
        assertEquals(0, planRows())
    }

    @Test fun `a member reads the plan but can't change any account setting, and other families get 404`() {
        val plaid = plaid()
        apiTest(plaid, clock = clock) { _ ->
            val matt = clientFor("matt")
            val kim = clientFor("kim")
            matt.link()
            kim.join(matt, "kim@example.dev")
            val accounts = matt.accounts()
            val kids = accounts.getValue("Kids 529").id
            val card = accounts.getValue("BCU Visa Signature").id
            matt.patchAccount(kids, AccountUpdate(plan529 = plan))

            assertEquals(plan, kim.accounts().getValue("Kids 529").plan529)

            val before = matt.accounts()
            val writes = listOf(
                kids to AccountUpdate(plan529 = plan.copy(drawYears = 2)),
                kids to AccountUpdate(clearPlan529 = true),
                kids to AccountUpdate(shown = false),
                kids to AccountUpdate(inOverview = false),
                card to AccountUpdate(creditLimitCents = 100_000),
                card to AccountUpdate(clearCreditLimit = true),
            )
            for ((id, u) in writes) {
                val r = kim.patchAccount(id, u)
                assertEquals(HttpStatusCode.Forbidden, r.status, u.toString())
                assertEquals("owner_only", r.error().code, u.toString())
            }
            assertEquals(before, matt.accounts())

            // Another household: 404 for the owner's account, plan untouched.
            val ana = clientFor("ana")
            plaid.accounts = listOf(PlaidAccount("acc-ana-529", "Ana 529", null, "7710", "investment", "529"))
            ana.link("pub2")
            for (u in listOf(AccountUpdate(plan529 = plan.copy(drawYears = 2)), AccountUpdate(clearPlan529 = true))) {
                assertEquals(HttpStatusCode.NotFound, ana.patchAccount(kids, u).status)
            }
            assertEquals(null, ana.accounts()["Kids 529"])
            assertEquals(plan, matt.accounts().getValue("Kids 529").plan529)
        }
    }

    @Test fun `unlinking the bank deletes its plans`() = apiTest(plaid(), clock = clock) { _ ->
        val matt = clientFor("matt")
        val item = matt.link()
        matt.patchAccount(matt.accounts().getValue("Kids 529").id, AccountUpdate(plan529 = plan))
        assertEquals(1, planRows())
        assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/connections/${item.id}").status)
        assertEquals(0, planRows())
    }
}
