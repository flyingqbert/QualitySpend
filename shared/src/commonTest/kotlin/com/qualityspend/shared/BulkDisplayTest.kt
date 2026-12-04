package com.qualityspend.shared

import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The bulk bar's words (web Transactions; iOS if it adds bulk editing). */
class BulkDisplayTest {
    @Test fun `checkbox and bar labels`() {
        assertEquals("Select Chipotle, $23.85", BulkDisplay.selectLabel("Chipotle", Money(2385)))
        assertEquals("Select BCU Visa payment, -$1,250.00", BulkDisplay.selectLabel("BCU Visa payment", Money(-125000)))
        assertEquals("Select all 12 shown", BulkDisplay.selectShownLabel(12))
        assertEquals("3 selected", BulkDisplay.selectedCount(3))
        assertEquals("$86.42 · $212.63 · $41.07", BulkDisplay.selectedAmounts(listOf(Money(8642), Money(21263), Money(4107))))
        assertNull(BulkDisplay.selectedAmounts(List(4) { Money(100) }))
        assertNull(BulkDisplay.selectedAmounts(emptyList()))
    }

    @Test fun `select all matching groups thousands`() {
        assertEquals("Select all 214 matching", BulkDisplay.selectAllMatching(214))
        assertEquals("All 1,000 matching selected", BulkDisplay.allMatchingSelected(1000))
        assertEquals("1,214 match. Narrow the filters to change up to 1,000 at once.", BulkDisplay.tooManyMatching(1214))
    }

    @Test fun `toasts`() {
        assertEquals("Filed 3 as Groceries.", BulkDisplay.filed(3, "Groceries"))
        assertEquals("Added Kids to 1.", BulkDisplay.labelAdded(1, "Kids"))
        assertEquals("Removed Kids from 1,000.", BulkDisplay.labelRemoved(1000, "Kids"))
        assertEquals("Marked 3 reviewed.", BulkDisplay.markedReviewed(3))
        assertEquals("Moved 3 back to Needs review.", BulkDisplay.movedToNeedsReview(3))
        assertEquals("Left 3 out of budgets.", BulkDisplay.excluded(3))
        assertEquals("Counted 3 in budgets again.", BulkDisplay.included(3))
        assertEquals("Put 3 back.", BulkDisplay.undone(3, 0))
        assertEquals("Put 2 back. 1 couldn't be: it's gone or hidden now.", BulkDisplay.undone(2, 1))
        assertEquals("Put 0 back. 2 couldn't be: they're gone or hidden now.", BulkDisplay.undone(0, 2))
    }
}
