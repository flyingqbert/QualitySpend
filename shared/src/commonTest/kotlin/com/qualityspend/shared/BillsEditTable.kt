package com.qualityspend.shared

import com.qualityspend.shared.display.BillCardsSection
import com.qualityspend.shared.display.BillsEditButton.Done
import com.qualityspend.shared.display.BillsEditButton.Edit
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.BillsEditingEvent
import com.qualityspend.shared.display.BillsEmpty
import com.qualityspend.shared.display.BillsSections
import com.qualityspend.shared.display.WithholdingSection
import com.qualityspend.shared.display.billsSections
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillSuggestion
import kotlinx.datetime.YearMonth

/** The tables of design/bills-setup/edit-mode.md §3, row by row, for the tests here and the web's golden file. */
internal object BillsEditTable {
    val month = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)

    fun card(id: String, kind: BillKind = BillKind.Bill) =
        BillCard(id, id, kind, amount = null, payee = null, paid = false, fromLabel = false, labelId = null, labelName = null)

    /** One set of inputs. */
    data class Case(val month: BillMonth?, val locked: Boolean, val editing: BillsEditing) {
        fun shown(): BillsSections = billsSections(month, locked, editing)
    }

    /** One row. An input left null is the plan's "any". */
    class Row(
        val name: String, val kind: BillKind, private val loaded: Boolean, private val locked: Boolean?, private val cards: Boolean?,
        private val suggestions: Boolean? = null, private val canRestore: Boolean? = null, private val editing: Boolean? = null,
        val bills: BillCardsSection? = null, val withholding: WithholdingSection? = null,
    ) {
        /** Every combination of its inputs; "1+" cards are one, and one that's still pending. The other section is on and off, too. */
        val cases: List<Case> = buildList {
            fun Boolean?.each() = this?.let(::listOf) ?: listOf(false, true)
            for (l in locked.each()) for (c in cards.each()) for (s in suggestions.each()) for (r in canRestore.each()) for (e in editing.each()) for (other in listOf(false, true)) {
                val on = BillsEditing(month, BillKind.entries.filter { if (it == kind) e else other }.toSet())
                if (!loaded) { add(Case(null, l, on)); continue }
                for (id in if (c) listOf("a", "pending-1") else listOf(null)) {
                    add(Case(BillMonth(month, listOfNotNull(id?.let { card(it, kind) }), null, suggestions = if (s) listOf(BillSuggestion("tv", "TV")) else emptyList(), canRestoreSuggestions = r), l, on))
                }
            }
        }.distinct()
    }

    private fun b(
        name: String, loaded: Boolean = true, locked: Boolean? = false, cards: Boolean? = null, suggestions: Boolean? = null, canRestore: Boolean? = null,
        editing: Boolean? = null, shows: BillCardsSection = BillCardsSection(),
    ) = Row(name, BillKind.Bill, loaded, locked, cards, suggestions, canRestore, editing, bills = shows)

    private fun w(name: String, loaded: Boolean = true, locked: Boolean? = false, items: Boolean? = null, editing: Boolean? = null, shows: WithholdingSection) =
        Row(name, BillKind.Withholding, loaded, locked, items, editing = editing, withholding = shows)

    val rows = listOf(
        b("B1", loaded = false, locked = null),
        b("B2", locked = true, cards = false, shows = BillCardsSection(empty = BillsEmpty(addBill = false, showSuggestions = false))),
        b("B3", locked = true, cards = true),
        b("B4", cards = false, suggestions = true, shows = BillCardsSection(suggestions = true, addBill = true)),
        b("B5", cards = false, suggestions = false, canRestore = true, shows = BillCardsSection(empty = BillsEmpty(addBill = true, showSuggestions = true))),
        b("B6", cards = false, suggestions = false, canRestore = false, shows = BillCardsSection(empty = BillsEmpty(addBill = true, showSuggestions = false))),
        b("B7", cards = true, editing = false, shows = BillCardsSection(Edit)),
        b("B8", cards = true, suggestions = true, editing = true, shows = BillCardsSection(Done, suggestions = true, addBill = true, tapACard = true)),
        b("B9", cards = true, suggestions = false, canRestore = true, editing = true, shows = BillCardsSection(Done, addBill = true, showSuggestions = true, tapACard = true)),
        b("B10", cards = true, suggestions = false, canRestore = false, editing = true, shows = BillCardsSection(Done, addBill = true, tapACard = true)),
        w("W1", loaded = false, locked = null, shows = WithholdingSection()),
        w("W2", locked = true, items = false, shows = WithholdingSection()),
        w("W3", locked = true, items = true, shows = WithholdingSection(shown = true)),
        w("W4", items = false, shows = WithholdingSection(shown = true, whatItIs = true, add = true)),
        w("W5", items = true, editing = false, shows = WithholdingSection(shown = true, button = Edit)),
        w("W6", items = true, editing = true, shows = WithholdingSection(shown = true, button = Done, add = true, tapACard = true)),
    )

    /** Events in order, from [month] with nothing on; the golden file has the mode after each. */
    val sequences: List<Pair<String, List<BillsEditingEvent>>> = listOf(
        "Edit and Done, one section at a time" to listOf(
            BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.Toggled(BillKind.Withholding), BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.Toggled(BillKind.Withholding),
        ),
        "adding keeps a section on until Done" to listOf(
            BillsEditingEvent.AddStarted(BillKind.Bill, month), BillsEditingEvent.AddStarted(BillKind.Bill, month),
            BillsEditingEvent.AddStarted(BillKind.Withholding, month), BillsEditingEvent.Toggled(BillKind.Bill),
        ),
        "hide, Done, then Undo" to listOf(BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.HideUndone(month)),
        "Undo after a month change does nothing there" to listOf(
            BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.MonthChanged(january), BillsEditingEvent.HideUndone(month),
            BillsEditingEvent.MonthChanged(month), BillsEditingEvent.HideUndone(month),
        ),
        "events for another month" to listOf(
            BillsEditingEvent.AddStarted(BillKind.Withholding, january), BillsEditingEvent.SuggestionsShown(january), BillsEditingEvent.SuggestionsShown(month),
            BillsEditingEvent.MonthChanged(month),
        ),
        "locking ends both" to listOf(BillsEditingEvent.Toggled(BillKind.Withholding), BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.Locked),
        "leaving Bills ends both" to listOf(BillsEditingEvent.Toggled(BillKind.Withholding), BillsEditingEvent.Toggled(BillKind.Bill), BillsEditingEvent.LeftBills),
    )
}
