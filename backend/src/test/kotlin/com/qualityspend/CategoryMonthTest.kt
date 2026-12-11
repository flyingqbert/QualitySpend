package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.BulkUpdateResponse
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.PayFromGoalRequest
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.SpendingDaysDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSummaryDto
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
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * One category's month: `GET /v1/budgets/{month}/{categoryId}/days` (the graph) and `GET /v1/transactions?spending=true`
 * (the list) count exactly what its budget line counts.
 */
class CategoryMonthTest {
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
    private suspend fun HttpClient.all() = get("/v1/transactions?limit=200").body<TransactionPage>().items
    private suspend fun HttpClient.file(t: TransactionDto, categoryId: String) =
        patch("/v1/transactions/${t.id}") { setBody(TransactionUpdate(categoryId = categoryId)) }
    private suspend fun HttpClient.days(month: String, id: String): SpendingDaysDto = get("/v1/budgets/$month/$id/days").body()
    private suspend fun HttpClient.spent(month: String, id: String) =
        get("/v1/budgets/$month").body<BudgetMonthDto>().lines.single { it.categoryId == id }.spentCents
    private suspend fun HttpClient.counted(month: String, id: String) =
        get("/v1/transactions?spending=true&month=$month&category=$id").body<TransactionPage>().items

    /** What a row adds to [id]'s budget line. */
    private fun TransactionDto.part(id: String) = if (splits.isEmpty()) amountCents else splits.filter { it.categoryId == id }.sumOf { it.amountCents }

    @Test fun `the graph, the list and the budget line agree on splits, savings, excluded rows and accounts left out`() =
        apiTest(plaid, clock = TestClock()) { _ -> // today: Nov 28
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("plain", "Target", 50.0, date = "2026-11-03"),
                    txn("refund", "Target refund", -10.0, date = "2026-11-05"),
                    txn("in", "Costco", 40.0, date = "2026-11-10"), // split: $15 here
                    txn("away", "Amazon", 30.0, date = "2026-11-12"), // filed here, then split into other categories
                    txn("paid", "IKEA", 90.0, date = "2026-11-14"), // paid from savings
                    txn("chk", "Aldi", 70.0, date = "2026-11-16", account = "acc-chk"), // account not in Overview
                    txn("excluded", "Venmo", 25.0, date = "2026-11-18"),
                    txn("other", "Shell", 33.0, date = "2026-11-20"), // another category
                    txn("oct", "Hy-Vee", 99.0, date = "2026-10-30"),
                ),
            )
            val checking = matt.link().accounts.first { it.type == "depository" }.id
            val (here, b, c) = matt.get("/v1/categories").body<List<CategoryDto>>().map { it.id }
            val rows = matt.all().associateBy { it.merchant }
            rows.values.forEach { matt.file(it, if (it.merchant == "Shell") b else here) }
            suspend fun split(m: String, vararg lines: Pair<String, Long>) =
                matt.put("/v1/transactions/${rows.getValue(m).id}/splits") { setBody(SplitsRequest(lines.map { SplitDto(it.first, it.second) })) }
            split("Costco", here to 1_000, b to 2_500, here to 500)
            split("Amazon", b to 1_000, c to 2_000)
            matt.patch("/v1/transactions/${rows.getValue("Venmo").id}") { setBody(TransactionUpdate(excluded = true)) }
            val goal: SavingsGoalDto = matt.post("/v1/goals") {
                setBody(CreateGoalRequest("Couch", goalCents = 100_000, accountId = checking, contributionCents = 10_000, scheduleDay = 15))
            }.body()
            matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 50_000)) }
            assertEquals(HttpStatusCode.OK, matt.post("/v1/transactions/${rows.getValue("IKEA").id}/paid-from-goal") { setBody(PayFromGoalRequest(goal.id)) }.status)
            matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(inOverview = false)) }

            val days = matt.days("2026-11", here)
            assertEquals(28, days.totalsCents.size) // through today
            assertEquals(listOf(0L, 0L, 5_000L, 5_000L, 4_000L), days.totalsCents.take(5))
            assertEquals(5_500L, days.totalsCents.last())
            assertEquals(matt.spent("2026-11", here), days.totalsCents.last())
            assertEquals(31, days.previousTotalsCents.size)
            assertEquals(9_900L, days.previousTotalsCents.last())

            val list = matt.counted("2026-11", here)
            assertEquals(listOf("Costco", "Target refund", "Target"), list.map { it.merchant })
            assertEquals(days.totalsCents.last(), list.sumOf { it.part(here) })

            // Split away from here, so it counts (and lists) where its lines are.
            assertEquals(listOf("Shell", "Amazon", "Costco"), matt.counted("2026-11", b).map { it.merchant })
            assertEquals(matt.spent("2026-11", b), matt.days("2026-11", b).totalsCents.last())
            // The usual category filter still finds all of them.
            assertEquals(7, matt.get("/v1/transactions?month=2026-11&category=$here").body<TransactionPage>().items.size)

            // Totals and a bulk change's filter take it too.
            assertEquals(3, matt.get("/v1/transactions/summary?spending=true&month=2026-11&category=$here").body<TransactionSummaryDto>().count)
            val bulk = matt.post("/v1/transactions/bulk") {
                setBody(BulkTransactionUpdate(filter = TransactionFilterDto(month = "2026-11", category = listOf(here), spending = true), reviewed = true))
            }.body<BulkUpdateResponse>()
            assertEquals(3, bulk.updated)
            assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/transactions?spending=maybe").status)

            // A finished month is whole, with nothing in September to compare; a month that hasn't started is empty.
            val oct = matt.days("2026-10", here)
            assertEquals(31, oct.totalsCents.size)
            assertEquals(emptyList(), oct.previousTotalsCents)
            assertEquals(emptyList(), matt.days("2026-12", here).totalsCents)
        }

    @Test fun `someone else's category is not found`() = apiTest(plaid, clock = TestClock()) { _ ->
        val matt = clientFor("matt")
        val other = clientFor("other")
        plaid.page(added = listOf(txn("a", "Target", 50.0, date = "2026-11-03")))
        matt.link()
        val mine = matt.get("/v1/categories").body<List<CategoryDto>>().first().id
        matt.file(matt.all().single(), mine)
        assertEquals(5_000L, matt.days("2026-11", mine).totalsCents.last())
        assertEquals(HttpStatusCode.NotFound, other.get("/v1/budgets/2026-11/$mine/days").status)
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/budgets/2026-11/nope/days").status)
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/budgets/nov/$mine/days").status)
        assertEquals(emptyList(), other.counted("2026-11", mine))
    }
}
