package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BreakdownLineDto
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.display.BreakdownLine
import com.qualityspend.shared.display.BreakdownLineKind
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.freeToSpend
import com.qualityspend.shared.display.setAsideBreakdown
import com.qualityspend.shared.display.spendable
import com.qualityspend.shared.display.stats
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toHistoryDto
import com.qualityspend.shared.model.withFigures
import com.qualityspend.shared.model.withFreeToSpend
import com.qualityspend.shared.model.withTotals
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Server-computed values (web/PLAN.md §9 gaps 6–8): the server fills them with the same shared math the apps fall
 * back to, and the display functions use them while the model still holds the numbers they came from.
 */
class ServerFiguresTest {
    private val today = LocalDate(2026, 11, 28)

    // ---------- Budgets

    private val budgetDto = BudgetMonthDto(
        month = "2026-11",
        lines = listOf(
            BudgetLineDto("dining", "Dining out", 35_000, 0, 38_940, -3_940, rollover = false),
            BudgetLineDto("groceries", "Groceries", 90_000, 5_000, 74_218, 20_782, rollover = true),
            BudgetLineDto("shopping", "Shopping", null, 0, 2_500, null, rollover = false),
            BudgetLineDto("zero", "Gifts", 0, 0, 1_000, -1_000, rollover = false),
        ),
        totalBudgetCents = 125_000, totalSpentCents = 117_658, uncategorizedCents = 0,
    )

    @Test fun `the server's budget figures are the shared math`() {
        val server = budgetDto.withFigures(today)
        assertEquals(listOf("over" to 111, "under" to 78, "no_budget" to null, "over" to 100), server.lines.map { it.status to it.percent })
        assertEquals(listOf<Any?>(114_158L, 10_842L, 91, "2026-11-28", 2), listOf(server.spentInBudgetedCents, server.leftCents, server.percent, server.asOf, server.daysLeft))
        // What a device shows from the server's values is exactly what it would work out itself.
        val local = budgetDto.toDomain()
        val fromServer = server.toDomain()
        assertEquals(local.summary(today), fromServer.summary(today))
        assertEquals(local.lines.map { it.display() }, fromServer.lines.map { it.display() })
        // Another month has no days left.
        assertNull(budgetDto.copy(month = "2026-10").withFigures(today).daysLeft)
    }

    @Test fun `budgets show the server's figures while the numbers match, else the same math here`() {
        // A server that worded things differently wins (made-up figures to tell them apart).
        val odd = budgetDto.withFigures(today).let { d ->
            d.copy(lines = d.lines.map { if (it.categoryId == "dining") it.copy(status = "under", percent = 42) else it }, percent = 7, leftCents = 1, daysLeft = 9)
        }.toDomain()
        val dining = odd.lines.first { it.categoryId == "dining" }
        assertEquals(42 to BudgetStatus.Under, dining.display().let { it.percent to it.status })
        assertEquals("\$1,141.58", odd.summary(today).spentText)
        assertEquals(listOf<Any?>(7, "\$0.01 left", "9 days left"), odd.summary(today).let { listOf(it.percent, it.leftText, it.daysLeftText) })
        // The server's days left only count for the day it was worked out.
        assertEquals("1 day left", odd.summary(LocalDate(2026, 11, 29)).daysLeftText)
        // A copy edited in place (or an older server) uses the math here.
        val edited = dining.copy(spent = Money(10_000), remaining = Money(25_000))
        assertEquals(29 to BudgetStatus.Under, edited.display().let { it.percent to it.status })
        val editedMonth = odd.copy(lines = odd.lines.map { if (it.categoryId == "dining") edited else it })
        assertEquals(68, editedMonth.summary(today).percent)
        assertEquals(Money(85_218), editedMonth.spentInBudgeted)
        assertEquals(budgetDto.toDomain().summary(today), budgetDto.toDomain().copy(figures = null).summary(today))
    }

    // ---------- Bills

