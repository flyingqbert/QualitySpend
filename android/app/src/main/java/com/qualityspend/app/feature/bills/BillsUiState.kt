package com.qualityspend.app.feature.bills

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BillCardActions
import com.qualityspend.shared.display.BillHistoryStats
import com.qualityspend.shared.display.BillLabelChoices
import com.qualityspend.shared.display.BillsEditing
import com.qualityspend.shared.display.BillsSections
import com.qualityspend.shared.display.BillsText
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.actions
import com.qualityspend.shared.display.amountInputText
import com.qualityspend.shared.display.billNowLine
import com.qualityspend.shared.display.billsSections
import com.qualityspend.shared.display.billsWalkthroughDue
import com.qualityspend.shared.display.caption
import com.qualityspend.shared.display.cardDividers
import com.qualityspend.shared.display.content
import com.qualityspend.shared.display.continuesLine
import com.qualityspend.shared.display.earlierCardsLine
import com.qualityspend.shared.display.isWithholding
import com.qualityspend.shared.display.BillsHint
import com.qualityspend.shared.display.labelChoices
import com.qualityspend.shared.display.payeeChanges
import com.qualityspend.shared.display.spokenCaption
import com.qualityspend.shared.display.stats
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import kotlinx.datetime.YearMonth

typealias BillCardModel = com.qualityspend.shared.display.BillCardModel

/** Which label write is under way: its button shows [Creating] ("Creating…") or [Saving] ("Saving…"). */
enum class LabelSave { Creating, Saving }

/**
 * A card's sheet. Right after Add ([setup]) it offers a label; later it has the amount, the 12-month chart, Name, Label and
 * Remove.
 */
@Immutable
data class BillSheetState(
    /** The card as it was when the sheet opened; [billsUiState] keeps it up to date. */
    val card: BillCard,
    /** The month on screen. */
    val month: YearMonth,
    /** Non-null right after Add: whether the card is new or an old one is back. */
    val setup: BillAddResult? = null,
    /** An add opened this sheet: closing it shows its card on the page. */
    val byAdd: Boolean = setup != null,
    val history: BillHistory = BillHistory(emptyList()),
    val loading: Boolean = true,
    val error: String? = null,
    /** The bar tapped (index into [points]); the last month at first. */
    val selected: Int = 11,
    /** What's typed in the amount field ("835.19"). */
    val amountText: String = card.amountInputText,
    val amountError: Boolean = false,
    val saving: Boolean = false,
    val removing: Boolean = false,
    /** The card's label is being saved: from here, the label list or "New label". */
    val labelSave: LabelSave? = null,
    /** A locked past month: the amount can't be changed here (the chart still shows). */
    val locked: Boolean = false,
) {
    val typeId: String get() = card.typeId
    val name: String get() = card.name
    val labelName: String? get() = card.labelName
    /** "Added to your bills", "On your bills until December 2026" or "Now: AT&T". */
    val subtitle: String? get() = setup?.let(BillsText::added) ?: BillsText.until(card) ?: billNowLine(card.name, card.payee)
    /** Withholding: set by hand here, and it carries to the next month; no label. */
    val withholding: Boolean get() = card.isWithholding
    /** A bill whose labeled transaction has posted: the card shows its amount, which can't be typed over. */
    val posted: Boolean get() = card.fromLabel
    /** A bill amount typed in this month: it can be removed (the card shows "—" again). */
    val typed: Boolean get() = card.manual
    val actions: BillCardActions get() = card.actions(locked)
    val editable: Boolean get() = actions.amount

    val points: List<BillPoint> get() = history.points
    val stats: BillHistoryStats get() = history.stats()
    val caption: String? get() = points.getOrNull(selected)?.caption()
    val spokenCaption: String? get() = if (selected in points.indices) points.spokenCaption(selected, name) else null
    /** Index of the month the payee changed in to "Verizon → AT&T". */
    val changes: Map<Int, String> get() = points.payeeChanges()
    /** The months an older card's amounts end at: a line goes after each. */
    val dividers: List<Int> get() = points.cardDividers()
    /** "Includes earlier amounts from Cable." and "Continues on TV from December 2026." */
    val cardLines: List<String> get() = listOfNotNull(points.earlierCardsLine(), history.continuesLine(name))

    fun withHistory(h: BillHistory): BillSheetState =
        copy(history = h, loading = false, error = null, selected = if (loading || selected !in h.points.indices) h.points.lastIndex else selected)
}


