package com.qualityspend.shared

import com.qualityspend.shared.display.GoalAmountProblem
import com.qualityspend.shared.display.GoalHistoryWindow
import com.qualityspend.shared.display.GoalInput
import com.qualityspend.shared.display.GoalNameProblem
import com.qualityspend.shared.display.accountName
import com.qualityspend.shared.display.canTakeOut
import com.qualityspend.shared.display.editorAccountOptions
import com.qualityspend.shared.display.freesText
import com.qualityspend.shared.display.goalAccountOptions
import com.qualityspend.shared.display.plainShort
import com.qualityspend.shared.display.positiveAmountText
import com.qualityspend.shared.display.valueText
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The goal editor's field text and parsing, and the goal sheet's derived values. */
class GoalFormDisplayTest {
    private val data = FakeQualitySpendData()
    private val couch = data.goals.first { it.id == FakeQualitySpendData.GOAL_COUCH }

    @Test fun `money and increase fields hold plain text`() {
        assertEquals("1700", Money(170_000).plainShort())
        assertEquals("1700.50", Money(170_050).plainShort())
        assertEquals("2.5", IncreasePlan(IncreaseKind.Percent, 250, 12).valueText())
        assertEquals("5", IncreasePlan(IncreaseKind.Percent, 500, 12).valueText())
        assertEquals("25.50", IncreasePlan(IncreaseKind.Amount, 2550, 12).valueText())
        assertEquals("\$50", positiveAmountText("50"))
        assertNull(positiveAmountText("0"))
        assertNull(positiveAmountText("lots"))
    }

    @Test fun `typed goal fields parse within the server's limits`() {
        assertEquals(GoalMath.LAST_DAY, GoalInput.day("", lastDay = true))
        assertEquals(28, GoalInput.day(" 28 ", lastDay = false))
        assertNull(GoalInput.day("29", lastDay = false))
        assertNull(GoalInput.day("", lastDay = false))
        assertEquals(2, GoalInput.paycheckEvery("2"))
        assertNull(GoalInput.paycheckEvery("0"))
        assertEquals(250L, GoalInput.increaseValue("2.5", IncreaseKind.Percent))
        assertNull(GoalInput.increaseValue("0", IncreaseKind.Percent))
        assertNull(GoalInput.increaseValue((GoalMath.PERCENT_MAX_BP / 100 + 1).toString(), IncreaseKind.Percent))
        assertEquals(2500L, GoalInput.increaseValue("25", IncreaseKind.Amount))
        assertEquals(12, GoalInput.increaseMonths("12"))
        assertNull(GoalInput.increaseMonths("0"))
        assertNull(GoalInput.increaseMonths((GoalMath.INCREASE_MONTHS_MAX + 1).toString()))
        assertEquals(GoalAmountProblem.Missing, GoalInput.amountProblem(""))
        assertEquals(GoalAmountProblem.Missing, GoalInput.amountProblem("0"))
        assertNull(GoalInput.amountProblem("1200"))
        assertEquals(GoalNameProblem.Blank, GoalInput.nameProblem("  "))
        assertEquals(GoalNameProblem.TooLong, GoalInput.nameProblem("x".repeat(GoalMath.NAME_MAX + 1)))
        assertNull(GoalInput.nameProblem("Couch"))
    }

    @Test fun `goal accounts are shown depository accounts, plus a hidden current one marked unavailable`() {
        val all = data.connections.flatMap { it.accounts }
        assertEquals(all.filter { it.canHoldGoal }.map { it.id }, goalAccountOptions(data.connections).map { it.id })
        val hiddenId = couch.accountId!!
        val hidden = data.connections.map { c -> c.copy(accounts = c.accounts.map { if (it.id == hiddenId) it.copy(shown = false) else it }) }
        assertTrue(goalAccountOptions(hidden).none { it.id == hiddenId })
        val editor = editorAccountOptions(hidden, hiddenId)
        assertEquals(hiddenId, editor.first().id)
        assertTrue(editor.first().unavailable)
        assertEquals(goalAccountOptions(hidden), editorAccountOptions(hidden, null))
    }

    @Test fun `goal sheet values`() {
        val accounts = data.connections.flatMap { it.accounts }
        assertEquals("Checking ••0000", couch.accountName(accounts))
        assertNull(couch.accountName(null))
        assertTrue(couch.canTakeOut)
        assertEquals("\$1,700", couch.freesText)
        val empty = couch.copy(saved = Money.ZERO)
        assertFalse(empty.canTakeOut)
        assertNull(empty.freesText)
        assertFalse(couch.copy(status = GoalStatus.Completed).canTakeOut)
    }

    @Test fun `history shows five, then all, then pages from the server`() {
        assertEquals(GoalHistoryWindow(5, 7, showAll = false, hasMore = false), GoalHistoryWindow.of(7, showingAll = false, serverHasMore = false))
        assertEquals(GoalHistoryWindow(3, 0, showAll = false, hasMore = false), GoalHistoryWindow.of(3, showingAll = false, serverHasMore = false))
        assertEquals(GoalHistoryWindow(5, 0, showAll = true, hasMore = false), GoalHistoryWindow.of(20, showingAll = false, serverHasMore = true))
        assertEquals(GoalHistoryWindow(20, 0, showAll = false, hasMore = true), GoalHistoryWindow.of(20, showingAll = true, serverHasMore = true))
        assertEquals(GoalHistoryWindow(7, 0, showAll = false, hasMore = false), GoalHistoryWindow.of(7, showingAll = true, serverHasMore = false))
    }
}
