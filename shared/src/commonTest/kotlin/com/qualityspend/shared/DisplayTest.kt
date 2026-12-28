package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.SpendSegment
import com.qualityspend.shared.display.categoriesSpentText
import com.qualityspend.shared.display.linesBySpent
import com.qualityspend.shared.display.spendingSegments
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.typeLabel
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.deviceSubtitle
import com.qualityspend.shared.display.connectionSubtitle
import com.qualityspend.shared.display.connectionDetail
import com.qualityspend.shared.display.connectionSyncDetail
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.display.connectionSourceText
import com.qualityspend.shared.display.connectionTitle
import com.qualityspend.shared.display.syncedDetail
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.groupByDay
import com.qualityspend.shared.display.recentByDay
import com.qualityspend.shared.display.withDates
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.topCategories
import com.qualityspend.shared.display.hasBudgets
import com.qualityspend.shared.display.shownAccountCount
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Money
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DisplayTest {
    private val data = FakeQualitySpendData()

    @Test fun `money formats en-US`() {
        assertEquals("$2,219.36", Money(221936).format())
        assertEquals("-$12.00", Money(-1200).format())
        assertEquals("$0.05", Money(5).format())
        assertEquals("$1,234,567.89", Money(123456789).format())
        assertEquals("$2,800", Money(280000).formatShort())
        assertEquals("$23.85", Money(2385).formatShort())
        assertEquals(Money(2385), Money.parse("23.85"))
        assertEquals(Money(120000), Money.parse("$1,200"))
        assertEquals(Money(1250), Money.parse("12.5"))
        assertEquals(Money(-400), Money.parse("-4"))
        assertNull(Money.parse("12.345"))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse(""))
    }

    @Test fun `budget lines say over by and left`() {
        val dining = data.budget.lines.first { it.categoryName == "Dining out" }.display()
        assertEquals("Over by $39.40", dining.statusText)
        assertEquals("of $350", dining.ofText)
        assertEquals(BudgetStatus.Over, dining.status)
        assertEquals(111, dining.percent)
        assertEquals(1f, dining.progress)
        assertEquals("Dining out, $389.40 of $350, over by $39.40, 111% of budget", dining.accessibilityText)

        val groceries = data.budget.lines.first { it.categoryName == "Groceries" }.display()
        assertEquals("$157.82 left", groceries.statusText)
        assertEquals("$742.18", groceries.spentText)
        assertEquals(BudgetStatus.Under, groceries.status)
    }

    @Test fun `month summary matches the wireframes`() {
        val s = data.budget.summary(data.today)
        assertEquals("$2,184.37", s.spentText)
        assertEquals("of $2,800 · 78%", s.ofText)
        assertEquals("$615.63 left", s.leftText)
        assertEquals("$2,219.36", s.totalSpentText)
        assertEquals("total, incl. $34.99 uncategorized", s.totalCaption)
        assertEquals("3 of 7 roll over.", s.rolloverText)
        assertEquals(listOf("Groceries", "Dining out", "Shopping", "Kids & school"), data.budget.topCategories().map { it.categoryName })

        // Without any budgets, top categories still show (by amount spent), and hasBudgets is false.
        val noBudgets = data.budget.copy(
            lines = data.budget.lines.map { it.copy(budget = null, remaining = null) },
            totalBudget = Money(0),
        )
        assertEquals(listOf("Groceries", "Dining out", "Shopping", "Kids & school"), noBudgets.topCategories().map { it.categoryName })
        assertTrue(data.budget.hasBudgets)
        assertFalse(noBudgets.hasBudgets)
    }

    @Test fun `day headers and relative times`() {
        val today = data.today
        assertEquals("Today · Sat, Nov 28", Formatters.dayHeader(today, today))
        assertEquals("Yesterday · Fri, Nov 27", Formatters.dayHeader(LocalDate(2026, 11, 27), today))
        assertEquals("Tue, Nov 24", Formatters.dayHeader(LocalDate(2026, 11, 24), today))
        assertEquals("Wed, Dec 31, 2025", Formatters.dayHeader(LocalDate(2025, 12, 31), today))
        assertEquals("November 2026", Formatters.monthTitle(data.month))
        assertEquals("Nov 2026", Formatters.monthShort(data.month))
        assertEquals("Connected · synced 2 min ago", connectionSubtitle(data.bcu, data.now))
        assertEquals("Needs re-auth", connectionSubtitle(data.sampleBank, data.now))
        assertEquals(
            listOf("This device · active now", "iOS · active 3 hours ago", "Web · active now"),
            data.devices.take(3).map { deviceSubtitle(it, data.now) },
        )
        val groups = groupByDay(data.briefTransactions, today)
        assertEquals(7, groups.size)
        assertEquals(listOf("Holiday Station", "Chipotle"), groups[1].items.map { it.merchant })

        // Recent = today and the 2 days before (Nov 26–28).
        val recent = recentByDay(data.briefTransactions, today)
        assertTrue(recent.isNotEmpty())
        assertTrue(recent.all { it.date >= LocalDate(2026, 11, 26) && it.date <= today })
        assertEquals(groups.filter { it.date >= LocalDate(2026, 11, 26) }.map { it.header }, recent.map { it.header })
    }

    @Test fun `date filter labels, ranges and the list filter`() {
        val nov3 = LocalDate(2026, 11, 3)
        val nov18 = LocalDate(2026, 11, 18)
        assertEquals("Nov 3 – Nov 18, 2026", com.qualityspend.shared.display.DateFilter.range(nov18, nov3).label) // either order
        assertEquals("Nov 3, 2026", Formatters.dateRange(nov3, nov3))
        assertEquals("Dec 20, 2025 – Jan 4, 2026", Formatters.dateRange(LocalDate(2025, 12, 20), LocalDate(2026, 1, 4)))
        assertEquals("2025", com.qualityspend.shared.display.DateFilter.InYear(2025).label)
        assertEquals("November 2026", com.qualityspend.shared.display.DateFilter.InMonth(kotlinx.datetime.YearMonth(2026, 11)).label)

        val base = com.qualityspend.shared.repo.TransactionFilter(month = kotlinx.datetime.YearMonth(2026, 10))
        val year = base.withDates(com.qualityspend.shared.display.DateFilter.InYear(2025))
        assertEquals(null, year.month)
        assertEquals(LocalDate(2025, 1, 1), year.from)
        assertEquals(LocalDate(2025, 12, 31), year.to)
        assertEquals(com.qualityspend.shared.repo.TransactionFilter(), year.withDates(null))

        val months = com.qualityspend.shared.display.DateFilter.recentMonths(data.today)
        assertEquals(24, months.size)
        assertEquals(kotlinx.datetime.YearMonth(2026, 11), months.first())
        assertEquals(kotlinx.datetime.YearMonth(2024, 12), months.last())
        assertEquals(listOf(2026, 2025, 2024, 2023, 2022), com.qualityspend.shared.display.DateFilter.recentYears(data.today))
    }

    @Test fun `accounts whose bank sends a zero available or no limit read right`() {
        val visa = com.qualityspend.shared.model.Account("v", "Cash Rewards Visa Signature", "8072", "credit", "credit card",
            balance = Money(2_343_881), available = Money(0))
        assertEquals(null, visa.balanceDisplay(visibility = AmountVisibility.Shown).detailText) // BCU's 0 with no limit isn't "$0.00 available"
        assertEquals(null, visa.balanceDisplay(visibility = AmountVisibility.Shown).creditUsed)
        val withLimit = visa.copy(manualCreditLimit = Money(3_000_000)).balanceDisplay(visibility = AmountVisibility.Shown)
        assertEquals("\$6,561.19 available of \$30,000.00", withLimit.detailText)
        assertEquals(2_343_881f / 3_000_000f, withLimit.creditUsed!!, 0.0001f)
        val loan = com.qualityspend.shared.model.Account("l", "2019 HONDA PILOT", "L01", "loan", "consumer",
            balance = Money(1_909_580), available = Money(0))
        assertEquals(null, loan.balanceDisplay(visibility = AmountVisibility.Shown).detailText) // a loan has no "available"
        assertEquals("\$19,095.80", loan.balanceDisplay(visibility = AmountVisibility.Shown).balanceText)
        assertTrue(!loan.canSetCreditLimit && visa.canSetCreditLimit)
        val notCounted = visa.copy(inOverview = false).balanceDisplay(visibility = AmountVisibility.Shown)
        assertTrue(notCounted.notInOverview && notCounted.accessibilityLabel.endsWith("not counted in Overview"))
    }

    @Test fun `connection card text`() {
        val now = data.now
        assertEquals("BCU Visa Signature ••4417", connectionTitle(data.bcu))
        val twoAccounts = data.bcu.copy(accounts = data.bcu.accounts + data.sampleBank.accounts)
        assertEquals("Baxter Credit Union", connectionTitle(twoAccounts)) // several accounts: the bank, not the first one
        assertEquals("via Plaid · 2 accounts", connectionSourceText(twoAccounts))
        assertEquals("BCU Visa Signature ••4417", connectionTitle(twoAccounts.copy(institutionName = null)))
        assertEquals("Checking ••0000", connectionTitle(data.sampleBank))
        assertEquals("Sample bank", connectionTitle(data.sampleBank.copy(accounts = emptyList())))
        assertEquals("Bank account", connectionTitle(data.sampleBank.copy(accounts = emptyList(), institutionName = null)))
        assertEquals("Baxter Credit Union · via Plaid", connectionSourceText(data.bcu))
        assertEquals("Last synced 2 min ago · updates arrive automatically", Formatters.syncedDetail(data.bcu, now))
        assertEquals("Last synced 2 min ago · updates arrive automatically", connectionDetail(data.bcu, now))
        assertEquals("Updates arrive automatically", Formatters.syncedDetail(data.bcu.copy(lastSyncedAt = null), now))
        assertEquals("Syncing your history. This can take a few minutes.", connectionDetail(data.bcu.copy(historyPending = true), now))
        assertEquals("Syncing is paused. Fix opens Plaid to sign in again; every device resumes.", connectionDetail(data.sampleBank, now))
    }

    @Test fun `connection sync detail without the status`() {
        assertEquals("synced 2 min ago", connectionSyncDetail(data.bcu, data.now))
        assertEquals("syncing history…", connectionSyncDetail(data.bcu.copy(historyPending = true), data.now))
        assertEquals("syncing paused", connectionSyncDetail(data.sampleBank, data.now))
        assertNull(connectionSyncDetail(data.bcu.copy(lastSyncedAt = null), data.now))
        assertEquals("Connected", connectionSubtitle(data.bcu.copy(lastSyncedAt = null), data.now))
    }

    @Test fun `when Plaid last checked the bank wins over our own sync time`() {
        val checked = data.bcu.copy(bankCheckedAt = data.now - kotlin.time.Duration.parse("13h"))
        assertEquals("updated 13 hours ago", connectionSyncDetail(checked, data.now))
        assertEquals("Connected · updated 13 hours ago", connectionSubtitle(checked, data.now))
        assertEquals("Bank checked 13 hours ago · updates arrive automatically", connectionDetail(checked, data.now))
        assertEquals("syncing history…", connectionSyncDetail(checked.copy(historyPending = true), data.now))
        assertEquals("syncing paused", connectionSyncDetail(data.sampleBank.copy(bankCheckedAt = data.now), data.now))
    }

    @Test fun `account rules name the account`() {
        val byMask = RuleDraft.forAccount(data.bcuVisa, FakeQualitySpendData.CAT_SHOPPING)
        assertEquals("4417", byMask.value)
        val rule = Rule("r", byMask.field, byMask.op, byMask.value, byMask.categoryId, emptyList(), 0, true)
        assertEquals("Account is BCU Visa Signature ••4417", rule.conditionText(data.connections.flatMap { it.accounts }))
        assertEquals("Account is “4417”", rule.conditionText())
        val legacyId = rule.copy(value = data.bcuVisa.id)
        assertEquals("Account is BCU Visa Signature ••4417", legacyId.conditionText(listOf(data.bcuVisa)))
        assertEquals("Account is “unknown”", rule.copy(value = "unknown").conditionText(listOf(data.bcuVisa)))
        assertEquals("Merchant contains “Holiday”", data.rules[0].conditionText(listOf(data.bcuVisa)))
    }

    @Test fun `split balance`() {
        assertEquals("Fully allocated", splitBalance(Money(6419), listOf(Money(3820), Money(2599))).text)
        assertEquals("$0.99 left to assign", splitBalance(Money(6419), listOf(Money(3820), Money(2500))).text)
        assertEquals("$1.00 over", splitBalance(Money(6419), listOf(Money(3820), Money(2699))).text)
    }

    @Test fun `sample data matches the brief`() {
        assertEquals(8, data.briefTransactions.size)
        assertEquals(6, data.transactions.count { it.needsReview })
        assertEquals(1, data.transactions.count { it.isUncategorized })
        assertEquals(Money(221936), data.budget.totalSpent)
        assertEquals(Money(218437), data.budget.spentInBudgeted)
        assertEquals("BCU Visa Signature ••4417", data.bcuVisa.displayName)
        assertEquals("Checking ••0000", data.sampleBank.accounts.single().displayName)
        assertEquals(listOf("Merchant contains “Holiday”", "Merchant is “Wayzata Public Schools”", "Merchant contains “Costco”"), data.rules.map { it.conditionText() })
        val target = data.target
        assertEquals(listOf(Money(3820), Money(2599)), target.splits.map { it.amount })
        assertEquals(listOf(FakeQualitySpendData.LABEL_KIDS), target.labelIds)
    }
}

