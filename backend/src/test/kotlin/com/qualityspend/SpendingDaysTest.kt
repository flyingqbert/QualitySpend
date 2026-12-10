package com.qualityspend

import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Spent card's graph (`OverviewDto.spendingDays`): running totals by day that end at the month's total. */
class SpendingDaysTest {
    @Test fun `running totals by day count what the month's total counts, against the whole month before`() {
        val plaid = FakePlaid()
        apiTest(plaid, clock = TestClock()) { _ -> // today: Nov 28
            val matt = clientFor("matt")
            plaid.page(
                added = listOf(
                    txn("a", "Target", 50.0, date = "2026-11-03"),
                    txn("b", "Target refund", -10.0, date = "2026-11-05"),
                    txn("pay", "BCU Payment", -500.0, date = "2026-11-20", primary = "LOAN_PAYMENTS", detailed = "LOAN_PAYMENTS_CREDIT_CARD_PAYMENT"),
                    txn("c", "Costco", 40.0, date = "2026-11-27"),
                    txn("oct", "Hy-Vee", 99.0, date = "2026-10-30"),
                ),
            )
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            // A split purchase counts once, by its lines.
            val costco = matt.get("/v1/transactions").body<TransactionPage>().items.single { it.merchant == "Costco" }
            val (one, two) = matt.get("/v1/categories").body<List<CategoryDto>>()
            matt.put("/v1/transactions/${costco.id}/splits") { setBody(SplitsRequest(listOf(SplitDto(one.id, 1_500), SplitDto(two.id, 2_500)))) }

            suspend fun overview(month: String) = matt.get("/v1/overview?month=$month").body<OverviewDto>()
            val nov = overview("2026-11")
            val days = nov.spendingDays!!
            assertEquals(28, days.totalsCents.size) // through today
            assertEquals(listOf(0L, 0L, 5_000L, 5_000L, 4_000L), days.totalsCents.take(5))
            assertEquals(4_000L, days.totalsCents[25]) // the card payment isn't spending
            assertEquals(8_000L, days.totalsCents.last())
            assertEquals(nov.budget.totalSpentCents, days.totalsCents.last())
            assertEquals(31, days.previousTotalsCents.size)
            assertEquals(listOf(0L, 9_900L, 9_900L), days.previousTotalsCents.takeLast(3))

            // A finished month is whole; nothing in September, so there's nothing to compare with.
            val oct = overview("2026-10").spendingDays!!
            assertEquals(31, oct.totalsCents.size)
            assertEquals(9_900L, oct.totalsCents.last())
            assertEquals(emptyList(), oct.previousTotalsCents)
            // A month that hasn't started.
            assertEquals(emptyList(), overview("2026-12").spendingDays!!.totalsCents)
        }
    }

    @Test fun `a purchase dated after today still ends the graph at the month's total`() {
        val plaid = FakePlaid()
        apiTest(plaid, clock = TestClock()) { _ ->
            val matt = clientFor("matt")
            plaid.page(added = listOf(txn("a", "Target", 50.0, date = "2026-11-03"), txn("b", "Hotel", 20.0, date = "2026-11-30")))
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            val nov: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
            assertEquals(30, nov.spendingDays!!.totalsCents.size)
            assertEquals(nov.budget.totalSpentCents, nov.spendingDays!!.totalsCents.last())
        }
    }
}