    private val billsDto = BillMonthDto(
        month = "2026-11",
        cards = listOf(
            BillCardDto("electric", "Electric", "bill", 20_001),
            BillCardDto("phone", "Phone", "bill", null),
            BillCardDto("mortgage", "Mortgage holdout", "withholding", 85_000, source = "carried"),
        ),
        balanceBeforeCents = 150_000,
    )

    @Test fun `bills totals come from the server while the cards match`() {
        val server = billsDto.withTotals()
        assertEquals(listOf<Long?>(20_001, 85_000, 44_999), listOf(server.billsTotalCents, server.withholdingTotalCents, server.leftCents))
        assertNull(billsDto.copy(balanceBeforeCents = null).withTotals().leftCents)
        val local = billsDto.toDomain()
        assertNull(local.figures)
        assertEquals(listOf(local.billsTotal, local.withholdingTotal, local.left), server.toDomain().let { listOf(it.billsTotal, it.withholdingTotal, it.left) })

        val odd = server.copy(billsTotalCents = 1, withholdingTotalCents = 2, leftCents = 3).toDomain()
        assertEquals(listOf(Money(1), Money(2), Money(3)), listOf(odd.billsTotal, odd.withholdingTotal, odd.left))
        // Edited in place: the math here.
        val edited = odd.copy(balanceBefore = Money(200_000))
        assertEquals(Money(94_999), edited.left)
        assertEquals(Money(20_001), edited.billsTotal)
    }

    @Test fun `the bill chart's numbers are the server's`() {
        val points = listOf(BillPointDto("2026-08", 10_000), BillPointDto("2026-09", 0), BillPointDto("2026-10", 15_000), BillPointDto("2026-11", 20_001, "City Power"))
        val dto = points.toHistoryDto()
        assertEquals(listOf<Long?>(15_000, 20_001, 10_000), listOf(dto.averageCents, dto.highCents, dto.lowCents))
        val history = dto.toDomain()
        assertEquals(history.points.stats(), history.stats())
        assertEquals("\$150.00", history.stats().average)
        assertEquals("\$9.99", dto.copy(averageCents = 999).toDomain().stats().average)
        // None above $0: "—"; the fakes work it out from the points.
        assertEquals(listOf("—", "—", "—"), listOf(BillPointDto("2026-11")).toHistoryDto().toDomain().stats().let { listOf(it.average, it.high, it.low) })
        assertEquals(history.stats(), BillHistory(history.points).stats())
    }

    @Test fun `bill history reads the chart endpoint`() = kotlinx.coroutines.test.runTest {
        val server = FakeServer()
        server.on("GET /v1/bill-types/electric/chart") { ok(json(listOf(BillPointDto("2026-11", 20_001)).toHistoryDto().copy(averageCents = 12_345))) }
        val repo = com.qualityspend.shared.repo.BillsRepositoryImpl(com.qualityspend.shared.repo.ServerBillsApi(testApi(server), com.qualityspend.shared.fake.FakeBackend().clock), com.qualityspend.shared.repo.CacheCoordinator(), backgroundScope)
        val r = repo.history("electric", kotlinx.datetime.YearMonth(2026, 11))
        val h = (r as com.qualityspend.shared.core.ApiResult.Ok).value
        assertEquals("\$123.45", h.stats().average)
        assertEquals(listOf(Money(20_001)), h.points.map { it.amount })
        assertEquals("month=2026-11", server.requests.single().url.encodedQuery)
    }

    // ---------- Free to spend

    private fun goal(id: String, name: String, saved: Long, account: String = "chk", status: String = "active", position: Int = 0) = SavingsGoalDto(
        id, name, position, 500_000, account, 20_000, "day_of_month", 1, status = status, savedCents = saved,
        scheduleStart = "2026-05-20", scheduledThrough = "2026-11-01",
    )

    private val goals = listOf(
        goal("couch", "Couch", 170_000),
        goal("trip", "Summer trip", 300_000, position = 1),
        goal("bike", "Bike", 0, position = 2),
        goal("done", "Done", 9_999, status = "completed", position = 3),
        goal("other", "Other", 5_000, account = "sav", position = 4),
    )

