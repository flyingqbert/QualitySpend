package com.qualityspend.shared.display

import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import kotlinx.datetime.YearMonth

// Bills' edit mode (design/bills-setup/edit-mode.md): what each section shows (§3), and what turns editing on and off (§4).

/** The button at the end of a section's header; its words are in [BillsText.edit]. */
enum class BillsEditButton { Edit, Done }

/** "No bills yet" in place of the cards, and the buttons inside it. */
data class BillsEmpty(val addBill: Boolean, val showSuggestions: Boolean)

/** What the Bills section shows besides its header and its cards. All false or null: only those. */
data class BillCardsSection(
    val button: BillsEditButton? = null,
    /** "Suggested" with Hide all, and the suggestions. */
    val suggestions: Boolean = false,
    /** "Add a bill", outside the empty state. */
    val addBill: Boolean = false,
    /** "Show suggestions", outside the empty state. */
    val showSuggestions: Boolean = false,
    val empty: BillsEmpty? = null,
    /** [BillsText.TAP_A_CARD], above the cards. */
    val tapACard: Boolean = false,
) {
    /** Anything between the header and the cards. */
    val tools: Boolean get() = suggestions || addBill || showSuggestions || tapACard
}

/** What the Withholding section shows besides its cards. */
data class WithholdingSection(
    /** False: not even its header. */
    val shown: Boolean = false,
    val button: BillsEditButton? = null,
    /** "Money you set aside, …" */
    val whatItIs: Boolean = false,
    val add: Boolean = false,
    val tapACard: Boolean = false,
) {
    val tools: Boolean get() = whatItIs || add || tapACard
}

/** Both sections. [hintShowSuggestions]: "Show suggestions" in the Bill cards hint, which doesn't depend on editing. */
data class BillsSections(
    val bills: BillCardsSection = BillCardsSection(),
    val withholding: WithholdingSection = WithholdingSection(),
    val hintShowSuggestions: Boolean = false,
)

/**
 * What Bills shows. [month] null: not loaded (the skeleton or the error, and nothing here). [locked]: a past month that
 * hasn't been unlocked. Pending cards count.
 */
fun billsSections(month: BillMonth?, locked: Boolean, editing: BillsEditing?): BillsSections {
    if (month == null) return BillsSections()
    val canAdd = billsCanAdd(locked)
    val canRestore = canAdd && month.canRestoreSuggestions
    fun editing(kind: BillKind) = editing != null && editing.month == month.month && editing.isEditing(kind)
    fun button(kind: BillKind) = if (editing(kind)) BillsEditButton.Done else BillsEditButton.Edit

    val some = month.suggestions.isNotEmpty()
    val bills = when {
        month.bills.isEmpty() ->
            if (canAdd && some) BillCardsSection(suggestions = true, addBill = true)
            else BillCardsSection(empty = BillsEmpty(addBill = canAdd, showSuggestions = canRestore))
        !canAdd -> BillCardsSection()
        else -> editing(BillKind.Bill).let { on ->
            BillCardsSection(button(BillKind.Bill), suggestions = on && some, addBill = on, showSuggestions = on && !some && canRestore, tapACard = on)
        }
    }
    val withholding = when {
        month.withholding.isEmpty() -> WithholdingSection(shown = canAdd, whatItIs = canAdd, add = canAdd)
        !canAdd -> WithholdingSection(shown = true)
        else -> editing(BillKind.Withholding).let { on -> WithholdingSection(shown = true, button(BillKind.Withholding), add = on, tapACard = on) }
    }
    return BillsSections(bills, withholding, hintShowSuggestions = canRestore)
}

/** What changes [BillsEditing]. Each comes from a tap or from navigation, never from a server answer. */
sealed interface BillsEditingEvent {
    /** Edit or Done. */
    data class Toggled(val kind: BillKind) : BillsEditingEvent
    /** A suggestion's Add, before its pending card is listed; or Save on a valid form, before the request. */
    data class AddStarted(val kind: BillKind, val month: YearMonth) : BillsEditingEvent
    /** Show suggestions, wherever it was tapped. */
    data class SuggestionsShown(val month: YearMonth) : BillsEditingEvent
    /** Undo of × or Hide all. [month]: the one on screen when they were hidden (the client's Undo keeps it). */
    data class HideUndone(val month: YearMonth) : BillsEditingEvent
    /** The month switcher. */
    data class MonthChanged(val month: YearMonth) : BillsEditingEvent
    /** A past month was locked (not when it was unlocked). */
    data object Locked : BillsEditingEvent
    /** Bills was left: Spending, Saving or another tab. */
    data object LeftBills : BillsEditingEvent
}

/** The sections being edited in [month]. Clients hold the value; nothing saves it. */
data class BillsEditing(val month: YearMonth, val sections: Set<BillKind> = emptySet()) {
    fun isEditing(kind: BillKind): Boolean = kind in sections

    /** The value after [event]. One for another month changes nothing. */
    fun on(event: BillsEditingEvent): BillsEditing = when (event) {
        is BillsEditingEvent.Toggled -> copy(sections = if (isEditing(event.kind)) sections - event.kind else sections + event.kind)
        is BillsEditingEvent.AddStarted -> with(event.kind, event.month)
        is BillsEditingEvent.SuggestionsShown -> with(BillKind.Bill, event.month)
        is BillsEditingEvent.HideUndone -> with(BillKind.Bill, event.month)
        is BillsEditingEvent.MonthChanged -> if (event.month == month) this else BillsEditing(event.month)
        BillsEditingEvent.Locked, BillsEditingEvent.LeftBills -> copy(sections = emptySet())
    }

    private fun with(kind: BillKind, of: YearMonth) = if (of == month) copy(sections = sections + kind) else this
}