/** A sheet that opens in place of the card's sheet (if one is open, closing this goes back to it). */
@Immutable
sealed interface BillsOver {
    /** The label of the open card. */
    data object LabelPicker : BillsOver
    /** A label typed in for the open card. [fromPicker]: closing it goes back to the label list. */
    data class NewLabel(val text: String, val fromPicker: Boolean) : BillsOver
    data class Rename(val typeId: String, val cardName: String, val text: String, val error: FieldProblem? = null, val saving: Boolean = false) : BillsOver
    /** "Add a bill" or "Add withholding" (which has an amount). */
    data class Add(
        val kind: BillKind,
        val month: YearMonth,
        val name: String = "",
        val nameError: FieldProblem? = null,
        val amount: String = "",
        val amountError: Boolean = false,
        val saving: Boolean = false,
    ) : BillsOver
    data class Hint(val about: BillsHint) : BillsOver
    /** "How to use Bills", from the Bill cards hint. */
    data object Guide : BillsOver
}

/** What's wrong with a typed name: the app's own rule, or what the server said ("You already have a card called Gas."). */
@Immutable
sealed interface FieldProblem {
    data object BadName : FieldProblem
    data class Server(val message: String) : FieldProblem
}

/** Where TalkBack goes next, once. */
@Immutable
sealed interface BillsFocus {
    /** The "Suggested" heading, when it shows: after Show suggestions. */
    data object Suggested : BillsFocus
    /** A suggestion that's back because its add failed after its sheet closed; "Add a bill" if it isn't there. */
    data class Suggestion(val key: String) : BillsFocus
}

@Immutable
data class BillsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val bills: List<BillCardModel> = emptyList(),
    val withholding: List<BillCardModel> = emptyList(),
    /** "$3,584.79" */
    val billsTotal: String = "",
    val withholdingTotal: String = "",
    /** The month's math (only with a balance). */
    val balanceBefore: String? = null,
    val left: String? = null,
    val leftNegative: Boolean = false,
    val suggestions: List<BillSuggestion> = emptyList(),
    /** What each section shows: buttons, tools, empty states (shared `billsSections`). */
    val sections: BillsSections = BillsSections(),
    /** The [cardKey] of a card just added: the page scrolls to it once. */
    val revealCard: String? = null,
    val focus: BillsFocus? = null,
    /** See [BillsLocal.pendingIds]. */
    val pendingIds: Map<String, String> = emptyMap(),
    /** "No bills in October 2026": a past month's empty title; null for this month and later ones. */
    val emptyPastTitle: String? = null,
    val sheet: BillSheetState? = null,
    val over: BillsOver? = null,
    /** The labels for the open card: right after Add, and in its label list. */
    val labelChoices: BillLabelChoices? = null,
    /** The walkthrough opens by itself: this person hasn't seen it. */
    val guideDue: Boolean = false,
    val message: UiMessage? = null,
    /** The "Balance before" field ("5005.75"; empty when the month has none). */
    val balanceText: String = "",
    val balanceError: Boolean = false,
    /** A past month: it has a lock, locked until tapped open. */
    val lockable: Boolean = false,
    /** Locked: no "Balance before" field, no amount fields, nothing to add or remove. */
    val locked: Boolean = false,
    /** "November 2026" (the lock's label). */
    val monthTitle: String = "",
) {
    /** The card's place on the page: the same before and after its add is saved. */
    fun cardKey(typeId: String): String = pendingIds[typeId] ?: typeId

    /** Any sheet is open: snackbars go over it. */
    val sheetOpen: Boolean get() = sheet != null || over != null || guideDue
}

sealed interface BillsAction {
    data class Open(val typeId: String) : BillsAction
    data object DismissSheet : BillsAction
    /** Closes the sheet that's in place of the card's. */
    data object DismissOver : BillsAction
    data class SelectBar(val index: Int) : BillsAction
    data object Retry : BillsAction
    data object MessageShown : BillsAction
    /** A snackbar's Undo, with its message's token. */
    data class Undo(val token: Any) : BillsAction

    data class AddSuggestion(val key: String) : BillsAction
    data class HideSuggestion(val key: String) : BillsAction
    data object HideAllSuggestions : BillsAction
    data object ShowSuggestions : BillsAction

    /** Edit or Done in a section's header. */
    data class ToggleEditing(val kind: BillKind) : BillsAction
    /** Bills isn't on screen any more: Spending, Saving or another tab. */
    data object LeftBills : BillsAction
    /** The page scrolled to [BillsUiState.revealCard]. */
    data class CardRevealed(val key: String) : BillsAction
    /** TalkBack was sent to [BillsUiState.focus]. */
    data object FocusMoved : BillsAction

