package com.qualityspend.shared

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.BreakdownLine
import com.qualityspend.shared.display.BreakdownLineKind
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.formatSigned
import com.qualityspend.shared.display.freeToSpend
import com.qualityspend.shared.display.nextContribution
import com.qualityspend.shared.display.setAsideBreakdown
import com.qualityspend.shared.display.setAsideIn
import com.qualityspend.shared.display.spendable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.isPaused
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetAsideTest {
    private val data = FakeQualitySpendData()
    /** "Checking ••0000": $7,184.07 balance, $7,134.07 available ($50.00 pending). */
    private val checking = data.sampleBank.accounts.single()
    private val accounts = data.connections.flatMap { it.accounts }
    private val couchOnly = listOf(data.couch, data.trip.copy(accountId = "elsewhere"))
    private val tooMuch = listOf(data.couch.copy(saved = Money(900_000)))

    @Test fun `free to spend is available minus what goals hold`() {
        assertEquals(Money(713_407), checking.spendable)
        assertNull(data.bcuVisa.spendable)
        assertEquals(Money(170_000), checking.setAsideIn(couchOnly))
        // Completed goals release their money; without goals loaded, the server's number is used.
        assertEquals(Money.ZERO, checking.setAsideIn(listOf(data.couch.copy(status = GoalStatus.Completed))))
        assertEquals(Money(12_300), checking.copy(setAside = Money(12_300)).setAsideIn(null))
        assertEquals(Money(543_407), checking.freeToSpend(Money(170_000)))
    }

    @Test fun `breakdown starts from the row's balance and its lines add up to free to spend`() {
        val b = checking.setAsideBreakdown(data.goals, AmountVisibility.Shown)!!
        assertEquals(
            listOf(
                BreakdownLine("Balance", "\$7,184.07", BreakdownLineKind.Balance),
                BreakdownLine("Pending", "(\$50.00)", BreakdownLineKind.Subtraction),
                BreakdownLine("Couch", "(\$1,700.00)", BreakdownLineKind.Subtraction),
                BreakdownLine("Summer trip", "(\$3,000.00)", BreakdownLineKind.Subtraction),
            ),
            b.lines,
        )
        assertEquals("\$2,434.07", b.freeText) // 7,184.07 − 50 − 1,700 − 3,000
        assertFalse(b.over)
        assertEquals("Balance \$7,184.07, pending \$50.00, Couch \$1,700.00 set aside, Summer trip \$3,000.00 set aside, free to spend \$2,434.07", b.accessibilityText)

        val over = checking.setAsideBreakdown(tooMuch, AmountVisibility.Shown)!!
        assertTrue(over.over)
        assertEquals("−\$1,865.93", over.freeText)
        assertEquals("\$1,865.93 more set aside than in the account", over.overText)
        assertNull(checking.setAsideBreakdown(emptyList(), AmountVisibility.Shown))
    }

    @Test fun `breakdown is never missing while the row says set aside`() {
        // Goals not loaded (or failed): one "Set aside" line from the server's total.
        val server = checking.copy(setAside = Money(470_000)).setAsideBreakdown(null, AmountVisibility.Shown)!!
        assertEquals(BreakdownLine("Set aside", "(\$4,700.00)", BreakdownLineKind.Subtraction), server.lines.last())
        assertEquals("\$2,434.07", server.freeText)
        assertNull(checking.setAsideBreakdown(null, AmountVisibility.Shown)) // nothing set aside
        // No balance reported yet: the goals, and "Not reported yet".
        val noBalance = checking.copy(balance = null, available = null).setAsideBreakdown(couchOnly, AmountVisibility.Shown)!!
        assertEquals(listOf("Couch"), noBalance.lines.map { it.label })
        assertEquals("Not reported yet", noBalance.freeText)
        assertNull(noBalance.free)
        // Only "available" reported: it's the first line.
        assertEquals("Available (balance not reported)", checking.copy(balance = null).setAsideBreakdown(couchOnly, AmountVisibility.Shown)!!.lines.first().label)
        // The bank shows more available than the balance: a neutral adjustment that adds, and the lines still add up.
        val adjusted = checking.copy(available = Money(720_407)).setAsideBreakdown(couchOnly, AmountVisibility.Shown)!!
        assertEquals(BreakdownLine("Bank adjustment", "+\$20.00", BreakdownLineKind.Adjustment), adjusted.lines[1])
        assertEquals("\$5,504.07", adjusted.freeText) // 7,184.07 + 20 − 1,700
    }

    @Test fun `account row says what's set aside and what's free`() {
        val row = checking.balanceDisplay(Money(170_000), AmountVisibility.Shown)
        assertEquals("\$1,700.00 set aside", row.setAsideText)
        assertEquals("\$5,434.07 free to spend", row.detailText)
        assertFalse(row.freeOver)
        assertEquals("Checking ••0000, checking, balance \$7,184.07, \$1,700.00 set aside, \$5,434.07 free to spend", row.accessibilityLabel)
        val over = checking.balanceDisplay(Money(900_000), AmountVisibility.Shown)
        assertTrue(over.freeOver)
        assertEquals("−\$1,865.93 free to spend", over.detailText)
        assertNull(checking.balanceDisplay(visibility = AmountVisibility.Shown).setAsideText)
        assertEquals("\$7,134.07 available", checking.balanceDisplay(visibility = AmountVisibility.Shown).detailText)
    }

    @Test fun `formatSigned uses a true minus below zero and no sign above it`() {
        assertEquals("\$12.00", Money(1_200).formatSigned())
        assertEquals("\u2212\$12.00", Money(-1_200).formatSigned())
    }

    @Test fun `paused means an active goal without an account that can hold it`() {
        val couch = data.couch
        assertFalse(couch.isPaused(accounts))
        assertTrue(couch.copy(accountId = null).isPaused(accounts))
        assertTrue(couch.copy(accountId = "gone").isPaused(accounts))
        assertTrue(couch.isPaused(accounts.map { if (it.id == couch.accountId) it.copy(shown = false) else it }))
        assertTrue(couch.copy(accountId = FakeQualitySpendData.ACCOUNT_BCU).isPaused(accounts)) // a card can't hold a goal
        assertFalse(data.trip.copy(accountId = null).isPaused(accounts)) // reached: nothing to pause
        assertEquals("Paused: pick an account", couch.copy(accountId = "gone").display(data.today, accounts).statusText)
        assertNull(couch.copy(accountId = "gone").nextContribution(data.today, accounts))
    }
}