    private val checkingDto = AccountDto(
        "chk", "Checking", "0000", "depository", "checking", balanceCents = 718_407, availableCents = 713_407, setAsideCents = 470_000,
    )

    @Test fun `the server's Free to spend is the shared math`() {
        val server = checkingDto.withFreeToSpend(goals)
        assertEquals(713_407L to 243_407L, server.spendableCents to server.freeToSpendCents)
        assertEquals(
            listOf(
                BreakdownLineDto("balance", "Balance", 718_407),
                BreakdownLineDto("pending", "Pending", 5_000),
                BreakdownLineDto("goal", "Couch", 170_000, "couch"),
                BreakdownLineDto("goal", "Summer trip", 300_000, "trip"),
            ),
            server.breakdown,
        )
        // Bank adjustment, only available reported, nothing set aside, a card.
        assertEquals(BreakdownLineDto("adjustment", "Bank adjustment", 2_000), checkingDto.copy(availableCents = 720_407).withFreeToSpend(goals).breakdown!![1])
        assertEquals(BreakdownLineDto("available", "Available (balance not reported)", 713_407), checkingDto.copy(balanceCents = null).withFreeToSpend(goals).breakdown!![0])
        assertNull(checkingDto.copy(setAsideCents = 0).withFreeToSpend(emptyList()).breakdown)
        val card = AccountDto("bcu", "Visa", "4417", "credit", "credit card", balanceCents = 41_238, availableCents = 458_762).withFreeToSpend(goals)
        assertEquals(listOf(null, null, null), listOf(card.spendableCents, card.freeToSpendCents, card.breakdown))

        // A device shows the same thing from the server's values as it works out with the goals loaded.
        val local = checkingDto.toDomain()
        val fromServer = server.toDomain()
        val liveGoals = goals.map { it.toDomain() }
        assertEquals(local.setAsideBreakdown(liveGoals, AmountVisibility.Shown), fromServer.setAsideBreakdown(liveGoals, AmountVisibility.Shown))
        assertEquals(local.balanceDisplay(visibility = AmountVisibility.Shown), fromServer.balanceDisplay(visibility = AmountVisibility.Shown))
    }

    @Test fun `Free to spend uses the server's lines while they match the goals`() {
        val server = checkingDto.withFreeToSpend(goals).copy(freeToSpendCents = 1, spendableCents = 2).toDomain()
        assertEquals(Money(2), server.spendable)
        assertEquals(Money(1), server.freeToSpend(Money(470_000)))
        // Goals not loaded: the server names each goal (not one "Set aside" line).
        val b = server.setAsideBreakdown(null, AmountVisibility.Shown)!!
        assertEquals(BreakdownLine("Summer trip", "(\$3,000.00)", BreakdownLineKind.Subtraction), b.lines.last())
        assertEquals("\$0.01", b.freeText)
        assertEquals("\$0.01", server.setAsideBreakdown(goals.map { it.toDomain() }, AmountVisibility.Shown)!!.freeText)
        // A goal edit not yet refreshed: worked out here from the live goals.
        val added = goals.map { if (it.id == "couch") it.copy(savedCents = 180_000) else it }.map { it.toDomain() }
        val live = server.setAsideBreakdown(added, AmountVisibility.Shown)!!
        assertEquals("−\$4,799.98", live.freeText) // the server's spendable (made up: $0.02) − the live $4,800 set aside
        assertEquals(Money(-479_998), server.freeToSpend(Money(480_000)))
        // A refreshed balance: the math here.
        val refreshed = server.copy(available = Money(700_000))
        assertEquals(Money(700_000), refreshed.spendable)
        assertEquals(Money(230_000), refreshed.freeToSpend(Money(470_000)))
        // Without server values (fakes, older server): one "Set aside" line while goals aren't loaded.
        assertEquals(listOf("Balance", "Pending", "Set aside"), checkingDto.toDomain().setAsideBreakdown(null, AmountVisibility.Shown)!!.lines.map { it.label })
    }
}
