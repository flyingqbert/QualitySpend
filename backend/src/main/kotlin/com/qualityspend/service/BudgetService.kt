package com.qualityspend.service

import java.time.Clock
import java.time.ZoneId
import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.date
import com.qualityspend.db.longOrNull
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.SpendingDaysDto
import com.qualityspend.shared.api.SpendingMonthDto
import com.qualityspend.shared.api.SpendingYearDto
import com.qualityspend.shared.model.withFigures
import kotlinx.datetime.toKotlinLocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

class BudgetService(private val db: Db, private val clock: Clock = Clock.systemUTC()) {

    /**
     * The Budgets screen for one month: each category's budget, carry-in from rollover, spending
     * (split transactions count by their split lines) and what's left. Excluded transactions
     * (card payments, transfers, income) and hidden accounts never count. The derived values (each line's
     * status and percent; the month's budgeted spending, left, percent and days left) come from the shared math.
     * [zone] decides which month a category was created in (rollover starts counting from that month) and today.
     */
    suspend fun month(userId: UUID, month: YearMonth, zone: ZoneId = ZoneOffset.UTC): BudgetMonthDto = db.tx {
        data class Cat(val id: UUID, val name: String, val defaultBudget: Long?, val rollover: Boolean, val archived: Boolean, val created: YearMonth)

        val cats = query(
            """SELECT id, name, monthly_budget_cents, rollover, archived, created_at FROM categories
               WHERE user_id = ? ORDER BY position, name""",
            userId,
        ) {
            Cat(
                id = it.uuid("id"),
                name = it.getString("name"),
                defaultBudget = it.longOrNull("monthly_budget_cents"),
                rollover = it.getBoolean("rollover"),
                archived = it.getBoolean("archived"),
                created = YearMonth.from(it.getTimestamp("created_at").toInstant().atZone(zone)),
            )
        }

        val from = month.minusMonths(BudgetMath.MAX_ROLLOVER_MONTHS)
        val overrides = query(
            """SELECT b.category_id, b.month, b.amount_cents FROM budgets b JOIN categories c ON c.id = b.category_id
               WHERE c.user_id = ? AND b.month >= ? AND b.month <= ?""",
            userId, from.atDay(1), month.atDay(1),
        ) { Triple(it.uuid("category_id"), YearMonth.from(it.date("month")), it.longOrNull("amount_cents")) }
            .associate { (c, m, a) -> (c to m) to a }

        // Spending per (category, month); a null category is Uncategorized.
        val spent = spending(userId, from, month)
        // Chart colors: the categories with the most spending over the 12 months up to today, whichever month is
        // shown, so a category keeps its color as the person moves between months.
        val current = YearMonth.from(clock.instant().atZone(zone))
        val slots = spending(userId, current.minusMonths(11), current).entries
            .filter { (k, v) -> k.first != null && v > 0 }
            .groupBy({ it.key.first!! }, { it.value }).mapValues { it.value.sum() }
            .entries.sortedWith(compareByDescending<Map.Entry<UUID, Long>> { it.value }.thenBy { it.key })
            .take(CHART_COLORS).withIndex().associate { (i, e) -> e.key to i }

        fun budgetFor(c: Cat, m: YearMonth): Long? =
            if ((c.id to m) in overrides) overrides[c.id to m] else c.defaultBudget
        fun spentFor(c: Cat, m: YearMonth): Long = spent[c.id to m] ?: 0

        val lines = cats.mapNotNull { c ->
            val s = spentFor(c, month)
            // Archived categories only show up in a month where they still have spending.
            if (c.archived && s == 0L) return@mapNotNull null
            val budget = budgetFor(c, month)
            val start = maxOf(c.created, from)
            val carry = if (budget == null) 0 else BudgetMath.carryIn(c.rollover, start, month, { budgetFor(c, it) }, { spentFor(c, it) })
            BudgetLineDto(
                categoryId = c.id.toString(),
                categoryName = c.name,
                budgetCents = budget,
                carryInCents = carry,
                spentCents = s,
                remainingCents = budget?.let { it + carry - s },
                rollover = c.rollover,
                colorSlot = slots[c.id],
            )
        }
        val uncategorized = spent[null to month] ?: 0
        BudgetMonthDto(
            month = month.toString(),
            lines = lines,
            totalBudgetCents = lines.sumOf { it.budgetCents ?: 0 },
            totalSpentCents = lines.sumOf { it.spentCents } + uncategorized,
            uncategorizedCents = uncategorized,
        ).withFigures(clock.today(zone).toKotlinLocalDate())
    }

    /** Spending per (category, month) for months [from]..[to]; a null category is Uncategorized. Splits count by line. */
    private fun com.qualityspend.db.Tx.spending(userId: UUID, from: YearMonth, to: YearMonth): Map<Pair<UUID?, YearMonth>, Long> = query(
        """WITH $SPENDING_LINES
           SELECT category_id, date_trunc('month', date)::date AS m, sum(amount_cents) AS total FROM lines GROUP BY category_id, m""",
        *linesParams(userId, from, to),
    ) { (it.uuidOrNull("category_id") to YearMonth.from(it.date("m"))) to it.getLong("total") }.toMap()

