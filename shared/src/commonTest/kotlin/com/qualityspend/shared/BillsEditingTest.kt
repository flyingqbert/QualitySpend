package com.qualityspend.shared

import com.qualityspend.shared.display.BillsEditButton
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.BillsEditingEvent
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.billsSections
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.YearMonth

/** Bills' edit mode: design/bills-setup/edit-mode.md §3 (what shows), §4 (the mode) and §5 (its words). */
class BillsEditingTest {
    private val month = BillsEditTable.month
    private val other = YearMonth(2027, 1)
    private val off = BillsEditing(month)
    private val both = BillsEditing(month, BillKind.entries.toSet())

    @Test fun `every row of the plan's tables`() {
        assertEquals((1..10).map { "B$it" } + (1..6).map { "W$it" }, BillsEditTable.rows.map { it.name })
        BillsEditTable.rows.forEach { row ->
            row.cases.forEach { c ->
                val shown = c.shown()
                if (row.kind == BillKind.Bill) assertEquals(row.bills, shown.bills, "${row.name}: $c") else assertEquals(row.withholding, shown.withholding, "${row.name}: $c")
            }
        }
    }

    @Test fun `each set of inputs is in exactly one row`() {
        BillKind.entries.forEach { kind ->
            val cases = BillsEditTable.rows.filter { it.kind == kind }.flatMap { it.cases }
            assertEquals(cases.size, cases.toSet().size)
            // Loaded: locked, no / one / a pending card, suggestions, can restore, this section on, the other one on. Not loaded: locked and the two modes.
            // Withholding's rows name fewer inputs, and leave the rest as "any".
            assertEquals(2 * 3 * 2 * 2 * 2 * 2 + 2 * 2 * 2, cases.size)
        }
    }

    @Test fun `the hint brings suggestions back in any month that isn't locked`() {
        val m = BillMonth(month, emptyList(), null, canRestoreSuggestions = true)
        assertTrue(billsSections(m, locked = false, editing = null).hintShowSuggestions)
        assertFalse(billsSections(m, locked = true, editing = both).hintShowSuggestions)
        assertFalse(billsSections(null, locked = false, editing = both).hintShowSuggestions)
    }

    @Test fun `a mode of another month doesn't show`() {
        val m = BillMonth(other, listOf(BillsEditTable.card("a")), null)
        assertEquals(BillsEditButton.Edit, billsSections(m, locked = false, editing = both).bills.button)
    }

    @Test fun `Toggled flips its own section`() {
        assertEquals(setOf(BillKind.Bill), off.on(BillsEditingEvent.Toggled(BillKind.Bill)).sections)
        assertEquals(listOf(true, false), BillKind.entries.map { off.on(BillsEditingEvent.Toggled(BillKind.Bill)).isEditing(it) })
        assertEquals(setOf(BillKind.Withholding), both.on(BillsEditingEvent.Toggled(BillKind.Bill)).sections)
    }

    @Test fun `AddStarted turns its section on`() {
        BillKind.entries.forEach { kind ->
            assertEquals(setOf(kind), off.on(BillsEditingEvent.AddStarted(kind, month)).sections)
            assertEquals(both, both.on(BillsEditingEvent.AddStarted(kind, month)))
            assertEquals(off, off.on(BillsEditingEvent.AddStarted(kind, other)))
        }
    }

    @Test fun `SuggestionsShown and HideUndone turn Bills on`() {
        assertEquals(setOf(BillKind.Bill), off.on(BillsEditingEvent.SuggestionsShown(month)).sections)
        assertEquals(off, off.on(BillsEditingEvent.SuggestionsShown(other)))
        assertEquals(setOf(BillKind.Bill), off.on(BillsEditingEvent.HideUndone(month)).sections)
        assertEquals(off, off.on(BillsEditingEvent.HideUndone(other)))
    }

    @Test fun `MonthChanged turns both off, but the same month changes nothing`() {
        assertEquals(BillsEditing(other), both.on(BillsEditingEvent.MonthChanged(other)))
        assertEquals(both, both.on(BillsEditingEvent.MonthChanged(month)))
    }

    @Test fun `Locked and LeftBills turn both off`() {
        assertEquals(off, both.on(BillsEditingEvent.Locked))
        assertEquals(off, both.on(BillsEditingEvent.LeftBills))
    }

    @Test fun `the button's words and the hints`() {
        assertEquals(listOf("Edit", "Done"), BillsEditButton.entries.map(BillsText::edit))
        assertEquals(
            listOf("Edit bills", "Done editing bills", "Edit withholding", "Done editing withholding"),
            BillKind.entries.flatMap { k -> BillsEditButton.entries.map { BillsText.editSpoken(k, it) } },
        )
        assertEquals(
            listOf("Editing bills", "Finished editing bills", "Editing withholding", "Finished editing withholding"),
            BillKind.entries.flatMap { k -> listOf(true, false).map { BillsText.editAnnounced(k, it) } },
        )
        assertEquals("Tap Edit to add a bill or see suggestions.", BillsText.hint(BillsHint.Cards).paragraphs[3])
        assertEquals("Tap Edit to add more. Tap a card to change its amount, or to rename or remove it.", BillsText.hint(BillsHint.Withholding).paragraphs.last())
    }
}
