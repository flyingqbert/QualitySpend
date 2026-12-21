package com.qualityspend.shared.display

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.BillAddResult
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.BillStatsAmounts
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.billNameKey
import com.qualityspend.shared.model.statsAmounts
import kotlinx.datetime.YearMonth

/**
 * The card's second line: who was paid ("AT&T"), "From last month" for carried withholding, "Not posted yet" for a
 * typed bill amount; a bill without an amount says whether it has a label. Null for none of these.
 */
val BillCard.subtitle: String? get() = when {
    carried -> "From last month"
    manual -> "Not posted yet"
    amount == null && kind == BillKind.Bill -> if (labelId == null) "No label yet" else "Nothing posted"
    else -> payee?.takeIf { !it.equals(name, ignoreCase = true) }
}

/** "$169.02", "$0.00", or "—" for a month without an amount. */
val BillCard.amountText: String get() = amount?.format() ?: "—"

/** TalkBack / VoiceOver for a card: "Phone, AT&T, $162.55, paid". */
val BillCard.accessibilityText: String get() = listOfNotNull(
    name,
    subtitle,
    amount?.format() ?: "no amount this month",
    if (paid && amount != null) "paid" else null,
).joinToString(", ")

/** The bar chart sheet's numbers, over the months with an amount above $0. */
data class BillHistoryStats(val average: String, val high: String, val low: String)

fun List<BillPoint>.stats(): BillHistoryStats = statsAmounts().text()

/** The chart sheet's numbers: the server's ([BillHistory.summary]), or "—" for each without a month above $0. */
fun BillHistory.stats(): BillHistoryStats = summary.text()

private fun BillStatsAmounts?.text(): BillHistoryStats =
    if (this == null) BillHistoryStats("—", "—", "—") else BillHistoryStats(average.format(), high.format(), low.format())

/**
 * Where the payee changed between months that both name one: index of the month it changed in to "Verizon → AT&T".
 * The chart marks these so a jump that's really a new company reads as one.
 */
fun List<BillPoint>.payeeChanges(): Map<Int, String> {
    val out = mutableMapOf<Int, String>()
    var last: String? = null
    forEachIndexed { i, p ->
        val payee = p.payee ?: return@forEachIndexed
        if (last != null && !payee.equals(last, ignoreCase = true)) out[i] = "$last → $payee"
        last = payee
    }
    return out
}

/** One bar's caption: "Aug 2026 · $455.00 · City Power", with "Cable card" last for an older card's month, or "Aug 2026 · no amount". */
fun BillPoint.caption(): String =
    listOfNotNull(Formatters.monthShort(month), amount?.format() ?: "no amount", payee, cardName?.let { "$it card" }).joinToString(" · ")

/** One bill card, ready to draw (Android and iOS). [amount] "$169.02", "$0.00" or "—"; [quiet]: $0 or nothing (muted). */
data class BillCardModel(
    val typeId: String,
    val name: String,
    val amount: String,
    val quiet: Boolean,
    /** "AT&T" (null when it's just the card's own name). */
    val payee: String?,
    val paid: Boolean,
    val accessibilityText: String,
)

fun BillCard.model() = BillCardModel(
    typeId, name, amountText, quiet = amount == null || amount.cents == 0L,
    payee = subtitle, paid = paid && amount != null && kind == BillKind.Bill, accessibilityText = accessibilityText,
)

/** What Budgets › Bills shows for a loaded month. */
data class BillsContent(
    val bills: List<BillCardModel>,
    val withholding: List<BillCardModel>,
    /** "$3,584.79" */
    val billsTotal: String,
    val withholdingTotal: String,
    /** The month's math (only with a balance from the sheet). */
    val balanceBefore: String?,
    val left: String?,
    val leftNegative: Boolean,
    /** The "Balance before" field's saved value ("5005.75"; empty when the month has none). */
    val balanceText: String,
    /** "November 2026" */
    val monthTitle: String,
) {
    val empty: Boolean get() = bills.isEmpty() && withholding.isEmpty()
}