    private fun linesParams(userId: UUID, from: YearMonth, to: YearMonth): Array<Any?> {
        val range = listOf<Any?>(userId, from.atDay(1), to.plusMonths(1).atDay(1))
        return listOf(range, range).flatten().toTypedArray()
    }

    /**
     * Running spending totals by day for [month] (through today in [zone], or the last day with spending if that's
     * later) and the whole month before it. The same lines as [month]'s total, so the last one equals it.
     * With [categoryId] (404 when it isn't the caller's): only that category's, ending at its line's `spentCents`.
     */
    suspend fun spendingDays(userId: UUID, month: YearMonth, zone: ZoneId = ZoneOffset.UTC, categoryId: UUID? = null): SpendingDaysDto = db.tx {
        categoryId?.let { requireOwned(Owned.CATEGORY, it, userId) }
        val before = month.minusMonths(1)
        val byDay = query(
            "WITH $SPENDING_LINES SELECT date, sum(amount_cents) AS total FROM lines ${if (categoryId != null) "WHERE category_id = ?" else ""} GROUP BY date",
            *linesParams(userId, before, month), *listOfNotNull(categoryId).toTypedArray(),
        ) { it.date("date") to it.getLong("total") }.toMap()
        fun totals(m: YearMonth, days: Int) = (1..days).runningFold(0L) { run, d -> run + (byDay[m.atDay(d)] ?: 0) }.drop(1)
        fun lastDay(m: YearMonth) = byDay.keys.filter { YearMonth.from(it) == m }.maxOfOrNull { it.dayOfMonth } ?: 0

        val today = clock.today(zone)
        val current = YearMonth.from(today)
        val days = when {
            month < current -> month.lengthOfMonth()
            month == current -> maxOf(today.dayOfMonth, lastDay(month))
            else -> lastDay(month)
        }
        SpendingDaysDto(
            totalsCents = totals(month, days),
            previousTotalsCents = if (lastDay(before) == 0) emptyList() else totals(before, before.lengthOfMonth()),
        )
    }

    /**
     * Year in review: what each month of [year] spent, summed from the same lines as [month]'s total, so each one equals
     * Overview's for that month. `firstYear` is the first year with spending up to this year in [zone] (this year when
     * there's none yet).
     */
    suspend fun spendingYear(userId: UUID, year: Int, zone: ZoneId = ZoneOffset.UTC): SpendingYearDto = db.tx {
        val january = YearMonth.of(year, 1)
        val totals = spending(userId, january, january.plusMonths(11)).entries.groupBy({ it.key.second }, { it.value })
        val months = (0L..11L).map { january.plusMonths(it) }.map { SpendingMonthDto(it.toString(), totals[it]?.sum() ?: 0) }
        val thisYear = clock.today(zone).year
        val first = one(
            "WITH $SPENDING_LINES SELECT min(date) AS first FROM lines",
            *linesParams(userId, YearMonth.of(YEARS.first, 1), YearMonth.of(thisYear, 12)),
        ) { it.getObject("first", java.time.LocalDate::class.java) }
        SpendingYearDto(year = year, months = months, totalSpentCents = months.sumOf { it.totalSpentCents }, firstYear = first?.year ?: thisYear)
    }

    /** Overrides one category's budget for one month (null = "No budget" that month). */
    suspend fun setMonthBudget(userId: UUID, categoryId: UUID, month: YearMonth, amountCents: Long?) = db.tx {
        if (amountCents != null && amountCents < 0) throw badRequest("Budget can't be negative", field = "amountCents")
        requireOwned(Owned.CATEGORY, categoryId, userId)
        update(
            """INSERT INTO budgets (category_id, month, amount_cents) VALUES (?, ?, ?)
               ON CONFLICT (category_id, month) DO UPDATE SET amount_cents = excluded.amount_cents""",
            categoryId, month.atDay(1), amountCents,
        )
    }

    /** Drops a month's override so the category's usual monthly budget applies again. */
    suspend fun clearMonthBudget(userId: UUID, categoryId: UUID, month: YearMonth) = db.tx {
        requireOwned(Owned.CATEGORY, categoryId, userId)
        update("DELETE FROM budgets WHERE category_id = ? AND month = ?", categoryId, month.atDay(1))
    }
}

/**
 * Everything that counts as spending, one row per purchase or split line (a null category is Uncategorized): what every
 * spending total is summed from. Parameters: user, first day, day after the last, twice.
 */
private const val SPENDING_LINES =
    """lines AS (
           SELECT t.category_id, t.date, t.amount_cents
           FROM $SPENDING_TRANSACTIONS t
           WHERE t.user_id = ? AND NOT t.excluded AND t.date >= ? AND t.date < ?
             AND NOT EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id)
           UNION ALL
           SELECT s.category_id, t.date, s.amount_cents
           FROM splits s JOIN $SPENDING_TRANSACTIONS t ON t.id = s.transaction_id
           WHERE t.user_id = ? AND NOT t.excluded AND t.date >= ? AND t.date < ?
       )"""

/** The years [BudgetService.spendingYear] takes; anything else is a typo (400). */
internal val YEARS = 1900..2999

/** How many categories get a chart color (the shared `CategoryColors` slots); the rest share "Other". */
private const val CHART_COLORS = 10 // = shared CategoryColors.SLOTS

