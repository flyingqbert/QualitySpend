package com.qualityspend.app.ui.designsystem.components

import kotlinx.datetime.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MonthGridPickerLogicTest {
    private fun between(from: YearMonth, to: YearMonth): (YearMonth) -> Boolean = { it >= from && it <= to }

    @Test fun contiguousRangeStepsOneYearAndStopsAtTheEnds() {
        val ok = between(YearMonth(2026, 12), YearMonth(2039, 9))
        assertEquals(2034, nextPickableYear(2035, -1, ok))
        assertEquals(2036, nextPickableYear(2035, 1, ok))
        // Dec 2026 is the only enabled month of 2026: still reachable.
        assertEquals(2026, nextPickableYear(2027, -1, ok))
        assertNull(nextPickableYear(2026, -1, ok))
        assertNull(nextPickableYear(2039, 1, ok))
    }

    @Test fun gapsAreSkippedToTheNearestYearWithAnEnabledMonth() {
        val ok: (YearMonth) -> Boolean = { it.year == 2030 || it.year == 2040 }
        assertEquals(2030, nextPickableYear(2035, -1, ok))
        assertEquals(2040, nextPickableYear(2035, 1, ok))
        assertNull(nextPickableYear(2030, -1, ok))
        assertNull(nextPickableYear(2040, 1, ok))
        assertEquals(2040, nextPickableYear(2030, 1, ok))
    }

    @Test fun scanIsBoundedByTheLimitAndYearMonthsRange() {
        val ok: (YearMonth) -> Boolean = { it.year == 2300 }
        assertNull(nextPickableYear(2026, 1, ok)) // 274 years away, past the 200-year scan
        assertEquals(2300, nextPickableYear(2026, 1, ok, limit = 300))
        val all: (YearMonth) -> Boolean = { true }
        assertNull(nextPickableYear(1, -1, all))
        assertNull(nextPickableYear(9999, 1, all))
        assertEquals(2, nextPickableYear(1, 1, all))
    }

    @Test fun noEnabledMonthTurnsBothArrowsOff() {
        val none: (YearMonth) -> Boolean = { false }
        assertNull(nextPickableYear(2026, -1, none))
        assertNull(nextPickableYear(2026, 1, none))
    }

    @Test fun aDisabledMonthTapDoesNotPick() {
        val picked = mutableListOf<YearMonth>()
        val ok = between(YearMonth(2026, 12), YearMonth(2039, 9))
        pickMonth(YearMonth(2026, 11), ok, picked::add)
        pickMonth(YearMonth(2039, 10), ok, picked::add)
        assertTrue(picked.isEmpty())
        pickMonth(YearMonth(2030, 5), ok, picked::add)
        assertEquals(listOf(YearMonth(2030, 5)), picked)
    }
}