fun BillMonth.content() = BillsContent(
    bills = bills.map { it.model() },
    withholding = withholding.map { it.model() },
    billsTotal = billsTotal.format(),
    withholdingTotal = withholdingTotal.format(),
    balanceBefore = balanceBefore?.format(),
    left = left?.formatSigned(),
    leftNegative = (left?.cents ?: 0) < 0,
    balanceText = balanceBefore?.plainShort().orEmpty(),
    monthTitle = Formatters.monthTitle(month),
)

/** The card sheet's starting state: its amount field ("" when a posted transaction fills it). */
val BillCard.amountInputText: String get() = amount?.takeIf { !fromLabel }?.plainShort().orEmpty()
val BillCard.isWithholding: Boolean get() = kind == BillKind.Withholding

/** A typed bill or withholding amount: $0 is allowed (nothing held back this month); negative or too large isn't. */
fun billAmountInput(text: String): Money? = Money.parse(text)?.takeIf { it.cents == 0L || GoalMath.isValidAmount(it) }

/** What typing [draft] into "Balance before" means. */
sealed interface BalanceInput {
    /** Not an amount: show the field's error. */
    data object Invalid : BalanceInput
    /** Same as saved: nothing to send. */
    data object Unchanged : BalanceInput
    /** Save it ([amount] null clears it). */
    data class Save(val amount: Money?) : BalanceInput
}

fun BillMonth?.balanceInput(draft: String): BalanceInput {
    val amount = if (draft.isBlank()) null else Money.parse(draft)
    if (draft.isNotBlank() && (amount == null || !GoalMath.isValidAmount(amount.abs))) return BalanceInput.Invalid
    return if (amount == this?.balanceBefore) BalanceInput.Unchanged else BalanceInput.Save(amount)
}

/** One bar of a bill's chart: its height (0.015…1 of the tallest), null for a month with no amount (a dashed stub). */
fun List<BillPoint>.barHeights(): List<Float?> {
    val max = maxOfOrNull { it.amount?.cents ?: 0 }?.coerceAtLeast(1) ?: 1
    return map { p -> p.amount?.cents?.let { (it.toFloat() / max).coerceIn(0.015f, 1f) } }
}

/** "N" for November, under its bar. */
val BillPoint.monthInitial: String get() = month.month.name.take(1)
/** "$455.00", or "" for a month with no amount (the bar's spoken value). */
val BillPoint.amountText: String get() = amount?.format().orEmpty()

/** The sheet's subtitle: "Now: AT&T", or null when the payee is just the card's name. */
fun billNowLine(name: String, payee: String?): String? = payee?.takeIf { !it.equals(name, ignoreCase = true) }?.let { "Now: $it" }

/** [billAmountInput] in cents (Swift sees `Money` only as `Any`). */
fun billAmountInputCents(text: String): Long? = billAmountInput(text)?.cents

// ---------- Bills setup (design/bills-setup/plan.md §5). Fixed words are each app's own strings, but the walkthrough and the hints are here.

/** The server's limits on a card's and a label's name. */
const val BILL_NAME_MAX = 60
const val BILL_LABEL_MAX = 40

/** A typed card name as it will be saved (trimmed, single spaces), or null for "Enter a name, up to 60 characters." */
fun billNameInput(text: String): String? = text.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() && it.length <= BILL_NAME_MAX }

/** The label offered for a card: "Bill: Electricity", cut to the label limit. */
fun suggestedLabelName(cardName: String): String {
    val cut = "Bill: $cardName".take(BILL_LABEL_MAX)
    // Never half of an emoji.
    return (if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut).trimEnd()
}

/** The Create or Use button over the label list. */
data class SuggestedBillLabel(
    val name: String,
    /** The label that exists already (Use: `setLabel`), or null to make it (Create: `createLabel`). */
    val labelId: String?,
    /** `Create "Bill: Electricity"` */
    val button: String,
    /** Under Use only. */
    val helper: String?,
)

/** One label in the list. */
data class BillLabelOption(
    val labelId: String,
    val name: String,
    /** "Fills in Phone", or where an old card's label comes from. */
    val subtitle: String?,
    /** Another card has it: shown as "In use", and can't be picked. */
    val inUse: Boolean,
    /** The card's own label. */
    val current: Boolean,
    /** "Bill: Phone, in use, fills in Phone" (the platform adds "dimmed"). */
    val accessibilityText: String,
)

