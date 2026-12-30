package com.qualityspend.shared

import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.BulkMessage
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.repo.BulkChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The words for changing several at once (the web's bulk bar, selecting on the phones). */
class BulkDisplayTest {
    @Test fun `checkbox and bar labels`() {
        assertEquals("Select Chipotle, $23.85", BulkDisplay.selectLabel("Chipotle", Money(2385)))
        assertEquals("Select BCU Visa payment, -$1,250.00", BulkDisplay.selectLabel("BCU Visa payment", Money(-125000)))
        assertEquals("Select all 12 shown", BulkDisplay.selectShownLabel(12))
        assertEquals("Select all 1,050 shown", BulkDisplay.selectShownLabel(1050))
        assertEquals("3 selected", BulkDisplay.selectedCount(3))
        assertEquals("1,000 selected", BulkDisplay.selectedCount(1000))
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

    @Test fun `what a change did, and whether it can be undone`() {
        val file = BulkChange.SetCategory("cat-groceries")
        fun filed(updated: Int, reviewed: Int, splits: Int) = BulkDisplay.resultMessage(file, "Groceries", updated, reviewed, splits)
        assertEquals(BulkMessage("Filed 3 as Groceries.", true), filed(3, 0, 0))
        assertEquals(BulkMessage("Filed 3 as Groceries. 3 marked reviewed.", true), filed(3, 3, 0))
        assertEquals(BulkMessage("Filed 2 as Groceries. 1 marked reviewed. 1 split purchase kept its split.", true), filed(2, 1, 1))
        assertEquals(BulkMessage("Filed 1,000 as Groceries. 2 split purchases kept their splits.", true), filed(1000, 0, 2))
        assertEquals(BulkMessage("Split purchases keep their splits. Open one to change it.", false), filed(0, 0, 1))
        assertEquals(BulkMessage("Nothing to change. The list may have changed.", false), filed(0, 0, 0))
        assertEquals(BulkMessage("Added Kids to 3.", true), BulkDisplay.resultMessage(BulkChange.AddLabel("l"), "Kids", 3, 0, 0))
        assertEquals(BulkMessage("Removed Kids from 1.", true), BulkDisplay.resultMessage(BulkChange.RemoveLabel("l"), "Kids", 1, 0, 0))
        assertEquals(BulkMessage("Nothing to change. The list may have changed.", false), BulkDisplay.resultMessage(BulkChange.AddLabel("l"), "Kids", 0, 0, 0))
    }

    @Test fun `the category sheet says what a tap will do`() {
        assertEquals("3 selected", BulkDisplay.categorySubtitle(3, 0, 0))
        assertEquals("3 selected. Marks 1 reviewed. 1 split purchase keeps its split.", BulkDisplay.categorySubtitle(3, 1, 1))
        assertEquals("3 selected. 2 split purchases keep their splits.", BulkDisplay.categorySubtitle(3, 0, 2))
        assertEquals("All 214 matching selected. Marks them reviewed. Split purchases keep their splits.", BulkDisplay.categorySubtitleAllMatching(214))
    }

    @Test fun `selecting on the phones`() {
        assertEquals("0 selected", BulkDisplay.selectedCount(0))
        assertEquals("Search: costco", BulkDisplay.searchCaption("costco"))
        assertEquals("All matching", BulkDisplay.allMatchingCaption(""))
        assertEquals("All matching “costco”", BulkDisplay.allMatchingCaption("costco"))
        assertEquals("Only the 49 loaded rows are selected now.", BulkDisplay.onlyLoadedSelected(49))
        assertEquals("Only 1 loaded row is selected now.", BulkDisplay.onlyLoadedSelected(1))
        assertEquals("1 selected purchase is no longer in this list.", BulkDisplay.noLongerInList(1))
        assertEquals("2 selected purchases are no longer in this list.", BulkDisplay.noLongerInList(2))
        assertEquals("Add label Kids", BulkDisplay.addLabelSpoken("Kids"))
        assertEquals("Remove label Kids", BulkDisplay.removeLabelSpoken("Kids"))
        assertEquals("Select", BulkDisplay.SELECT)
        assertEquals("Cancel", BulkDisplay.CANCEL)
        assertEquals("Cancel selection", BulkDisplay.CANCEL_LABEL)
        assertEquals("Tap purchases to select them.", BulkDisplay.TAP_TO_SELECT)
        assertEquals("Select up to 1,000 at once.", BulkDisplay.TOO_MANY_SELECTED)
        assertEquals("Some of these are no longer there. Check the list and try again.", BulkDisplay.ROWS_GONE)
        assertEquals("These changed since, so there's nothing to undo.", BulkDisplay.UNDO_CLOSED)
    }
}
