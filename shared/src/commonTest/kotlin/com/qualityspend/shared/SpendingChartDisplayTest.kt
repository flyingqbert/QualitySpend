package com.qualityspend.shared

import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.prefs.SpendingGraph
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpendingChartDisplayTest {
    private val dec = YearMonth(2026, 12)
    private val feb = YearMonth(2027, 2)
    private fun steps(days: Int, cents: Long) = List(days) { (it + 1) * cents }

    @Test fun comparesWithTheSameDayLastMonth() {
        val m = assertNotNull(SpendingChartDisplay.chart(SpendingDays(listOf(5_000, 3_000, 9_950), steps(30, 5_000)), dec, isCurrentMonth = true))
        assertEquals("\$50.50 less than this time last month", m.totalHeadline)
        assertEquals(listOf(5_000L, -2_000L, 6_950L), m.daily)
        assertEquals("Biggest day: \$69.50 on Dec 3", m.dailyHeadline)
        assertEquals("Dec 3: \$99.50 · Nov 3: \$150.00", m.totalAt(3))
        assertEquals("Nov 4: \$200.00", m.totalAt(4)) // past today: last month only
        assertEquals("Dec 2: -\$20.00", m.dailyAt(2))
        assertEquals(31, m.days)
        assertEquals("Running total for December, \$99.50. \$50.50 less than this time last month", m.totalDescription)
    }

    @Test fun monthsOfDifferentLengths() {
        // Dec 31 has no Nov 31: it compares with Nov 30.
        val end = SpendingChartDisplay.chart(SpendingDays(steps(31, 100), steps(30, 100)), dec, isCurrentMonth = true)!!
        assertEquals("\$1.00 more than this time last month", end.totalHeadline)
        assertEquals("Dec 31: \$31.00", end.totalAt(31))
        // A finished February against all of January, which stays whole on the chart.
        val past = SpendingChartDisplay.chart(SpendingDays(steps(28, 100), steps(31, 100)), feb, isCurrentMonth = false)!!
        assertEquals("\$3.00 less than January", past.totalHeadline)
        assertEquals(31, past.days)
        assertEquals(listOf(1, 8, 15, 22, 31), past.dayTicks)
    }

    @Test fun nothingToCompareOrDraw() {
        val alone = SpendingChartDisplay.chart(SpendingDays(listOf(0, 1_250), emptyList()), dec, isCurrentMonth = true)!!
        assertNull(alone.totalHeadline)
        assertNull(alone.previousLabel)
        assertEquals("Dec 2: \$12.50", alone.totalAt(2))
        assertNull(SpendingChartDisplay.chart(SpendingDays(listOf(0, -500), emptyList()), dec, true)!!.dailyHeadline)
        assertNull(SpendingChartDisplay.chart(SpendingDays(listOf(0, 0), steps(30, 100)), dec, true))
        assertNull(SpendingChartDisplay.chart(SpendingDays(emptyList(), emptyList()), dec, false))
        assertNull(SpendingChartDisplay.chart(null, dec, true))
    }

    @Test fun theSampleGraphEndsAtTheSampleTotal() {
        val b = FakeBackend()
        val o = b.overview.overview(b.data.month).value.value!!
        assertEquals(o.budget.totalSpent.cents, o.spendingDays!!.totals.last())
        assertEquals(b.data.today.day, o.spendingDays!!.totals.size)
    }

    @Test fun unknownStoredGraphFallsBackToTheRunningTotal() {
        assertEquals(SpendingGraph.Total, SpendingGraph.of(null))
        assertEquals(SpendingGraph.Total, SpendingGraph.of("pie"))
        SpendingGraph.entries.forEach { assertEquals(it, SpendingGraph.of(it.id)) }
    }
}
