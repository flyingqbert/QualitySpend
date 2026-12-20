package com.qualityspend.shared.model

import kotlinx.datetime.YearMonth

/** Which section of Budgets › Bills a card sits in. */
enum class BillKind(val wire: String) {
    Bill("bill"),
    /** Money held back for payments later in the month (mortgage, a minimum balance). */
    Withholding("withholding");

    companion object {
        fun parse(s: String): BillKind = entries.firstOrNull { it.wire == s } ?: Bill
    }
}

/**
 * One bill card for a month. [amount] null: nothing that month ("—"). [fromLabel]: the amount is the sum of the
 * month's posted transactions with [labelId], so it can't be typed over. [manual]: typed in while paying, until the
 * transaction posts. [payee]: who was paid ("AT&T").
 */
data class BillCard(
    val typeId: String,
    val name: String,
    val kind: BillKind,
    val amount: Money?,
    val payee: String?,
    val paid: Boolean,
    val fromLabel: Boolean,
    val labelId: String?,
    val labelName: String?,
    /** Withholding shown from last month (this month's isn't set yet). */
    val carried: Boolean = false,
    /** A bill amount typed in while paying it; the posted transaction replaces it. */
    val manual: Boolean = false,
    /** The first month a removed card is no longer on the screen; null: it isn't removed. */
    val endMonth: YearMonth? = null,
    /** The first month [labelId] counts for (it came from an old card); null: every month, or no label. */
    val labelFrom: YearMonth? = null,
) {
    /** Just added, and the server hasn't answered: no chart to load yet. */
    val pending: Boolean get() = typeId.startsWith(PENDING_PREFIX)

    internal companion object {
        const val PENDING_PREFIX = "pending-"
    }
}

/** A suggested bill ("electricity", "Electricity"). The server owns the list, its order and when it shows. */
data class BillSuggestion(val key: String, val name: String)

/**
 * A label a card holds, for the label picker. [inUse]: that card is on the screen this month or later, so another can't
 * pick the label. Else it's the old card whose months the chart of a card picking the label will show.
 */
data class BillLabelUse(val labelId: String, val typeId: String, val cardName: String, val inUse: Boolean)

/** Budgets › Bills for one month: cards in their fixed order, and the balance they come out of (if known). */
data class BillMonth(
    val month: YearMonth,
    val cards: List<BillCard>,
    val balanceBefore: Money?,
    /** The server's totals (null from an older server or the fakes): used while [cards] and [balanceBefore] still match. */
    val figures: BillMonthFigures? = null,
    /** Suggested bills to offer, in order; empty outside this month and the next (and from an older server). */
    val suggestions: List<BillSuggestion> = emptyList(),
    /** "Show suggestions" has something to bring back. */
    val canRestoreSuggestions: Boolean = false,
    val labelUse: List<BillLabelUse> = emptyList(),
) {
    val bills: List<BillCard> get() = cards.filter { it.kind == BillKind.Bill }
    val withholding: List<BillCard> get() = cards.filter { it.kind == BillKind.Withholding }
    val billsTotal: Money get() = serverFigures?.billsTotal ?: localBillsTotal
    val withholdingTotal: Money get() = serverFigures?.withholdingTotal ?: localWithholdingTotal
    /** What's left after bills and withholding (the sheet's "Account Balance (New)"); null without a balance. */
    val left: Money? get() = serverFigures?.let { it.left } ?: localLeft

    private val serverFigures: BillMonthFigures? get() = figures?.takeIf { it.cards == cards && it.balanceBefore == balanceBefore }
    internal val localBillsTotal: Money get() = Money(bills.sumOf { it.amount?.cents ?: 0 })
    internal val localWithholdingTotal: Money get() = Money(withholding.sumOf { it.amount?.cents ?: 0 })
    internal val localLeft: Money? get() = balanceBefore?.let { Money(it.cents - localBillsTotal.cents - localWithholdingTotal.cents) }
}

