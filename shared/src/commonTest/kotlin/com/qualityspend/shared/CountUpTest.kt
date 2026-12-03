package com.qualityspend.shared

import com.qualityspend.shared.display.countUpFrom
import com.qualityspend.shared.display.savingTotalText
import com.qualityspend.shared.display.totalText
import com.qualityspend.shared.model.GoalsSummary
import com.qualityspend.shared.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals

class CountUpTest {
    @Test fun endsExactlyOnTarget() {
        assertEquals(Money(43_407), Money(43_407).countUpFrom(Money.ZERO, 1f))
        assertEquals(Money(43_407), Money(43_407).countUpFrom(Money.ZERO, 1.5f))
    }

    @Test fun startsAtFrom() {
        assertEquals(Money(12_345), Money(43_407).countUpFrom(Money(12_345), 0f))
        assertEquals(Money.ZERO, Money(43_407).countUpFrom(Money.ZERO, -1f))
    }

    @Test fun centsTargetsInterpolateInCents() {
        assertEquals(Money(21_704), Money(43_407).countUpFrom(Money.ZERO, 0.5f))
    }

    @Test fun wholeDollarTargetsStepInWholeDollars() {
        // $1,700 from $0, halfway: $850, never $850.37.
        assertEquals(Money(85_000), Money(170_000).countUpFrom(Money.ZERO, 0.5f))
        assertEquals(0L, Money(170_000).countUpFrom(Money(1_234), 0.37f).cents % 100)
    }

    @Test fun countsDownBelowZero() {
        // Free to spend below $0 counts from $0 down.
        assertEquals(Money(-6_000), Money(-12_000).countUpFrom(Money.ZERO, 0.5f))
        assertEquals(Money(5_000), Money(2_000).countUpFrom(Money(8_000), 0.5f))
    }

    @Test fun savingTotal() {
        assertEquals("$1,240 saved of $8,000", savingTotalText(Money(124_000), Money(800_000)))
        assertEquals("$12.50 saved of $8,000", savingTotalText(Money(1_250), Money(800_000)))
        assertEquals(null, GoalsSummary().totalText())
    }
}