/**
 * The labels to offer a bill card, in the order to show them: its own, the ones it can take, then the ones in use, each
 * group in the order given ("None" goes before them all). [suggested] null: its label is in use, or is the card's own already.
 */
data class BillLabelChoices(val suggested: SuggestedBillLabel?, val options: List<BillLabelOption>)

/** What the label list shows for card [typeId], called [cardName], in this month. */
fun BillMonth.labelChoices(typeId: String, cardName: String, labels: List<Label>): BillLabelChoices {
    val own = cards.firstOrNull { it.typeId == typeId }?.labelId
    val others = labelUse.filter { it.typeId != typeId }
    val options = labels.map { l ->
        val taken = others.firstOrNull { it.labelId == l.id && it.inUse }?.takeIf { l.id != own }
        val old = others.firstOrNull { it.labelId == l.id && !it.inUse }
        val subtitle = when {
            taken != null -> "Fills in ${taken.cardName}"
            old != null -> "From your old ${old.cardName} card. $cardName's chart will show its past amounts."
            else -> null
        }
        val spoken = if (taken != null) "${l.name}, in use, fills in ${taken.cardName}" else listOfNotNull(l.name, subtitle).joinToString(", ")
        BillLabelOption(l.id, l.name, subtitle, inUse = taken != null, current = l.id == own, spoken)
    }.sortedBy { if (it.current) 0 else if (it.inUse) 2 else 1 } // stable: each group keeps its order
    val name = suggestedLabelName(cardName)
    val existing = options.firstOrNull { it.name.equals(name, ignoreCase = true) }
    val suggested = when {
        existing == null -> SuggestedBillLabel(name, null, "Create \"$name\"", null)
        existing.inUse || existing.current -> null
        else -> SuggestedBillLabel(existing.name, existing.labelId, "Use \"${existing.name}\"", existing.subtitle ?: "You already have this label.")
    }
    return BillLabelChoices(suggested, options)
}

/** A suggested bill's icon; each app draws its own. */
enum class BillIcon { Bolt, Droplet, Flame, Wifi, Tv, Phone, Trash, Shield }

/** Null (no icon) for a suggestion this version doesn't know. */
val BillSuggestion.icon: BillIcon?
    get() = when (key) {
        "electricity" -> BillIcon.Bolt
        "water" -> BillIcon.Droplet
        "gas" -> BillIcon.Flame
        "internet" -> BillIcon.Wifi
        "tv" -> BillIcon.Tv
        "phone" -> BillIcon.Phone
        "trash" -> BillIcon.Trash
        "insurance" -> BillIcon.Shield
        else -> null
    }

/** What a card's sheet offers. A removed card, opened from one of its months, can only have that month's amount changed. */
data class BillCardActions(val amount: Boolean, val nameAndLabel: Boolean, val remove: Boolean)

/**
 * [locked]: a past month that hasn't been unlocked. A [BillCard.pending] card can be renamed, labeled and removed (the
 * repository waits for its add); only its amount waits for the server.
 */
fun BillCard.actions(locked: Boolean) = BillCardActions(
    amount = !locked && !fromLabel && !pending,
    nameAndLabel = endMonth == null,
    remove = !locked && endMonth == null,
)

/** Whether a month shows its add buttons and suggestions. */
fun billsCanAdd(locked: Boolean): Boolean = !locked

/** The walkthrough opens by itself: the month and `me` are here, this person hasn't seen it, and no sheet is open. */
fun billsWalkthroughDue(month: Loadable<BillMonth>, me: Me?, sheetOpen: Boolean): Boolean =
    month.value != null && !sheetOpen && me?.seenGuides?.contains(Me.GUIDE_BILLS) == false

/** What an ⓘ on Bills explains. */
enum class BillsHint { Cards, Withholding, Balance }

data class BillsHintText(val title: String, val paragraphs: List<String>)

/** One page of "How to use Bills"; each app draws its picture. [helper]: muted, under the text. */
data class BillsGuidePage(val title: String, val text: String, val helper: String? = null)

/** The made-up household in the walkthrough's pictures. */
object BillsGuideExample {
    /** Page 1: the suggestion, and the card it becomes. */
    val suggestion = BillSuggestion("internet", "Internet")
    val added: BillCardModel = card(null, posted = false)