/** One month of a bill card's history (the bar chart). [cardName]: the older card the month comes from, when it has another name. */
data class BillPoint(val month: YearMonth, val amount: Money?, val payee: String?, val cardName: String? = null)

/** The next card to hold a removed card's label, and the month it counts from. */
data class BillContinuesOn(val cardName: String, val month: YearMonth)

/** Average / high / low over the months with an amount above $0 (the average in whole cents, rounded down); null with none. */
fun List<BillPoint>.statsAmounts(): BillStatsAmounts? {
    val real = mapNotNull { it.amount?.cents?.takeIf { c -> c > 0 } }
    if (real.isEmpty()) return null
    return BillStatsAmounts(Money(real.sum() / real.size), Money(real.max()), Money(real.min()))
}

/**
 * A bill card's chart: 12 months, oldest first, and its numbers ([summary] is the server's from
 * `GET /v1/bill-types/{id}/chart`; worked out here by default, for the fakes).
 */
data class BillHistory(
    val points: List<BillPoint>,
    val summary: BillStatsAmounts? = points.statsAmounts(),
    /** Where a removed card's label went; null when it isn't removed, or no later card holds the label. */
    val continuesOn: BillContinuesOn? = null,
) {
    /** False: "No amounts yet" replaces the chart. */
    val hasAmounts: Boolean get() = points.any { it.amount != null }
}

/**
 * A card to add, from `BillsRepository.newCard`. One with a [suggestionKey] shows at once as [pendingId] while it's sent.
 * [amount]: withholding's amount for [month] (required there, null for a bill). Adding the same one again is safe: the
 * server knows it by its [createId].
 */
data class NewBillCard(
    val month: YearMonth,
    val kind: BillKind,
    val name: String,
    val amount: Money?,
    val suggestionKey: String?,
    val createId: String,
) {
    /** [BillCard.typeId] until the server answers. */
    val pendingId: String get() = BillCard.PENDING_PREFIX + createId
}

/** What adding a name did. */
enum class BillAddResult(val wire: String) {
    New("new"),
    /** An old import with that name is on the screen again, with its label and earlier months. */
    Back("back");

    companion object {
        fun parse(s: String): BillAddResult = entries.firstOrNull { it.wire == s } ?: New
    }
}

/** The added card: [typeId] replaces [NewBillCard.pendingId]. [month]: as the server sent it with the card in it. */
data class AddedBillCard(val typeId: String, val result: BillAddResult, val month: BillMonth)

/** A card removed from [month] on; hand it to `BillsRepository.undoRemove`. [canUndo] false: it was already removed. */
class BillRemoval internal constructor(
    val typeId: String,
    val cardName: String,
    val month: YearMonth,
    internal val previous: com.qualityspend.shared.api.BillTypePreviousDto?,
    /** Where the card sat in each loaded month, so Undo shows it at once. */
    internal val cards: Map<YearMonth, IndexedValue<BillCard>> = emptyMap(),
) {
    val canUndo: Boolean get() = previous != null
}

/** The suggestions a hide took off the screen; hand it to `BillsRepository.restoreSuggestions` for Undo. */
class HiddenBillSuggestions internal constructor(
    val suggestions: List<BillSuggestion>,
    /** "Hide all", rather than one card's ×. */
    val all: Boolean,
    /** Each loaded month's suggestions before the hide. */
    internal val before: Map<YearMonth, List<BillSuggestion>> = emptyMap(),
)

private val NAME_SPACES = Regex("[ \\t\\n\u000B\u000C\\r\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+")

/**
 * How two card names are compared: runs of spaces (non-breaking ones too) become one, trimmed, lowercase. A copy of the
 * server's `bill_name_key`, which is the rule: here it only decides what shows until the server answers.
 */
fun billNameKey(name: String): String = name.replace(NAME_SPACES, " ").trim(' ').lowercase()
