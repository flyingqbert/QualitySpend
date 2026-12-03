package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.GoalDerivedDto
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.GoalPreviewRequest
import com.qualityspend.shared.api.NextContributionDto
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.PaycheckCandidateDto
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementPreviewPersonDto
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Goals' derived values and the two previews (web/PLAN.md §9 gaps 3–5): the server fills them with the shared goal and
 * retirement math, and the previews are read-only, owner-scoped and rate-limited.
 */
class GoalDerivedAndPreviewTest {

    private val plaid = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card"),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking"),
        )
    }

    /** Sat, Nov 28, 2026, 18:00 UTC. */
    private val clock = TestClock()

    private lateinit var connection: ConnectionDto

    /** Acme pays into checking every 2 weeks. */
    private suspend fun HttpClient.linkChecking(): String {
        plaid.page(
            added = listOf("2026-10-16", "2026-10-30", "2026-11-13", "2026-11-27").map { d ->
                txn("acme-$d", "Acme Corp Payroll", -2150.0, date = d, primary = "INCOME", account = "acc-chk")
            },
        )
        connection = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${connection.id}/sync")
        return get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.name == "BCU Checking" }.id
    }

    /** "Couch": $5,000, $200 on the 1st, $1,700 saved. */
    private suspend fun HttpClient.couch(accountId: String): SavingsGoalDto {
        val g: SavingsGoalDto = post("/v1/goals") { setBody(CreateGoalRequest("Couch", 500_000, accountId, 20_000, scheduleDay = 1)) }.body()
        return post("/v1/goals/${g.id}/entries") { setBody(AddEntryRequest("one_time", 170_000)) }.body<GoalEntryResult>().goal
    }

    private suspend fun HttpClient.goals(): List<SavingsGoalDto> = get("/v1/goals").body()

    private val couchDerived = GoalDerivedDto(
        asOf = "2026-11-28", leftCents = 330_000, percent = 34, effectiveContributionCents = 20_000,
        nextContribution = NextContributionDto("2026-12-01", 20_000, null, "Next: \$200 on Dec 1"),
        increaseNextOn = null, projectedReachMonth = "2028-04", projectionText = "Reaches \$5,000 by Apr 2028",
        pausedByAccount = false, canPause = true, canWithdraw = true, canPayFrom = true,
        statusKey = "schedule", statusText = "\$200 on the 1st", scheduleText = "\$200 on the 1st",
        progressText = "\$3,300 to go · next \$200 on Dec 1", increaseText = null,
    )

    // ---------- Gap 3: derived values on every goal the apps get

    @Test fun `every goal response carries the derived values`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val couch = matt.couch(checking)
        assertEquals(couchDerived, couch.derived)
        assertEquals(couchDerived, matt.goals().single().derived)
        assertEquals(couchDerived, matt.get("/v1/overview?month=2026-11").body<OverviewDto>().goalsSummary.goals.single().derived)

        // A write returns the goal derived again: an auto increase and a new day.
        val edited: SavingsGoalDto = matt.patch("/v1/goals/${couch.id}") {
            setBody(UpdateGoalRequest(scheduleDay = 15, autoIncrease = AutoIncreaseDto("amount", 2_500, 1)))
        }.body()
        edited.derived!!.let {
            assertEquals(NextContributionDto("2026-12-15", 20_000, null, "Next: \$200 on Dec 15"), it.nextContribution)
            assertEquals("2026-12-28", it.increaseNextOn)
            assertEquals("Increases \$25 every month · next on Dec 28", it.increaseText)
        }

        // Pause saving: nothing scheduled or projected; still offered "Resume saving".
        matt.patch("/v1/goals/${couch.id}") { setBody(UpdateGoalRequest(paused = true)) }.body<SavingsGoalDto>().derived!!.let {
            assertEquals(listOf<Any?>("saving_paused", "Paused", null, null, true), listOf(it.statusKey, it.statusText, it.nextContribution, it.projectedReachMonth, it.canPause))
        }
        // Mark complete: closed, nothing can be taken out or paid from it.
        matt.patch("/v1/goals/${couch.id}") { setBody(UpdateGoalRequest(status = "completed")) }.body<SavingsGoalDto>().derived!!.let {
            assertEquals(listOf<Any?>("completed", "Completed", "Completed", false, false, false), listOf(it.statusKey, it.statusText, it.progressText, it.canWithdraw, it.canPayFrom, it.canPause))
        }
    }

    @Test fun `a hidden account pauses the goal and the derived values say so`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val couch = matt.couch(checking)
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }
        matt.goals().single { it.id == couch.id }.derived!!.let {
            assertEquals(
                listOf<Any?>(true, "needs_account", "Paused: pick an account", "\$3,300 to go", null, null, false),
                listOf(it.pausedByAccount, it.statusKey, it.statusText, it.progressText, it.nextContribution, it.projectedReachMonth, it.canPause),
            )
        }
    }

    @Test fun `derived values are as of the caller's today`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        matt.couch(checking)
        // 18:00 UTC on Nov 28 is already Nov 29 in Kiritimati (UTC+14).
        val ahead = matt.get("/v1/goals") { header("X-Time-Zone", "Pacific/Kiritimati") }.body<List<SavingsGoalDto>>().single().derived!!
        assertEquals("2026-11-29", ahead.asOf)
        // On Dec 1 in that zone, today's contribution is next ($200 on Dec 1, the job sets it aside today).
        clock.set("2026-11-30T12:00:00Z")
        val dec1 = matt.get("/v1/goals") { header("X-Time-Zone", "Pacific/Kiritimati") }.body<List<SavingsGoalDto>>().single().derived!!
        assertEquals("2026-12-01", dec1.asOf)
        assertEquals("2026-12-01", dec1.nextContribution!!.date)
    }

    // ---------- Gap 4: POST /v1/goals/preview

    @Test fun `goal preview works out a new goal and an edit without saving anything`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val couch = matt.couch(checking)
        val before = snapshot()
        val goalsBefore = matt.goals()

        val created: SavingsGoalDto = matt.post("/v1/goals/preview") {
            setBody(GoalPreviewRequest(goalCents = 100_000, accountId = checking, contributionCents = 25_000, scheduleDay = 31))
        }.body()
        assertEquals("preview", created.id)
        assertEquals(0L, created.savedCents)
        created.derived!!.let {
            assertEquals(NextContributionDto("2026-11-30", 25_000, null, "Next: \$250 on Nov 30"), it.nextContribution)
            assertEquals(listOf<Any?>("2027-02", "Reaches \$1,000 by Feb 2027", "\$250 on the last day"), listOf(it.projectedReachMonth, it.projectionText, it.statusText))
        }

        // An edit keeps the saved amount: $3,300 left at $300 a month from Dec 15.
        val edit: SavingsGoalDto = matt.post("/v1/goals/preview") {
            setBody(GoalPreviewRequest(goalId = couch.id, goalCents = 500_000, contributionCents = 30_000, scheduleDay = 15))
        }.body()
        assertEquals(couch.id, edit.id)
        assertEquals(170_000L, edit.savedCents)
        assertEquals("Next: \$300 on Dec 15", edit.derived!!.nextContribution!!.text)
        assertEquals("2027-10", edit.derived!!.projectedReachMonth)

        // A paycheck draft resolves the payer from the account's deposits.
        val payer = matt.get("/v1/goals/paycheck-candidates?accountId=$checking").body<List<PaycheckCandidateDto>>().single().payer
        val onPay: SavingsGoalDto = matt.post("/v1/goals/preview") {
            setBody(GoalPreviewRequest(goalCents = 100_000, accountId = checking, contributionCents = 10_000, schedule = "paycheck", paycheckPayer = payer))
        }.body()
        assertEquals(NextContributionDto("2026-12-11", 10_000, 1, "Next: \$100 around Dec 11"), onPay.derived!!.nextContribution)

        // Nothing was written.
        assertEquals(before, snapshot())
        assertEquals(goalsBefore, matt.goals())
    }

    @Test fun `goal preview is owner-scoped and validated like the writes`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val couch = matt.couch(checking)
        val kim = clientFor("kim")

        // Matt's goal or account named in Kim's draft: 404, as if they didn't exist.
        assertEquals(HttpStatusCode.NotFound, kim.post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalId = couch.id, goalCents = 100_000, contributionCents = 100)) }.status)
        assertEquals(HttpStatusCode.NotFound, kim.post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalCents = 100_000, accountId = checking, contributionCents = 100)) }.status)
        // Validation errors as on POST /v1/goals.
        matt.post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalCents = 0, accountId = checking, contributionCents = 100)) }.let {
            assertEquals(HttpStatusCode.BadRequest, it.status)
            assertEquals("goalCents", it.body<ErrorResponse>().field)
        }
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalCents = 100_000, contributionCents = 100)) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalCents = 100_000, accountId = checking, contributionCents = 100, scheduleDay = 29)) }.status)
    }

    // ---------- Gap 5: POST /v1/retirement/preview

    private val pat = CreateRetirementPersonRequest(
        name = "Pat", birthMonth = "1979-09", salaryCents = 12_000_000, contributionBp = 600, matchBp = 5_000, matchUpToBp = 600,
        balanceCents = 50_000_000, stopWorkMonth = "2035-09", withdrawalAge = 60, retirementYears = 30,
    )

    @Test fun `retirement preview applies overrides and saves nothing`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val person: RetirementPersonDto = matt.post("/v1/retirement/people") { setBody(pat) }.body()
        val saved: RetirementDto = matt.get("/v1/retirement").body()
        val before = snapshot()

        // No overrides: the same as GET.
        assertEquals(saved, matt.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest()) }.body<RetirementDto>())

        // The returns slider and a later stop date: a bigger projection, from the same math.
        val preview: RetirementDto = matt.post("/v1/retirement/preview") {
            setBody(RetirementPreviewRequest(UpdateRetirementSettingsRequest(roiBeforeBp = 900), listOf(RetirementPreviewPersonDto(id = person.id, stopWorkMonth = "2037-09"))))
        }.body()
        assertEquals(900, preview.settings.roiBeforeBp)
        assertEquals("2037-09", preview.people.single().stopWorkMonth)
        assertTrue(preview.projection!!.spendDownMonthly.afterTaxCents > saved.projection!!.spendDownMonthly.afterTaxCents)

        // The Add person wizard: someone not saved yet joins the household projection.
        val two: RetirementDto = matt.post("/v1/retirement/preview") {
            setBody(
                RetirementPreviewRequest(
                    people = listOf(
                        RetirementPreviewPersonDto(
                            name = "Sam", birthMonth = "1981-07", salaryCents = 9_000_000, balanceCents = 20_000_000, stopWorkMonth = "2037-07",
                            withdrawalAge = 60, retirementYears = 30,
                        ),
                    ),
                ),
            )
        }.body()
        assertEquals(listOf("Pat", "Sam"), two.people.map { it.name })
        assertEquals(listOf(person.id, "preview-1"), two.projection!!.people.map { it.personId })

        // Nothing was written.
        assertEquals(before, snapshot())
        assertEquals(saved, matt.get("/v1/retirement").body<RetirementDto>())
    }

    @Test fun `retirement preview is owner-scoped and validated like the writes`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val person: RetirementPersonDto = matt.post("/v1/retirement/people") { setBody(pat) }.body()
        val kim = clientFor("kim")

        assertEquals(HttpStatusCode.NotFound, kim.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(id = person.id, salaryCents = 1)))) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest(UpdateRetirementSettingsRequest(taxRateBp = 99_999))) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(id = person.id, retirementYears = 0)))) }.status)
        // A new person needs every field.
        matt.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(name = "Sam")))) }.let {
            assertEquals(HttpStatusCode.BadRequest, it.status)
            assertEquals("birthMonth", it.body<ErrorResponse>().field)
        }
        // Two people max.
        val sam = RetirementPreviewPersonDto(
            name = "Sam", birthMonth = "1981-07", salaryCents = 9_000_000, balanceCents = 1, stopWorkMonth = "2037-07", withdrawalAge = 60, retirementYears = 30,
        )
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/retirement/preview") { setBody(RetirementPreviewRequest(people = listOf(sam, sam))) }.status)
    }

    // ---------- Rate limit

    @Test fun `previews are rate-limited per user`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        suspend fun HttpClient.preview(): HttpResponse = post("/v1/retirement/preview") { setBody(RetirementPreviewRequest()) }
        suspend fun HttpClient.goalPreview(): HttpResponse =
            post("/v1/goals/preview") { setBody(GoalPreviewRequest(goalCents = 100_000, contributionCents = 100)) }

        // The clock stands still, so nothing refills: 10 go through (goal and retirement previews share the bucket) …
        repeat(Services.PREVIEWS_PER_SECOND / 2) {
            assertEquals(HttpStatusCode.OK, matt.preview().status)
            assertNotEquals(HttpStatusCode.TooManyRequests, matt.goalPreview().status)
        }
        // … the 11th is a 429 with Retry-After.
        matt.preview().let {
            assertEquals(HttpStatusCode.TooManyRequests, it.status)
            assertEquals("rate_limited", it.body<ErrorResponse>().code)
            assertNotNull(it.headers[HttpHeaders.RetryAfter])
        }
        assertEquals(HttpStatusCode.TooManyRequests, matt.goalPreview().status)
        // Someone else isn't affected.
        assertEquals(HttpStatusCode.OK, kim.preview().status)
        // A second later the bucket is full again.
        clock.set("2026-11-28T18:00:01Z")
        assertEquals(HttpStatusCode.OK, matt.preview().status)
    }

    /** Every row (hashed) of each table a preview could touch. */
    private fun snapshot(): List<Any?> = TestDb.db.txBlocking {
        listOf("savings_goals", "savings_entries", "retirement_settings", "retirement_people", "accounts").map { t ->
            one("SELECT count(*) AS n, md5(string_agg(md5(CAST(x.* AS text)), ',' ORDER BY md5(CAST(x.* AS text)))) AS h FROM $t x") {
                it.getLong("n") to it.getString("h")
            }
        }
    }
}