    /** Page 2: the transaction, and the card it fills in. */
    const val PAYEE = "Example Net"
    const val CATEGORY = "Utilities"
    val label: String = suggestedLabelName(suggestion.name)
    val amount: String = Money(5_000).format()
    val filledIn: BillCardModel = card(5_000, posted = true)

    /** Page 3: the typed amount, and the posted one that replaces it. */
    const val TYPED_CAPTION = "You type it"
    const val POSTED_CAPTION = "It posts"
    val typed: BillCardModel = card(5_000, posted = false)
    val posted: BillCardModel = card(5_200, posted = true)

    /** Page 4: [balanceBefore] − [bills] − [withholding] = [left]. */
    val balanceBefore: String = Money(100_000).format()
    val bills: String = Money(30_000).format()
    val withholding: String = Money(20_000).format()
    val left: String = Money(50_000).format()

    private fun card(cents: Long?, posted: Boolean) = BillCard(
        "example", suggestion.name, BillKind.Bill, cents?.let(::Money), PAYEE.takeIf { posted },
        paid = posted, fromLabel = posted, labelId = null, labelName = null, manual = cents != null && !posted,
    ).model()
}

/** Bills' sentences made from names and months, its walkthrough and its hints. */
object BillsText {
    const val GUIDE_TITLE = "How to use Bills"
    val guide: List<BillsGuidePage> = listOf(
        BillsGuidePage("Add your bills", "Add a suggested bill, or one of your own. Its card stays every month until you remove it. Once you have cards, tap Edit next to Bills to add more."),
        BillsGuidePage(
            "Labels fill in the amount",
            "Give the card a label, and put that label on the bill's transactions, by hand or with a rule. When one posts, its amount fills in the card.",
        ),
        BillsGuidePage("Type an amount while you wait", "Tap a card and type what you're paying. The posted transaction replaces it."),
        BillsGuidePage(
            "See what's left",
            "Type your balance before bills. Left is that balance, minus your bills and the money you set aside under Withholding.",
            helper = "For help later, tap the info button next to a section.",
        ),
    )

    fun hint(about: BillsHint): BillsHintText = when (about) {
        BillsHint.Cards -> BillsHintText(
            "Bill cards",
            listOf(
                "A card shows one bill's amount for the month. It stays every month until you remove it.",
                "When transactions with the card's label post, the card shows their total and a check.",
                "Until then, you can type what you're paying. The posted amount replaces it.",
                "Tap Edit to add a bill or see suggestions.",
                "Tap a card to see its last 12 months, or to rename or remove it.",
                "If you add a removed bill again, pick its old label to keep its chart.",
            ),
        )
        BillsHint.Withholding -> BillsHintText(
            "Withholding",
            listOf(
                "Money you set aside from this account for later in the month, like a mortgage or a minimum balance.",
                "You type each amount. Next month starts from the same amounts until you change them.",
                "Labels and transactions never change withholding.",
                "Tap Edit to add more. Tap a card to change its amount, or to rename or remove it.",
            ),
        )
        BillsHint.Balance -> BillsHintText(
            "Balance before",
            listOf(
                "Your account balance before this month's bills come out. You type it; it isn't read from your bank.",
                "Left is Balance before, minus Bills, minus Withholding.",
                "Each month has its own. Clear it to hide the math.",
            ),
        )
    }

    /** Above the cards of a section being edited. */
    const val TAP_A_CARD = "Tap a card to rename or remove it."
    /** A section's Edit or Done button. */
    fun edit(button: BillsEditButton): String = when (button) {
        BillsEditButton.Edit -> "Edit"
        BillsEditButton.Done -> "Done"
    }
    /** The button's spoken name: "Edit bills", "Done editing withholding". */
    fun editSpoken(kind: BillKind, button: BillsEditButton): String = when (button) {
        BillsEditButton.Edit -> "Edit ${section(kind)}"
        BillsEditButton.Done -> "Done editing ${section(kind)}"
    }
    /** Announced after a tap on it (iOS and web; Android's button is a live region). [editing]: as it is now. */
    fun editAnnounced(kind: BillKind, editing: Boolean): String = if (editing) "Editing ${section(kind)}" else "Finished editing ${section(kind)}"
    private fun section(kind: BillKind) = when (kind) {
        BillKind.Bill -> "bills"
        BillKind.Withholding -> "withholding"
    }

