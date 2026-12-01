package com.qualityspend

import com.qualityspend.service.RecurringDetector
import com.qualityspend.service.RecurringDetector.Charge
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecurringDetectorTest {
    private fun charges(merchant: String, cents: List<Long>, dates: List<String>) =
        cents.zip(dates) { c, d -> Charge(UUID.randomUUID(), merchant, LocalDate.parse(d), c) }

    @Test fun `monthly bill with a late month and a varying amount is recurring`() {
        val power = charges("Xcel Energy", listOf(8_210, 9_340, 7_980, 10_120), listOf("2026-07-03", "2026-08-04", "2026-09-08", "2026-10-03"))
        assertEquals(power.map { it.id }.toSet(), RecurringDetector.recurringIds(power))
    }

    @Test fun `weekly daycare and a yearly renewal are recurring`() {
        val daycare = charges("Little Sprouts", List(4) { 32_500L }, listOf("2026-11-02", "2026-11-09", "2026-11-16", "2026-11-23"))
        val costco = charges("Costco Membership", listOf(6_500, 6_500), listOf("2025-03-10", "2026-03-12"))
        assertEquals((daycare + costco).map { it.id }.toSet(), RecurringDetector.recurringIds(daycare + costco))
    }

    @Test fun `irregular shopping and a one-off big charge are not`() {
        val amazon = charges("Amazon", listOf(3_499, 12_900, 899, 4_210), listOf("2026-11-01", "2026-11-03", "2026-11-19", "2026-11-20"))
        val two = charges("Netflix", listOf(1_549, 1_549), listOf("2026-10-05", "2026-11-05")) // monthly needs 3
        assertTrue(RecurringDetector.recurringIds(amazon + two).isEmpty())
    }

    @Test fun `a one-off at a recurring merchant is left out, and store numbers are ignored`() {
        val netflix = charges("NETFLIX #1234", List(3) { 1_549L }, listOf("2026-09-05", "2026-10-05", "2026-11-05"))
        val giftCard = charges("Netflix", listOf(10_000), listOf("2026-11-10"))
        assertEquals(netflix.map { it.id }.toSet(), RecurringDetector.recurringIds(netflix + giftCard))
    }

    @Test fun `a charge labeled by hand makes its merchant recurring for similar amounts`() {
        val gym = charges("Life Time", listOf(18_900, 18_900, 4_500), listOf("2026-10-01", "2026-11-14", "2026-11-20"))
        val ids = RecurringDetector.recurringIds(gym, markedByHand = setOf(gym[0].id))
        assertEquals(setOf(gym[0].id, gym[1].id), ids) // the $45 smoothie isn't the membership
    }
}
