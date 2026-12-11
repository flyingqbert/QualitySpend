package com.qualityspend.shared

import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.SpendingDaysDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.CategoryMonthDisplay
import com.qualityspend.shared.display.amountIn
import com.qualityspend.shared.display.nameLookup
import com.qualityspend.shared.display.toCategoryRowModel
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_DINING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_HOUSEHOLD
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_KIDS
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.repo.BudgetsRepositoryImpl
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.TransactionStore
import com.qualityspend.shared.repo.TransactionsRepositoryImpl
import com.qualityspend.shared.repo.matches
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One category's month (a Budgets row, opened): its words, a split's part, what the list keeps, and its graph's data. */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoryMonthTest {
    private val data = FakeBackend().data
    private val nov = data.month
    private val names = data.categories.nameLookup()

    @Test fun summaryWords() {
        val s = CategoryMonthDisplay.summary(data.budget, CAT_DINING, "Dining out", data.today)
        assertEquals("Spent in November 2026", s.heading); assertEquals("2 days left", s.daysLeft)
        assertEquals("\$389.40", s.spent); assertEquals("of \$350", s.caption)
        assertTrue(s.over); assertEquals("111% of budget", s.percentText); assertEquals("Over by \$39.40", s.status)
        assertEquals("Dining out budget", s.barLabel); assertEquals("Over by \$39.40, 111% of budget", s.barState)
        assertNull(s.carryIn)
    }

    @Test fun trackOnlyCarriedOverAndMissingLines() {
        fun line(budget: Money?, carry: Long) = data.budget.copy(
            lines = listOf(BudgetLine("c", "Pets", budget, Money(carry), Money(5_500), budget?.let { it + Money(carry - 5_500) }, rollover = carry != 0L)),
        )
        val trackOnly = CategoryMonthDisplay.summary(line(null, 0), "c", "Pets", data.today)
        assertFalse(trackOnly.hasBudget); assertFalse(trackOnly.over)
        assertEquals("\$55.00", trackOnly.spent); assertEquals("Track only · no budget", trackOnly.caption)

        val carried = CategoryMonthDisplay.summary(line(Money(10_000), 5_000), "c", "Pets", data.today)
        assertEquals("Includes \$50.00 carried over", carried.carryIn); assertEquals("\$95.00 left", carried.status)
        assertEquals("37% of budget used, \$95.00 left", carried.barState)

        // Archived and nothing spent: the month has no line for it.
        val none = CategoryMonthDisplay.summary(data.budget.copy(month = YearMonth(2026, 12)), "gone", "Old", data.today)
        assertEquals("\$0.00", none.spent); assertFalse(none.hasBudget); assertNull(none.daysLeft)
    }

    @Test fun emptyWords() {
        assertEquals("No purchases yet", CategoryMonthDisplay.emptyTitle(nov, data.today))
        assertEquals("No purchases yet", CategoryMonthDisplay.emptyTitle(YearMonth(2026, 12), data.today))
        assertEquals("No purchases", CategoryMonthDisplay.emptyTitle(YearMonth(2026, 10), data.today))
        assertEquals("Nothing in Dining out for October 2026.", CategoryMonthDisplay.emptyBody("Dining out", YearMonth(2026, 10)))
    }

    @Test fun aSplitShowsThisCategorysPart() {
        val target = data.target // $64.19: Household $38.20, Kids & school $25.99
        val household = target.toCategoryRowModel(CAT_HOUSEHOLD, names) { null }
        val kids = target.toCategoryRowModel(CAT_KIDS, names) { null }
        assertEquals("Part of \$64.19 · rest in Kids & school", household.splitCategories)
        assertEquals("Part of \$64.19 · rest in Household", kids.splitCategories)
        assertEquals(target.amount, target.amountIn(CAT_HOUSEHOLD) + target.amountIn(CAT_KIDS))
        assertEquals(target.amountIn(CAT_HOUSEHOLD).format(), household.amount)
        assertEquals(2, household.splitCount)
        // Two lines in one category are one part.
        val twice = target.copy(splits = listOf(Split(CAT_KIDS, Money(1_000)), Split(CAT_HOUSEHOLD, Money(4_419)), Split(CAT_KIDS, Money(1_000))))
        assertEquals("\$20.00", twice.toCategoryRowModel(CAT_KIDS, names) { null }.amount)
        // Every line here: it's the whole purchase.
        val all = target.copy(splits = listOf(Split(CAT_KIDS, Money(6_000)), Split(CAT_KIDS, Money(419))))
        assertEquals("\$64.19", all.toCategoryRowModel(CAT_KIDS, names) { null }.amount)
        // Not split: the usual row.
        assertEquals("\$23.85", data.chipotle.toCategoryRowModel(CAT_DINING, names) { null }.amount)
        assertNull(data.chipotle.toCategoryRowModel(CAT_DINING, names) { null }.splitCategories)
    }

    @Test fun theListKeepsOnlyWhatTheBudgetCounts() {
        val f = CategoryMonthDisplay.filter(CAT_DINING, nov)
        val t = data.chipotle
        assertTrue(f.matches(t))
        assertFalse(f.matches(t.copy(categoryId = CAT_KIDS)))
        assertFalse(f.matches(t.copy(excluded = true)))
        assertFalse(f.matches(t.copy(paidFromGoal = PaidFromGoal("g", "Couch", "e", t.amount))))
        // Split away: the category it had before doesn't count, its lines do.
        val away = t.copy(splits = listOf(Split(CAT_KIDS, Money(1_000)), Split(CAT_HOUSEHOLD, Money(1_385))))
        assertFalse(f.matches(away))
        assertTrue(f.copy(categoryId = CAT_KIDS).matches(away))
        assertTrue(f.copy(spendingOnly = false).matches(away)) // the Transactions filter is unchanged
    }

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    @Test fun theListAsksForSpendingAndTheWatchedGraphFollowsEdits() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val coordinator = CacheCoordinator()
        val txns = TransactionsRepositoryImpl(testApi(server), TransactionStore(), coordinator, backgroundScope)
        val budgets = BudgetsRepositoryImpl(testApi(server), coordinator, backgroundScope)
        var total = 1_000L
        val purchase = sampleTxnDto("t1", categoryId = "dining")
        server.on("GET /v1/transactions") { ok(json(TransactionPage(listOf(purchase), null))) }
        server.on("GET /v1/budgets/2026-11/dining/days") { ok(json(SpendingDaysDto(listOf(0, total), emptyList()))) }
        server.on("GET /v1/budgets/2026-11/gas/days") { ok(json(SpendingDaysDto(listOf(5), emptyList()))) }
        server.on("GET /v1/budgets/2026-11") { ok(json(BudgetMonthDto("2026-11", emptyList(), 0, 0, 0))) }
        server.on("PUT /v1/transactions/t1/splits") {
            total = 400
            ok(json(purchase.copy(splits = listOf(SplitDto("dining", 400), SplitDto("gas", 600)))))
        }
        fun daysAsked(category: String) = server.requests.count { it.url.encodedPath.endsWith("/$category/days") }

        val pager = txns.pager(CategoryMonthDisplay.filter("dining", nov))
        backgroundScope.launch { pager.state.collect {} }
        pager.refresh()
        pager.state.await { it.items.size == 1 }
        val query = server.requests.first().url.parameters
        assertEquals("true", query["spending"]); assertEquals("dining", query["category"]); assertEquals("2026-11", query["month"])

        val days = budgets.categoryDays(nov, "dining")
        backgroundScope.launch { days.collect {} }
        budgets.refreshCategoryDays(nov, "dining")
        budgets.refreshCategoryDays(nov, "gas") // opened before, nobody watching now
        assertEquals(listOf(0L, 1_000L), days.value.value?.totals)

        txns.setSplits("t1", listOf(Split("dining", Money(400)), Split("gas", Money(600))))
        assertEquals(listOf(0L, 400L), days.await { it.value?.totals?.last() == 400L }.value?.totals)
        assertEquals(Money(400), pager.state.await { it.items.single().isSplit }.items.single().amountIn("dining"))
        // Not asked again, and not left showing the old numbers.
        assertEquals(1, daysAsked("gas"))
        assertNull(budgets.categoryDays(nov, "gas").value.value)
    }

    @Test fun aFailedReloadKeepsTheGraphAndAnotherPersonsCategoryIsNotFound() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val budgets = BudgetsRepositoryImpl(testApi(server), CacheCoordinator(), backgroundScope)
        budgets.refreshCategoryDays(nov, "theirs")
        assertIs<AppError.NotFound>(budgets.categoryDays(nov, "theirs").value.error)
        server.on("GET /v1/budgets/2026-11/mine/days") { ok(json(SpendingDaysDto(listOf(7), emptyList()))) }
        budgets.refreshCategoryDays(nov, "mine")
        server.on("GET /v1/budgets/2026-11/mine/days") { error(HttpStatusCode.BadRequest, "nope") }
        budgets.refreshCategoryDays(nov, "mine")
        val s = budgets.categoryDays(nov, "mine").value
        assertEquals(listOf(7L), s.value?.totals)
        assertTrue(s.error != null)
    }

    @Test fun theSampleGraphEndsAtTheCategorysSpending() {
        val b = FakeBackend()
        data.budget.lines.forEach { line ->
            assertEquals(line.spent.cents, b.budgets.categoryDays(nov, line.categoryId).value.value!!.totals.last())
        }
        assertEquals(emptyList(), b.budgets.categoryDays(YearMonth(2026, 12), CAT_DINING).value.value!!.totals)
    }
}