    /** The setup sheet's subtitle. */
    fun added(result: BillAddResult): String = when (result) {
        BillAddResult.New -> "Added to your bills"
        BillAddResult.Back -> "Back, with its earlier months"
    }
    /** The empty state's title for a past month ("No bills yet" is this month's and later ones'). */
    fun emptyPastMonth(month: YearMonth): String = "No bills in ${Formatters.monthTitle(month)}"
    fun suggestionSpoken(name: String): String = "$name, suggested bill"

    /**
     * Snackbar after a card's label was saved; [card] as `setLabel` or `createLabel` returned it, null without a label.
     * [created]: by `createLabel`. [justAdded]: in the sheet that opened by adding the card.
     */
    fun labelSaved(card: BillCard, justAdded: Boolean, created: Boolean): String? {
        val label = card.labelName ?: return null
        if (justAdded && created) return "${card.name} added. Now put \"$label\" on its transactions."
        return card.labelFrom?.let { "${card.name} fills in from \"$label\", starting ${Formatters.monthTitle(it)}." } ?: "${card.name} now fills in from \"$label\"."
    }
    fun suggestionsHidden(hidden: HiddenBillSuggestions): String =
        hidden.suggestions.singleOrNull()?.takeIf { !hidden.all }?.let { "${it.name} suggestion hidden." } ?: "Suggestions hidden."
    fun removed(removal: BillRemoval): String = "${removal.cardName} removed from ${Formatters.monthTitle(removal.month)} on."

    fun amountField(month: YearMonth): String = "Amount for ${Formatters.monthTitle(month)}"
    fun renameTitle(cardName: String): String = "Rename $cardName"
    fun removeTitle(month: YearMonth): String = "Remove from ${Formatters.monthTitle(month)} on"
    fun removeHelp(kind: BillKind, month: YearMonth): String = when (kind) {
        BillKind.Bill -> "Earlier months stay. Charges from ${Formatters.monthTitle(month)} on won't count here."
        BillKind.Withholding -> "Earlier months stay."
    }
    /** A removed card's subtitle; null for one that isn't. */
    fun until(card: BillCard): String? = card.endMonth?.let { "On your bills until ${Formatters.monthTitle(it)}" }
}

/**
 * The chart's dividers: the indexes of the months with a line after them. An older card's months end there: the next month
 * with an amount is from a card with another name, or no later month has one.
 */
fun List<BillPoint>.cardDividers(): List<Int> {
    val amounts = indices.filter { this[it].amount != null }
    val changes = amounts.zipWithNext().filter { (a, b) -> this[a].cardName?.let(::billNameKey) != this[b].cardName?.let(::billNameKey) }.map { it.first }
    // Nothing to divide after the last bar.
    val end = amounts.lastOrNull()?.takeIf { it < lastIndex && this[it].cardName != null }
    return changes + listOfNotNull(end)
}

/** [caption] as read out, for the bar at [index] of [cardName]'s chart: "Nov 2026, $89.00, Metro Media, last month from Cable" before a divider. */
fun List<BillPoint>.spokenCaption(index: Int, cardName: String): String {
    val p = this[index]
    val card = if (index in cardDividers()) "last month from ${p.cardName ?: cardName}" else p.cardName?.let { "$it card" }
    return listOfNotNull(Formatters.monthShort(p.month), p.amount?.format() ?: "no amount", p.payee, card).joinToString(", ")
}

/** "Includes earlier amounts from Satellite and Cable." (oldest first), or null when every month is the card's own. */
fun List<BillPoint>.earlierCardsLine(): String? {
    val names = filter { it.amount != null }.mapNotNull { it.cardName }.distinctBy(::billNameKey)
    if (names.isEmpty()) return null
    val words = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
    return "Includes earlier amounts from $words."
}

/** "Continues on TV from December 2026." under a removed card's chart; null when its label didn't go on. */
fun BillHistory.continuesLine(cardName: String): String? = continuesOn?.let {
    val next = if (billNameKey(it.cardName) == billNameKey(cardName)) "your new ${it.cardName} card" else it.cardName
    "Continues on $next from ${Formatters.monthTitle(it.month)}."
}
