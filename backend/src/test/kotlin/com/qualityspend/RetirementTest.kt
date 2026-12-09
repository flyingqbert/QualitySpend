package com.qualityspend

import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import java.time.Instant
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RetirementTest {

    /** Sat, Nov 28, 2026. */
    private val clock = TestClock()

    private fun services(block: suspend io.ktor.server.testing.ApplicationTestBuilder.(Services) -> Unit) = apiTest(clock = clock, block = block)

    private val matt = CreateRetirementPersonRequest(
        name = "Matt", birthMonth = "1979-09", salaryCents = 18_219_900, contributionBp = 0, matchBp = 10_000, matchUpToBp = 0,
        balanceCents = 100_770_058, stopWorkMonth = "2035-09", withdrawalAge = 60, retirementYears = 40,
    )
    private val kelly = CreateRetirementPersonRequest(
        name = "Kelly", birthMonth = "1981-07", salaryCents = 10_294_800, contributionBp = 400, matchBp = 7_500, matchUpToBp = 400,
        balanceCents = 41_667_281, stopWorkMonth = "2037-07", withdrawalAge = 60, retirementYears = 40,
    )

    private suspend fun HttpClient.retirement(): RetirementDto = get("/v1/retirement").body()
    private suspend fun HttpClient.add(req: CreateRetirementPersonRequest): RetirementPersonDto {
        val r = post("/v1/retirement/people") { setBody(req) }
        assertEquals(HttpStatusCode.Created, r.status)
        return r.body()
    }

    @Test fun `settings default to 7, 5 and 28 percent and are checked against their ranges`() = services { _ ->
        val matt = clientFor("matt")
        assertEquals(RetirementDto(RetirementSettingsDto(700, 500, 2800), emptyList()), matt.retirement())

        val saved: RetirementSettingsDto = matt.patch("/v1/retirement/settings") { setBody(UpdateRetirementSettingsRequest(roiBeforeBp = 900)) }.body()
        assertEquals(RetirementSettingsDto(900, 500, 2800), saved)
        val both: RetirementSettingsDto = matt.patch("/v1/retirement/settings") { setBody(UpdateRetirementSettingsRequest(roiAfterBp = 1200, taxRateBp = 0)) }.body()
        assertEquals(RetirementSettingsDto(900, 1200, 0), both)
        assertEquals(both, matt.retirement().settings)

        for (bad in listOf(
            UpdateRetirementSettingsRequest(roiBeforeBp = 1550),
            UpdateRetirementSettingsRequest(roiAfterBp = 1250),
            UpdateRetirementSettingsRequest(taxRateBp = 9950),
            UpdateRetirementSettingsRequest(roiBeforeBp = -50),
        )) {
            assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/retirement/settings") { setBody(bad) }.status, bad.toString())
        }
        assertEquals(both, matt.retirement().settings)
        // Each user has their own.
        assertEquals(RetirementSettingsDto(700, 500, 2800), clientFor("sam").retirement().settings)
    }

    @Test fun `the projection is computed on the server as of the user's month`() = services { _ ->
        val client = clientFor("matt")
        val m = client.add(matt)
        val k = client.add(kelly)
        val r = client.retirement()
        val p = r.projection!!
        assertEquals("2026-11", p.asOfMonth)
        assertEquals(listOf(m.id, k.id), p.people.map { it.personId })
        assertEquals("2041-07", p.fullFromMonth)
        assertEquals(m.balanceCents + k.balanceCents, p.balanceTodayCents)
        assertEquals(p.chart.series.size, 2)
        // Exactly the shared math the apps run on the same answers.
        val people = r.people.map {
            RetirementPerson(
                it.id, it.position, it.name, YearMonth.parse(it.birthMonth), Money(it.salaryCents), it.contributionBp, it.matchBp,
                it.matchUpToBp, it.pensionBp, Money(it.balanceCents), kotlin.time.Instant.parse(it.balanceUpdatedAt),
                YearMonth.parse(it.stopWorkMonth), it.withdrawalAge, it.retirementYears,
            )
        }
        assertEquals(RetirementMath.projectionDto(people, RetirementSettings(), YearMonth(2026, 11)), p)

        // A settings change shows in the next read.
        client.patch("/v1/retirement/settings") { setBody(UpdateRetirementSettingsRequest(roiBeforeBp = 900)) }
        val after = client.retirement().projection!!
        assertTrue(after.spendDownMonthly.afterTaxCents > p.spendDownMonthly.afterTaxCents)

        client.delete("/v1/retirement/people/${m.id}")
        client.delete("/v1/retirement/people/${k.id}")
        assertEquals(null, client.retirement().projection)
    }

    @Test fun `two people max, by position, and a deleted spot can be taken again`() = services { _ ->
        val c = clientFor("matt")
        val m = c.add(matt)
        val k = c.add(kelly)
        assertEquals(0, m.position)
        assertEquals(1, k.position)
        assertEquals("1979-09", m.birthMonth)
        assertEquals("2035-09", m.stopWorkMonth)
        assertEquals(100_770_058, m.balanceCents)

        val third = c.post("/v1/retirement/people") { setBody(matt.copy(name = "Sam")) }
        assertEquals(HttpStatusCode.BadRequest, third.status)
        assertEquals("Two people max.", third.body<ErrorResponse>().message)

        assertEquals(listOf("Matt", "Kelly"), c.retirement().people.map { it.name })
        assertEquals(HttpStatusCode.NoContent, c.delete("/v1/retirement/people/${m.id}").status)
        assertEquals(listOf("Kelly"), c.retirement().people.map { it.name })
        assertEquals(0, c.add(matt.copy(name = "Sam")).position)
        assertEquals(listOf("Sam", "Kelly"), c.retirement().people.map { it.name })
    }

    @Test fun `edits change only what's sent, and sending a balance stamps it`() = services { _ ->
        val c = clientFor("matt")
        val m = c.add(matt)
        val renamed: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") {
            setBody(UpdateRetirementPersonRequest(name = "  Matthew  ", stopWorkMonth = "2037-09"))
        }.body()
        assertEquals(m.copy(name = "Matthew", stopWorkMonth = "2037-09"), renamed)

        // A withdrawal age that lands before the stop month is allowed (the math starts withdrawals at the stop month).
        val early: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(withdrawalAge = 50)) }.body()
        assertEquals(50, early.withdrawalAge)

        // The same balance again still counts as "updated now".
        val same: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = m.balanceCents)) }.body()
        assertEquals(m.balanceCents, same.balanceCents)
        assertTrue(Instant.parse(same.balanceUpdatedAt) > Instant.parse(m.balanceUpdatedAt))
        assertEquals(same, c.retirement().people.single())
    }

    @Test fun `answers are validated as a whole`() = services { _ ->
        val c = clientFor("matt")
        for (bad in listOf(
            matt.copy(name = " "),
            matt.copy(name = "x".repeat(41)),
            matt.copy(birthMonth = "1979-13"),
            matt.copy(birthMonth = "2027-01"), // after this month
            matt.copy(stopWorkMonth = "1979-08"), // before birth
            matt.copy(balanceCents = -1),
            matt.copy(salaryCents = 100_000_000_001),
            matt.copy(contributionBp = 10_001),
            matt.copy(matchBp = 20_001),
            matt.copy(withdrawalAge = 0),
            matt.copy(retirementYears = 0),
            matt.copy(retirementYears = 81),
            matt.copy(contributionKind = "dollars"),
            matt.copy(contributionKind = "amount", contributionMonthlyCents = -1),
            matt.copy(contributionKind = "amount", contributionMonthlyCents = 1_000_000_001),
            matt.copy(matchKind = "fixed"),
            matt.copy(matchKind = "amount", matchMonthlyCents = -1),
            matt.copy(matchKind = "amount", matchMonthlyCents = 1_000_000_001),
        )) {
            assertEquals(HttpStatusCode.BadRequest, c.post("/v1/retirement/people") { setBody(bad) }.status, bad.toString())
        }
        assertEquals(emptyList(), c.retirement().people)

        val m = c.add(matt)
        // The merged result is checked: a new birth month after the stored stop month fails.
        assertEquals(
            HttpStatusCode.BadRequest,
            c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(birthMonth = "2036-01")) }.status,
        )
        // A stop date in the past is fine.
        assertEquals(
            HttpStatusCode.OK,
            c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(stopWorkMonth = "2020-01")) }.status,
        )
    }

    @Test fun `puts in can be a monthly amount, and switching back keeps the percent`() = services { _ ->
        val c = clientFor("matt")
        val k = c.add(kelly)
        assertEquals("percent", k.contributionKind)
        assertEquals(0, k.contributionMonthlyCents)

        // $343.16 a month is 12 × Kelly's 4% of $102,948 a year: the same plan as the percent.
        val percentPlan = c.retirement().projection!!
        val amount: RetirementPersonDto = c.patch("/v1/retirement/people/${k.id}") {
            setBody(UpdateRetirementPersonRequest(contributionKind = "amount", contributionMonthlyCents = 34_316))
        }.body()
        assertEquals("amount", amount.contributionKind)
        assertEquals(34_316, amount.contributionMonthlyCents)
        assertEquals(400, amount.contributionBp) // kept
        val amountPlan = c.retirement().projection!!
        // The match covers the amount up to 4% of salary: $4,117.92 a year in, $3,088.44 match.
        assertEquals(411_792 + 308_844, amountPlan.people.single().yearlyContributionCents)
        assertTrue(amountPlan.spendDownMonthly.beforeTaxCents in percentPlan.spendDownMonthly.beforeTaxCents - 5..percentPlan.spendDownMonthly.beforeTaxCents + 5)

        // Above the cap only 4% of salary is matched.
        c.patch("/v1/retirement/people/${k.id}") { setBody(UpdateRetirementPersonRequest(contributionMonthlyCents = 100_000)) }
        assertEquals(1_200_000 + 308_844, c.retirement().projection!!.people.single().yearlyContributionCents)

        // Back to percent: the 4% is still there, and the amount is kept for next time.
        val back: RetirementPersonDto = c.patch("/v1/retirement/people/${k.id}") { setBody(UpdateRetirementPersonRequest(contributionKind = "percent")) }.body()
        assertEquals(400, back.contributionBp)
        assertEquals(100_000, back.contributionMonthlyCents)
        assertEquals(percentPlan, c.retirement().projection)
    }

    @Test fun `employer adds can be a monthly amount with no cap, and switching back keeps the percent and its cap`() = services { _ ->
        val c = clientFor("matt")
        val k = c.add(kelly)
        assertEquals("percent", k.matchKind)
        val percentPlan = c.retirement().projection!!

        // $200 a month from the employer: $2,400 a year on top of Kelly's 4% ($4,117.92), whatever the 4% cap says.
        val amount: RetirementPersonDto = c.patch("/v1/retirement/people/${k.id}") {
            setBody(UpdateRetirementPersonRequest(matchKind = "amount", matchMonthlyCents = 20_000))
        }.body()
        assertEquals("amount", amount.matchKind)
        assertEquals(20_000, amount.matchMonthlyCents)
        assertEquals(7_500, amount.matchBp) // kept
        assertEquals(400, amount.matchUpToBp) // kept
        assertEquals(411_792 + 240_000, c.retirement().projection!!.people.single().yearlyContributionCents)
        // It counts even with nothing put in.
        c.patch("/v1/retirement/people/${k.id}") { setBody(UpdateRetirementPersonRequest(contributionBp = 0)) }
        assertEquals(240_000, c.retirement().projection!!.people.single().yearlyContributionCents)
        c.patch("/v1/retirement/people/${k.id}") { setBody(UpdateRetirementPersonRequest(contributionBp = 400)) }

        val back: RetirementPersonDto = c.patch("/v1/retirement/people/${k.id}") { setBody(UpdateRetirementPersonRequest(matchKind = "percent")) }.body()
        assertEquals(7_500, back.matchBp)
        assertEquals(400, back.matchUpToBp)
        assertEquals(20_000, back.matchMonthlyCents)
        assertEquals(percentPlan, c.retirement().projection)
    }

    @Test fun `other people's rows are 404`() = services { _ ->
        val matt = clientFor("matt")
        val sam = clientFor("sam")
        val m = matt.add(this@RetirementTest.matt)
        assertEquals(emptyList(), sam.retirement().people)
        assertEquals(HttpStatusCode.NotFound, sam.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(name = "Mine")) }.status)
        assertEquals(HttpStatusCode.NotFound, sam.delete("/v1/retirement/people/${m.id}").status)
        assertEquals(HttpStatusCode.BadRequest, sam.delete("/v1/retirement/people/not-a-uuid").status)
        assertEquals(listOf("Matt"), matt.retirement().people.map { it.name })
        // Sam's own two spots are free.
        sam.add(kelly)
        sam.add(kelly.copy(name = "Kel"))
    }
}
