package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.BillBalanceUpdate
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BreakdownLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.SavingsGoalDto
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The derived values the server ships for the web (web/PLAN.md §9 gaps 6–8), computed with the shared math. */
class DerivedValuesTest {

    private val plaid = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card", PlaidBalances(412.38, 4587.62, 5000.0)),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking", PlaidBalances(2000.00, 1950.00)),
        )
    }

    /** Sat, Nov 28, 2026 (UTC). */
    private val clock = TestClock()

    private suspend fun HttpClient.link(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return get("/v1/connections").body<List<ConnectionDto>>().single()
    }

    private suspend fun HttpClient.goal(name: String, accountId: String, goal: Long, saved: Long): SavingsGoalDto {
        val g: SavingsGoalDto = post("/v1/goals") { setBody(CreateGoalRequest(name, goal, accountId, 20_000, scheduleDay = 15)) }.body()
        if (saved > 0) post("/v1/goals/${g.id}/entries") { setBody(AddEntryRequest("one_time", saved)) }
        return g
    }

    @Test fun `accounts carry spendable, Free to spend and the breakdown`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val checking = matt.link().accounts.first { it.type == "depository" }.id
        suspend fun account(type: String): AccountDto = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.type == type }

        // Nothing set aside: Free to spend is what's spendable; no breakdown.
        account("depository").let {
            assertEquals(195_000L, it.spendableCents)
            assertEquals(195_000L, it.freeToSpendCents)
            assertNull(it.breakdown)
        }
        // Cards and loans: none of it.
        account("credit").let { assertEquals(listOf(null, null, null), listOf(it.spendableCents, it.freeToSpendCents, it.breakdown)) }

        val couch = matt.goal("Couch", checking, 500_000, 130_000)
        val trip = matt.goal("Trip", checking, 10_000, 10_000) // reached: still set aside
        matt.goal("Bike", checking, 50_000, 0) // nothing saved: no line
        account("depository").let {
            assertEquals(195_000L, it.spendableCents)
            assertEquals(55_000L, it.freeToSpendCents)
            assertEquals(
                listOf(
                    BreakdownLineDto("balance", "Balance", 200_000),
                    BreakdownLineDto("pending", "Pending", 5_000),
                    BreakdownLineDto("goal", "Couch", 130_000, couch.id),
                    BreakdownLineDto("goal", "Trip", 10_000, trip.id),
                ),
                it.breakdown,
            )
        }

        // More set aside than is there: below zero.
        matt.post("/v1/goals/${couch.id}/entries") { setBody(AddEntryRequest("one_time", 100_000)) }
        assertEquals(-45_000L, account("depository").freeToSpendCents)
        // The account returned by PATCH and Overview's connections carry the same values.
        val patched: AccountDto = matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(inOverview = true)) }.body()
        assertEquals(-45_000L, patched.freeToSpendCents)
        val overview: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
        assertEquals(account("depository"), overview.connections.single().accounts.first { it.id == checking })
    }

    @Test fun `budgets carry each line's status and percent and the month's totals`() = apiTest(plaid, clock) { _ ->
        val matt = clientFor("matt")
        val cats: List<CategoryDto> = matt.get("/v1/categories").body()
        fun id(name: String) = cats.first { it.name == name }.id
        matt.patch("/v1/categories/${id("Dining out")}") { setBody(buildJsonObject { put("monthlyBudgetCents", 35000) }) }
        matt.patch("/v1/categories/${id("Groceries")}") { setBody(buildJsonObject { put("monthlyBudgetCents", 90000) }) }
        plaid.page(
            added = listOf(
                txn("d1", "Chipotle", 389.40, date = "2026-11-27", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_FAST_FOOD"),
                txn("g1", "Costco", 742.18, date = "2026-11-25", primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES"),
                txn("s1", "Target", 25.00, date = "2026-11-20", primary = "GENERAL_MERCHANDISE", detailed = "GENERAL_MERCHANDISE_SUPERSTORES"),
            ),
        )
        matt.link()

        val nov: BudgetMonthDto = matt.get("/v1/budgets/2026-11").body()
        fun BudgetMonthDto.line(name: String) = lines.first { it.categoryName == name }
        assertEquals("over" to 111, nov.line("Dining out").let { it.status to it.percent })
        assertEquals("under" to 82, nov.line("Groceries").let { it.status to it.percent })
        assertEquals("no_budget" to null, nov.line("Shopping").let { it.status to it.percent })
        assertEquals(38_940L + 74_218L, nov.spentInBudgetedCents)
        assertEquals(125_000L - 38_940L - 74_218L, nov.leftCents)
        assertEquals(91, nov.percent) // 113,158 of 125,000 = 90.5%
        assertEquals("2026-11-28" to 2, nov.asOf to nov.daysLeft)

        // Another month: no days left; no budgeted spending.
        val oct: BudgetMonthDto = matt.get("/v1/budgets/2026-10").body()
        assertEquals(listOf<Any?>("2026-11-28", null, 0L, 0), listOf(oct.asOf, oct.daysLeft, oct.spentInBudgetedCents, oct.percent))
        // The user's time zone decides today: late on Nov 30 in Chicago is still November there (the last day).
        clock.now = java.time.Instant.parse("2026-12-01T03:00:00Z")
        val late: BudgetMonthDto = matt.get("/v1/budgets/2026-11") { header("X-Time-Zone", "America/Chicago") }.body()
        assertEquals("2026-11-30" to 0, late.asOf to late.daysLeft)
        // A write's response carries them too; Overview's budget is the same month.
        val updated: BudgetMonthDto = matt.put("/v1/budgets/2026-11/${id("Dining out")}") { setBody(buildJsonObject { put("amountCents", 40000) }) }.body()
        assertEquals("under" to 97, updated.line("Dining out").let { it.status to it.percent })
        val overview: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
        assertEquals(updated.copy(asOf = overview.budget.asOf, daysLeft = overview.budget.daysLeft), overview.budget)
    }

    @Test fun `bills carry totals and what's left, and the chart its average, high and low`() = apiTest(plaid, clock) { s ->
        val matt = clientFor("matt")
        matt.get("/v1/me")
        val userId = s.db.tx { one("SELECT id FROM users WHERE firebase_uid = 'dev-matt'") { it.getObject("id", UUID::class.java) } }!!
        val electric = s.db.tx {
            fun type(name: String, kind: String, pos: Int) =
                one("INSERT INTO bill_types (user_id, name, kind, position) VALUES (?, ?, ?, ?) RETURNING id", userId, name, kind, pos) { it.getObject("id", UUID::class.java) }!!
            fun entry(t: UUID, month: String, cents: Long) =
                update("INSERT INTO bill_entries (type_id, month, amount_cents) VALUES (?, ?, ?)", t, LocalDate.parse("$month-01"), cents)
            val el = type("Electric", "bill", 0); val ph = type("Phone", "bill", 1); val mo = type("Mortgage holdout", "withholding", 0)
            entry(el, "2026-08", 10_000); entry(el, "2026-09", 0); entry(el, "2026-10", 15_000); entry(el, "2026-11", 20_001)
            entry(ph, "2026-11", 16_255); entry(mo, "2026-11", 85_000)
            el
        }
        val nov: BillMonthDto = matt.get("/v1/bills/2026-11").body()
        assertEquals(listOf<Long?>(36_256, 85_000, null), listOf(nov.billsTotalCents, nov.withholdingTotalCents, nov.leftCents))
        val withBalance: BillMonthDto = matt.put("/v1/bills/2026-11/balance") { setBody(BillBalanceUpdate(100_000)) }.body()
        assertEquals(100_000L - 36_256 - 85_000, withBalance.leftCents)

        // Average over the months above $0, in whole cents rounded down: (10,000 + 15,000 + 20,001) / 3.
        val chart: BillHistoryDto = matt.get("/v1/bill-types/$electric/chart?month=2026-11").body()
        assertEquals(matt.get("/v1/bill-types/$electric/history?month=2026-11").body<List<BillPointDto>>(), chart.points)
        assertEquals(listOf<Long?>(15_000, 20_001, 10_000), listOf(chart.averageCents, chart.highCents, chart.lowCents))
        val empty: BillHistoryDto = matt.get("/v1/bill-types/$electric/chart?month=2026-06").body()
        assertEquals(listOf<Long?>(null, null, null), listOf(empty.averageCents, empty.highCents, empty.lowCents))

        // Someone else's card is not found; the month is required.
        assertEquals(HttpStatusCode.NotFound, clientFor("kelly").get("/v1/bill-types/$electric/chart?month=2026-11").status)
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/bill-types/$electric/chart").status)
    }
}