    data class OpenAdd(val kind: BillKind) : BillsAction
    data class EditAddName(val text: String) : BillsAction
    data class EditAddAmount(val text: String) : BillsAction
    data object SaveAdd : BillsAction

    data object OpenLabelPicker : BillsAction
    /** Null: no label. */
    data class PickLabel(val labelId: String?) : BillsAction
    /** Makes the label and ties the open card to it. */
    data class CreateLabel(val name: String) : BillsAction
    data object OpenNewLabel : BillsAction
    data class EditNewLabel(val text: String) : BillsAction
    data object SaveNewLabel : BillsAction

    data object OpenRename : BillsAction
    data class EditRename(val text: String) : BillsAction
    data object SaveRename : BillsAction
    /** Takes the open card off the screen from this month on. */
    data object RemoveCard : BillsAction

    data class OpenHint(val about: BillsHint) : BillsAction
    data object OpenGuide : BillsAction
    /** The walkthrough was left, in any way. */
    data object CloseGuide : BillsAction

    /** The amount field in the sheet. */
    data class EditAmount(val text: String) : BillsAction
    data object SaveAmount : BillsAction
    /** Removes the bill amount typed in for this month. */
    data object RemoveAmount : BillsAction
    /** The "Balance before" field (saved on Done or when it loses focus). */
    data class EditBalance(val text: String) : BillsAction
    data object SaveBalance : BillsAction
    /** A past month's lock: unlock it for changes, or lock it again. */
    data object ToggleLock : BillsAction
}

/** What's only on this screen: the open sheets, what's typed, the unlocked months, the sections being edited. */
data class BillsLocal(
    val sheet: BillSheetState? = null,
    val over: BillsOver? = null,
    val message: UiMessage? = null,
    /** Typed but not saved; null shows the month's saved balance. */
    val balanceDraft: String? = null,
    val balanceError: Boolean = false,
    /** Past months unlocked by hand (they lock again next time Bills opens). */
    val unlocked: Set<YearMonth> = emptySet(),
    /** Null until there's a month. */
    val editing: BillsEditing? = null,
    /** The id of a card just added, to show when its sheet has closed; cleared once used, on a month change and on leaving. */
    val revealCard: String? = null,
    val focus: BillsFocus? = null,
    /** Saved cards added here from a suggestion → the pending id they had, so a card keeps its place on the page. */
    val pendingIds: Map<String, String> = emptyMap(),
)

/** Pure mapper: one month of Bills and the open sheets. [thisMonth]: months before it are locked until tapped open. */
fun billsUiState(
    source: Loadable<BillMonth>,
    labels: List<Label>,
    local: BillsLocal,
    month: YearMonth?,
    thisMonth: YearMonth,
    me: Me? = null,
): BillsUiState {
    val m = source.value
    val past = month != null && month < thisMonth
    val locked = past && month !in local.unlocked
    val content = m?.content()
    // The sheet follows the card (a new label shows at once).
    val sheet = local.sheet?.let { s -> s.copy(card = m?.cards?.firstOrNull { it.typeId == s.typeId } ?: s.card, locked = locked) }
    return BillsUiState(
        loading = m == null && source.error == null,
        error = if (m == null) source.error?.readMessage else null,
        bills = content?.bills.orEmpty(),
        withholding = content?.withholding.orEmpty(),
        billsTotal = content?.billsTotal.orEmpty(),
        withholdingTotal = content?.withholdingTotal.orEmpty(),
        balanceBefore = content?.balanceBefore,
        left = content?.left,
        leftNegative = content?.leftNegative == true,
        suggestions = m?.suggestions.orEmpty(),
        sections = billsSections(m, locked, local.editing),
        revealCard = local.revealCard?.let { local.pendingIds[it] ?: it },
        focus = local.focus,
        pendingIds = local.pendingIds,
        emptyPastTitle = if (past) month?.let(BillsText::emptyPastMonth) else null,
        sheet = sheet,
        over = local.over,
        labelChoices = if (sheet == null || m == null || sheet.withholding) null
        else m.labelChoices(sheet.typeId, sheet.name, labels.sortedBy { it.name.lowercase() }),
        guideDue = billsWalkthroughDue(source, me, sheetOpen = local.sheet != null || local.over != null),
        message = local.message,
        balanceText = local.balanceDraft ?: content?.balanceText.orEmpty(),
        balanceError = local.balanceError,
        lockable = past,
        locked = locked,
        monthTitle = month?.let(Formatters::monthTitle).orEmpty(),
    )
}
