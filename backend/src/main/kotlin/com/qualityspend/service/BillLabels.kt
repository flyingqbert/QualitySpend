package com.qualityspend.service

import java.time.YearMonth
import java.util.UUID

/** A bill or withholding card. [end] is the first month it's gone (null: not removed); [key] is `bill_name_key(name)`. */
internal data class BillType(
    val id: UUID, val name: String, val key: String, val kind: String, val position: Int,
    val labelId: UUID?, val labelName: String?, val labelFrom: YearMonth?,
    val start: YearMonth?, val end: YearMonth?,
) {
    fun live(m: YearMonth) = end == null || m < end
    fun permanent(m: YearMonth) = start != null && start <= m
}

/** The one with the latest end (a tie: the lowest position). */
internal fun List<BillType>.latestEnded(): BillType? = filter { it.end != null }.sortedBy { it.position }.maxByOrNull { it.end!! }

/**
 * A card tied to a label (`bt`) and each posted transaction (`t`) that label fills it in with: on a shown account, from
 * the card's `label_from` on. Whether the card is on the screen that month is the caller's to check.
 */
internal const val LABELED_TRANSACTIONS =
    """bill_types bt
       JOIN transaction_labels tl ON tl.label_id = bt.label_id AND bt.kind = 'bill'
       JOIN $VISIBLE_TRANSACTIONS t ON t.id = tl.transaction_id AND NOT t.pending AND (bt.label_from IS NULL OR t.date >= bt.label_from)"""

/**
 * Who holds a label, and from which month (design/bills-setup/plan.md §2.4 and §2.8): the one place that decides it.
 * [types] are all of a household's cards, removed ones included, in screen order.
 */
internal class BillLabels(private val types: List<BillType>) {

    /**
     * What a card picking a label in a month would do. With [inUse] cards the pick is refused. Else the [ending] cards
     * (old imports off the screen) end that month, the [losing] ones (which hadn't started counting it) lose the label,
     * and the picking card counts it [from] then on (null: every month). [source]: the old card whose months its chart shows.
     */
    class Pick(val inUse: List<BillType>, val ending: List<BillType>, val losing: List<BillType>, val source: BillType?, val from: YearMonth?)

    /** [showing]: the cards, not removed, on the screen in [month] or later. [by]: the card picking, when there is one. */
    fun pick(label: UUID, month: YearMonth, showing: Set<UUID>, by: UUID? = null): Pick {
        val holders = holders(label, by)
        val (losing, ending) = holders.filter { it.end == null }.partition { it.labelFrom != null && it.labelFrom >= month }
        val source = (holders - losing.toSet()).map { if (it.end == null) it.copy(end = month) else it }.latestEnded()
        return Pick(holders.filter { it.id in showing }, ending, losing, source, source?.end?.let { maxOf(it, month) })
    }

    /** The card that held [t]'s label last before [t] counted it: its chart's months before `label_from` come from there. */
    fun before(t: BillType): BillType? {
        if (t.labelId == null || t.labelFrom == null) return null
        return holders(t.labelId, t.id).filter { it.end != null && it.end <= t.labelFrom }.latestEnded()
    }

    /** The next card to hold a removed card's label; null when it isn't removed or none holds it now. */
    fun after(t: BillType): BillType? {
        if (t.labelId == null || t.end == null) return null
        return holders(t.labelId, t.id).filter { it.labelFrom != null && it.labelFrom >= t.end }
            .minWithOrNull(compareBy({ it.labelFrom }, { it.position }))
    }

    /**
     * For Undo of a remove: another card that would count [label] in the same months as [t] counting it [from] then on
     * again. Cards that already shared it before [t] was removed (while [t] kept it) haven't taken it.
     */
    fun takenSince(t: BillType, label: UUID, from: YearMonth?): BillType? = holders(label, t.id).firstOrNull { other ->
        val overlaps = other.end == null || from == null || other.end > from
        val sharedBefore = t.labelId == label && (other.labelFrom == null || t.end == null || other.labelFrom < t.end)
        overlaps && !sharedBefore
    }

    private fun holders(label: UUID, except: UUID?) = types.filter { it.labelId == label && it.id != except }
}