class BudgetInputTest {
    @kotlin.test.Test fun `blank is no budget, amounts parse, junk and negatives are invalid`() {
        kotlin.test.assertEquals(com.qualityspend.shared.model.BudgetInput.NoBudget, com.qualityspend.shared.model.BudgetInput.parse(""))
        kotlin.test.assertEquals(com.qualityspend.shared.model.BudgetInput.NoBudget, com.qualityspend.shared.model.BudgetInput.parse("  "))
        kotlin.test.assertEquals(
            com.qualityspend.shared.model.BudgetInput.Amount(com.qualityspend.shared.model.Money.dollars(1200)),
            com.qualityspend.shared.model.BudgetInput.parse("$1,200"),
        )
        kotlin.test.assertEquals(com.qualityspend.shared.model.BudgetInput.Invalid, com.qualityspend.shared.model.BudgetInput.parse("abc"))
        kotlin.test.assertEquals(com.qualityspend.shared.model.BudgetInput.Invalid, com.qualityspend.shared.model.BudgetInput.parse("-5"))
    }

    @Test fun accountBalances() {
        fun acct(type: String, sub: String?, bal: Long?, avail: Long? = null, limit: Long? = null) =
            com.qualityspend.shared.model.Account("a", "Card", "4417", type, sub, false, bal?.let(::Money), avail?.let(::Money), limit?.let(::Money))
        val card = acct("credit", "credit card", 41_238, 458_762, 500_000).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertEquals("$412.38", card.balanceText)
        kotlin.test.assertEquals("$4,587.62 available of $5,000.00", card.detailText)
        kotlin.test.assertEquals(0.0824f, card.creditUsed!!, 0.0001f)
        kotlin.test.assertEquals("Card ••4417, credit card, $412.38 owed, $4,587.62 available of $5,000.00", card.accessibilityLabel)
        // No "available" from the bank: limit minus balance.
        kotlin.test.assertEquals("$1,500.00 available of $2,000.00", acct("credit", null, 50_000, limit = 200_000).balanceDisplay(visibility = AmountVisibility.Shown).detailText)
        val over = acct("credit", "credit card", 201_200, -1_200, 200_000).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertEquals("Over limit by $12.00", over.detailText)
        assertTrue(over.overLimit)
        kotlin.test.assertEquals(1f, over.creditUsed)
        // Credit with neither limit nor available: balance only, no bar.
        val bare = acct("credit", "credit card", 10_000).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertNull(bare.detailText); kotlin.test.assertNull(bare.creditUsed)
        val checking = acct("depository", "checking", 218_407, 213_407).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertEquals("Checking", checking.typeLabel)
        kotlin.test.assertEquals("$2,134.07 available", checking.detailText)
        kotlin.test.assertNull(checking.creditUsed)
        kotlin.test.assertNull(acct("depository", "savings", 5_000, 5_000).balanceDisplay(visibility = AmountVisibility.Shown).detailText)
        // A HELOC is a loan with a limit: a credit line. A plain loan is just owed.
        kotlin.test.assertEquals("$47,647.50 available of $61,148.00", acct("loan", "home equity", 1_350_050, 4_764_750, 6_114_800).balanceDisplay(visibility = AmountVisibility.Shown).detailText)
        val mortgage = acct("loan", "mortgage", 5_630_206).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertNull(mortgage.creditUsed)
        kotlin.test.assertEquals("Card ••4417, mortgage, $56,302.06 owed", mortgage.accessibilityLabel)
        kotlin.test.assertEquals(listOf("HSA", "401(k)", "Student loan", "Mortgage", "Home equity", "Money market"),
            listOf("depository" to "hsa", "investment" to "401k", "loan" to "student", "loan" to "mortgage", "loan" to "home equity", "depository" to "money market")
                .map { (t, st) -> acct(t, st, 1).typeLabel })
        val none = acct("depository", "checking", null).balanceDisplay(visibility = AmountVisibility.Shown)
        kotlin.test.assertNull(none.balanceText)
        kotlin.test.assertEquals("Balance not reported yet", none.detailText)
    }

