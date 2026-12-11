package com.qualityspend.shared

import com.qualityspend.shared.api.SpendingMonthDto
import com.qualityspend.shared.api.SpendingYearDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.display.formatWhole
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.OverviewRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.TransactionsRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Year in review: the cards' words and which can be opened, the year arrows, and the cached year. */
@OptIn(ExperimentalCoroutinesApi::class)
class YearReviewTest {
    private val today = LocalDate(2026, 11, 28)

    private fun year(y: Int, vararg cents: Pair<Int, Long>): SpendingYear {
        val byMonth = cents.toMap()
        val months = (1..12).map { SpendingMonth(YearMonth(y, it), Money(byMonth[it] ?: 0L)) }
        return SpendingYear(y, months, Money(months.sumOf { it.total.cents }), firstYear = 2024)
    }

    @Test fun pastCurrentAndFutureMonths() {
        val m = YearReviewDisplay.model(year(2026, 3 to -1_250L, 10 to 278_112L, 11 to 221_936L), today)
        assertEquals("Spent in 2026 so far", m.heading)
        assertEquals("\$4,987.98", m.total)
        assertNull(m.emptyText)
        assertEquals(12, m.months.size)

        val october = m.months[9]
        assertEquals("October", october.name); assertEquals("\$2,781", october.amount); assertNull(october.note)
        assertEquals("October 2026, \$2,781.12 spent", october.accessibilityText)
        assertTrue(october.canOpen); assertEquals("show October 2026 on Overview", october.openLabel)

        val november = m.months[10]
        assertEquals("\$2,219", november.amount); assertEquals("so far", november.note); assertTrue(november.canOpen)
        assertEquals("November 2026, \$2,219.36 spent so far", november.accessibilityText)

        val december = m.months[11]
        assertNull(december.amount); assertNull(december.note); assertFalse(december.canOpen); assertNull(december.openLabel)
        assertEquals("December 2026, not started yet", december.accessibilityText)

        // Nothing spent, and only a refund.
        assertEquals("\$0", m.months[0].amount); assertTrue(m.months[0].canOpen)
        assertEquals("January 2026, \$0.00 spent", m.months[0].accessibilityText)
        assertEquals("-\$13", m.months[2].amount)
    }

    @Test fun aPastYearAndAnEmptyOne() {
        val past = YearReviewDisplay.model(year(2025, 12 to 100L), today)
        assertEquals("Spent in 2025", past.heading)
        assertTrue(past.months.all { it.canOpen && it.note == null && it.amount != null })
        val none = YearReviewDisplay.model(year(2023), today)
        assertEquals("No spending in 2023.", none.emptyText); assertEquals("\$0.00", none.total)
        // On January 1 the rest of the new year hasn't started.
        val newYear = YearReviewDisplay.model(year(2027), LocalDate(2027, 1, 1))
        assertEquals(listOf(YearMonth(2027, 1)), newYear.months.filter { it.canOpen }.map { it.month })
    }

    @Test fun yearArrowsStopAtTheFirstYearAndThisOne() {
        val now = YearReviewDisplay.switcher(2026, firstYear = 2024, today)
        assertEquals("2026", now.title)
        assertEquals(2025, now.previousYear); assertEquals("Previous year, 2025", now.previousLabel)
        assertNull(now.nextYear); assertEquals("Next year", now.nextLabel)
        val first = YearReviewDisplay.switcher(2024, firstYear = 2024, today)
        assertNull(first.previousYear); assertEquals("Previous year", first.previousLabel)
        assertEquals(2025, first.nextYear); assertEquals("Next year, 2025", first.nextLabel)
        // Opened before the first year with spending: only forward. Not loaded yet: no going back.
        assertNull(YearReviewDisplay.switcher(2023, firstYear = 2024, today).previousYear)
        assertEquals(2024, YearReviewDisplay.switcher(2023, firstYear = 2024, today).nextYear)
        assertNull(YearReviewDisplay.switcher(2025, firstYear = null, today).previousYear)
    }

    @Test fun wholeDollarsRound() {
        assertEquals("\$2,219", Money(221_949).formatWhole())
        assertEquals("\$2,220", Money(221_950).formatWhole())
        assertEquals("-\$13", Money(-1_250).formatWhole())
        assertEquals("\$0", Money(-49).formatWhole())
    }

    private fun dto(y: Int, november: Long) =
        SpendingYearDto(y, (1..12).map { SpendingMonthDto(YearMonth(y, it).toString(), if (it == 11) november else 0) }, november, firstYear = 2024)

    @Test fun theWatchedYearFollowsEditsAndAFailedReloadKeepsIt() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val coordinator = CacheCoordinator()
        val store = TransactionStore()
        val txns = TransactionsRepositoryImpl(testApi(server), store, coordinator, backgroundScope)
        val overview = OverviewRepositoryImpl(testApi(server), store, coordinator, backgroundScope)
        var november = 5_000L
        val purchase = sampleTxnDto("t1", categoryId = "dining")
        server.on("GET /v1/transactions") { ok(json(TransactionPage(listOf(purchase), null))) }
        server.on("GET /v1/spending/years/2026") { ok(json(dto(2026, november))) }
        server.on("GET /v1/spending/years/2025") { ok(json(dto(2025, 7))) }
        server.on("PATCH /v1/transactions/t1") {
            november = 0
            ok(json(purchase.copy(excluded = true)))
        }
        fun asked(y: Int) = server.requests.count { it.url.encodedPath.endsWith("/years/$y") }

        val year = overview.spendingYear(2026)
        backgroundScope.launch { year.collect {} }
        overview.refreshSpendingYear(2026)
        overview.refreshSpendingYear(2025) // opened before, nobody watching now
        assertEquals(Money(5_000), year.value.value?.total)
        assertEquals(SpendingMonth(YearMonth(2026, 11), Money(5_000)), year.value.value?.months?.get(10))
        assertEquals(2024, year.value.value?.firstYear)

        txns.setExcluded("t1", true)
        withContext(Dispatchers.Default) { withTimeout(5_000) { year.first { it.value?.total == Money.ZERO } } }
        assertEquals(1, asked(2025))
        assertNull(overview.spendingYear(2025).value.value)

        server.on("GET /v1/spending/years/2026") { error(HttpStatusCode.InternalServerError, "nope") }
        assertIs<ApiResult.Err>(overview.refreshSpendingYear(2026))
        assertEquals(Money.ZERO, year.value.value?.total)
        assertTrue(year.value.error != null)
    }

    @Test fun theSampleYearAgreesWithOverview() {
        val b = FakeBackend()
        val y = b.overview.spendingYear(2026).value.value!!
        assertEquals(b.overview.overview(b.data.month).value.value!!.budget.totalSpent, y.months[10].total)
        assertEquals(y.total, Money(y.months.sumOf { it.total.cents }))
        assertEquals(2025, y.firstYear)
    }
}
