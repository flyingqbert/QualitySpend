package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.PayFromGoalRequest
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.SpendingYearDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SplitsRequest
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
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals

/** Year in review: `GET /v1/spending/years/{year}`, each month equal to Overview's total for it. */
class SpendingYearTest {
    private val plaid = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card"),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking"),
        )
    }

    private suspend fun HttpClient.link(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return get("/v1/connections").body<List<ConnectionDto>>().first()
    }
    private suspend fun HttpClient.year(year: Int): SpendingYearDto = get("/v1/spending/years/$year").body()
    private operator fun SpendingYearDto.get(month: String) = months.single { it.month == month }.totalSpentCents

    @Test fun `each month is Overview's total - splits, refunds, savings, excluded rows and accounts left out`() =
        apiTest(plaid, clock = TestClock()) { _ -> // today: Nov 28, 2026
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("plain", "Target", 50.0, date = "2026-11-01"),
                    txn("refund", "Target refund", -10.0, date = "2026-11-05"),
                    txn("split", "Costco", 40.0, date = "2026-10-31"), // the month's last day, split
                    txn("paid", "IKEA", 90.0, date = "2026-11-14"), // paid from savings
                    txn("chk", "Aldi", 70.0, date = "2026-11-16", account = "acc-chk"), // account not in Overview
                    txn("excluded", "Venmo", 25.0, date = "2026-11-18"),
                    txn("return", "REI refund", -33.0, date = "2026-03-09"), // only a refund that month
                    txn("jan", "Shell", 12.34, date = "2026-01-01"),
                    txn("dec", "Amazon", 80.0, date = "2025-12-31"),
                    txn("old", "Aldi", 20.0, date = "2023-06-01", account = "acc-chk"), // earlier, but doesn't count
                    txn("first", "Hy-Vee", 99.0, date = "2024-05-20"),
                ),
            )
            val checking = matt.link().accounts.first { it.type == "depository" }.id
            assertEquals(2023, matt.year(2026).firstYear)
            val (one, two) = matt.get("/v1/categories").body<List<CategoryDto>>().map { it.id }
            val rows = matt.get("/v1/transactions?limit=200").body<TransactionPage>().items.associateBy { it.merchant }
            matt.put("/v1/transactions/${rows.getValue("Costco").id}/splits") { setBody(SplitsRequest(listOf(SplitDto(one, 1_500), SplitDto(two, 2_500)))) }
            matt.patch("/v1/transactions/${rows.getValue("Target").id}") { setBody(TransactionUpdate(categoryId = one)) }
            matt.patch("/v1/transactions/${rows.getValue("Venmo").id}") { setBody(TransactionUpdate(excluded = true)) }
            val goal: SavingsGoalDto = matt.post("/v1/goals") {
                setBody(CreateGoalRequest("Couch", goalCents = 100_000, accountId = checking, contributionCents = 10_000, scheduleDay = 15))
            }.body()
            matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 50_000)) }
            assertEquals(HttpStatusCode.OK, matt.post("/v1/transactions/${rows.getValue("IKEA").id}/paid-from-goal") { setBody(PayFromGoalRequest(goal.id)) }.status)
            matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(inOverview = false)) }

            val y = matt.year(2026)
            assertEquals(2026, y.year)
            assertEquals((1..12).map { "2026-%02d".format(it) }, y.months.map { it.month })
            assertEquals(4_000L, y["2026-11"])
            assertEquals(4_000L, y["2026-10"])
            assertEquals(-3_300L, y["2026-03"])
            assertEquals(1_234L, y["2026-01"])
            assertEquals(0L, y["2026-12"])
            assertEquals(4_000L + 4_000 - 3_300 + 1_234, y.totalSpentCents)
            for (m in y.months) assertEquals(matt.get("/v1/overview?month=${m.month}").body<OverviewDto>().budget.totalSpentCents, m.totalSpentCents, m.month)

            // 2023 only had the account that no longer counts.
            assertEquals(2024, y.firstYear)
            assertEquals(8_000L, matt.year(2025).totalSpentCents)
            val none = matt.year(2023)
            assertEquals(0L, none.totalSpentCents); assertEquals(12, none.months.size); assertEquals(2024, none.firstYear)
        }

    @Test fun `someone else's spending isn't in it, and the first year is this one in the person's zone`() {
        val clock = TestClock(java.time.Instant.parse("2027-01-01T03:00:00Z"))
        apiTest(plaid, clock = clock) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("a", "Target", 50.0, date = "2025-11-03")))
            matt.link()
            assertEquals(5_000L, matt.year(2025).totalSpentCents)
            val other = clientFor("other")
            assertEquals(0L, other.year(2025).totalSpentCents)
            assertEquals(2027, other.year(2025).firstYear) // no header: UTC
            val chicago: SpendingYearDto = other.get("/v1/spending/years/2025") { header("X-Time-Zone", "America/Chicago") }.body()
            assertEquals(2026, chicago.firstYear) // still New Year's Eve there
        }
    }

    @Test fun `a year that isn't one is a 400`() = apiTest(plaid, clock = TestClock()) { _ ->
        val matt = clientFor("matt")
        for (bad in listOf("nope", "26", "2026-11", "0000", "1899", "20260", "-202")) {
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/spending/years/$bad").status, bad)
        }
        assertEquals(HttpStatusCode.OK, matt.get("/v1/spending/years/2027").status) // not started: all zero
    }
}