    @Test fun `the spending bar is biggest first, one color per colored category`() {
        val b = FakeQualitySpendData().budget
        assertEquals(listOf("Groceries", "Dining out", "Shopping", "Kids & school", "Household", "Gas & transit", "Entertainment"), b.linesBySpent().map { it.categoryName })
        // Ten colors: all seven spending categories get one, so there's no "Other" piece.
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), b.spendingSegments().map { it.colorSlot })
        assertEquals(10, com.qualityspend.shared.display.CategoryColors.SLOTS)
    }

    @Test fun `categories past the ten colors share the gray Other piece`() {
        val fake = FakeQualitySpendData().budget
        // The server gives no color past the tenth slot; here Entertainment stands in for that.
        val b = fake.copy(lines = fake.lines.map { if (it.categoryName == "Entertainment") it.copy(colorSlot = null) else it })
        val segs = b.spendingSegments()
        assertEquals(listOf(0, 1, 2, 3, 4, 5, null), segs.map { it.colorSlot })
        assertEquals(SpendSegment.OTHER, segs.last().key)
        assertEquals("Groceries · \$742.18 · 34% of spending", segs.first().text)
        assertEquals("Other · \$97.48 · 4% of spending · 1 category", segs.last().text)
        assertEquals(1f, segs.sumOf { it.share.toDouble() }.toFloat(), 0.001f)
        assertEquals("\$2,184.37", b.categoriesSpentText())
    }

    @Test fun `Edit budgets totals what's typed, blank or invalid amounts count as no budget`() {
        val t = com.qualityspend.shared.display.typedBudgetTotals(
            listOf(
                com.qualityspend.shared.display.TypedBudget("350", rollover = true),
                com.qualityspend.shared.display.TypedBudget("1,200.50", rollover = false),
                com.qualityspend.shared.display.TypedBudget("", rollover = true),
                com.qualityspend.shared.display.TypedBudget("abc", rollover = true),
                com.qualityspend.shared.display.TypedBudget("-5", rollover = true),
                com.qualityspend.shared.display.TypedBudget("0", rollover = true),
            ),
        )
        assertEquals(Money(155_050), t.total)
        assertEquals("\$1,550.50", t.totalText)
        assertEquals(3, t.budgetedCount)
        assertEquals(2, t.rolloverCount)
        assertEquals("\$0.00", com.qualityspend.shared.display.typedBudgetTotals(emptyList()).totalText)
    }

    @Test fun `shown accounts are counted across every connection`() {
        val c = FakeQualitySpendData().connections
        val all = c.sumOf { it.accounts.size }
        assertTrue(c.size > 1 || all > 1)
        assertEquals(all, c.shownAccountCount())
        val oneHidden = c.mapIndexed { i, conn ->
            if (i == 0) conn.copy(accounts = conn.accounts.mapIndexed { j, a -> if (j == 0) a.copy(shown = false) else a }) else conn
        }
        assertEquals(all - 1, oneHidden.shownAccountCount())
        assertEquals(0, emptyList<com.qualityspend.shared.model.Connection>().shownAccountCount())
    }
}
