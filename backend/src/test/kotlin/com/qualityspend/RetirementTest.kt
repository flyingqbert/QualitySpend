package com.qualityspend

import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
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
