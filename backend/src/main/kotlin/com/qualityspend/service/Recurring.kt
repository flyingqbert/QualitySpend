package com.qualityspend.service

import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs

/**
 * Finds recurring payments (subscriptions, bills, daycare) in someone's history: a merchant charged at a
 * steady interval (weekly, every 2 weeks, monthly, quarterly or yearly) for similar amounts. Pure, so
 * it's tested without a database; [RecurringTagger] applies the result.
 */
object RecurringDetector {
    /** One positive charge. [pending] charges count for membership like any other; [usualAmount] and Upcoming's spread leave them out. */
    data class Charge(val id: UUID, val merchant: String, val date: LocalDate, val amountCents: Long, val pending: Boolean = false)

    /** Allowed gap between charges, in days, for each cadence (loose: bills slide around weekends). */
    enum class Cadence(val days: IntRange) {
        Weekly(6..8), Biweekly(13..16), Monthly(26..35), Quarterly(84..98), Yearly(350..380),
    }

    /**
     * One merchant's recurring charges. [charges] are newest first (on one date: by id, descending). [cadence] and
     * [gapDays] (the median gap) are null when the charges don't repeat steadily (a merchant taught by hand that hasn't
     * shown an interval yet). [taught]: someone labeled one of its charges Recurring by hand. [detected]: the
     * merchant's history repeats steadily on its own (not only because it was taught).
     */
    data class Series(
        val key: String,
        val merchant: String,
        val charges: List<Charge>,
        val cadence: Cadence?,
        val gapDays: Int?,
        val taught: Boolean,
        val detected: Boolean,
    )

    /** Bump when [merchantKey]'s normalization changes: stored keys (recurring_dismissals) are re-keyed on start. */
    const val MERCHANT_KEY_VERSION = 1

    /** "STARBUCKS #1234 " and "Starbucks" are the same merchant. */
    fun merchantKey(merchant: String): String =
        merchant.lowercase().replace(Regex("""#\s*\d+"""), " ").replace(Regex("""\s+"""), " ").trim()

    /**
     * Ids of charges that belong to a recurring series. [markedByHand] = charges someone labeled
     * Recurring themselves: their merchant counts as recurring, and other charges from it near the
     * same amount join the series even before a steady interval shows up.
     */
    fun recurringIds(charges: List<Charge>, markedByHand: Set<UUID> = emptySet()): Set<UUID> =
        series(charges, markedByHand).flatMap { s -> s.charges.map(Charge::id) }.toSet()

    /**
     * Every recurring series in [charges] (refunds and zero amounts ignored), one per merchant key. The tagger labels
     * their charges and Upcoming plans from them, so the two can't drift.
     *  - A merchant whose history repeats steadily ([steady]) is a series: its charges near the usual amount.
     *  - A merchant with a charge in [markedByHand] is a series too: also its charges near the marked amount, then
     *    near the series' [usualAmount] (so a price that creeps up stays in).
     *  - A price change: when the merchant's last two posted charges are close to each other, newer than the series
     *    and at its cadence, charges near the new price join it.
     */
    fun series(charges: List<Charge>, markedByHand: Set<UUID> = emptySet()): List<Series> =
        charges.filter { it.amountCents > 0 }
            .groupBy { merchantKey(it.merchant) }
            .mapNotNull { (key, group) -> seriesOf(key, group, markedByHand) }

    private fun seriesOf(key: String, group: List<Charge>, markedByHand: Set<UUID>): Series? {
        val steady = steady(group)
        val marked = group.filter { it.id in markedByHand }
        if (steady == null && marked.isEmpty()) return null
        val members = LinkedHashSet<Charge>(steady?.first.orEmpty())
        if (marked.isNotEmpty()) {
            members += nearAmount(group, median(marked.map { it.amountCents }))
            members += nearAmount(group, usualAmount(members.toList()))
        }
        val cadence = steady ?: steady(members.toList())
        // A new price: the last two posted charges agree with each other, came after the series and at its cadence.
        val lastTwo = group.filter { !it.pending }.sortedWith(NEWEST_FIRST).take(2).reversed()
        if (lastTwo.size == 2 && lastTwo.none { it in members } && close(lastTwo[0].amountCents, lastTwo[1].amountCents) &&
            lastTwo[0].date > members.maxOf { it.date } &&
            (cadence == null || ChronoUnit.DAYS.between(lastTwo[0].date, lastTwo[1].date).toInt() in cadence.third.days)
        ) {
            members += nearAmount(group, lastTwo[1].amountCents)
        }
        val ordered = members.sortedWith(NEWEST_FIRST)
        return Series(
            key = key, merchant = ordered.first().merchant, charges = ordered,
            cadence = cadence?.third, gapDays = cadence?.second, taught = marked.isNotEmpty(), detected = steady != null,
        )
    }

    /**
     * A series' usual amount, from its posted charges (all of them when none has posted yet): when the last two are
     * within max(1% of the newer, $0.50) of each other, the newer one (so after a price change it's the new price);
     * otherwise the median.
     */
    fun usualAmount(series: Series): Long = usualAmount(series.charges)

    fun usualAmount(charges: List<Charge>): Long {
        val posted = charges.filter { !it.pending }.ifEmpty { charges }.sortedWith(NEWEST_FIRST)
        if (lastTwoAgree(posted)) return posted[0].amountCents
        return median(posted.map { it.amountCents })
    }

    /** [usualAmount]'s first rule: the last two posted charges (of [charges], newest first) are close, so usual = the newer. */
    fun lastTwoAgree(charges: List<Charge>): Boolean {
        val posted = charges.filter { !it.pending }
        return posted.size >= 2 && close(posted[1].amountCents, posted[0].amountCents)
    }

    /** [newer] and [older] within max(1% of [newer], $0.50). */
    private fun close(older: Long, newer: Long) = abs(newer - older) <= maxOf(newer / 100, 50L)

    private val NEWEST_FIRST = compareByDescending<Charge> { it.date }.thenByDescending { it.id }

    /** Charges within a quarter (or $3) of [usual]: the same bill, not a one-off at the same store. */
    private fun nearAmount(group: List<Charge>, usual: Long): List<Charge> =
        group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }

    /**
     * The usual gap in days between [group]'s charges (one merchant, amounts positive), or null when they don't
     * repeat steadily. The same rule as recurring charges; paychecks use it for their cadence.
     */
    fun cadenceDays(group: List<Charge>): Int? = steady(group)?.second

    /** The charges in a steady series, their median gap and cadence, or null. */
    private fun steady(group: List<Charge>): Triple<List<Charge>, Int, Cadence>? {
        if (group.isEmpty()) return null
        // Charges with an amount near the merchant's usual one; one-off big or small charges don't count.
        val usual = median(group.map { it.amountCents })
        val similar = group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }
        // Two charges a year apart are enough for a yearly bill; anything more frequent needs three.
        if (similar.size < 2 || similar.size * 3 < group.size * 2) return null
        val dates = similar.map { it.date }.distinct().sorted()
        if (dates.size < 2) return null
        val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }
        val gap = median(gaps.map(Int::toLong)).toInt()
        val cadence = Cadence.entries.firstOrNull { gap in it.days } ?: return null
        if (cadence != Cadence.Yearly && dates.size < 3) return null
        // Most gaps (two in three) have to fit the cadence; one skipped or late month is fine.
        if (gaps.count { it in cadence.days } * 3 < gaps.size * 2) return null
        return Triple(similar, gap, cadence)
    }

    private fun median(values: List<Long>): Long = values.sorted().let { it[it.size / 2] }
}

/**
 * Paychecks to save on: deposits into one account grouped by payer (the same merchant key as recurring charges),
 * with the payer's cadence from [RecurringDetector.cadenceDays]. Pure, so it's tested without a database.
 */
object PaycheckDetector {
    /** A posted deposit; [amountCents] is positive (money in). */
    data class Deposit(val id: UUID, val merchant: String, val date: LocalDate, val amountCents: Long)

    /** [deposits] newest first; [name] is how the newest one reads. */
    data class Payer(val key: String, val name: String, val cadenceDays: Int?, val deposits: List<Deposit>)

    /** How far back the picker and the cadence look. */
    const val LOOKBACK_DAYS = 180L
    /** Deposits listed per payer in the picker. */
    const val RECENT = 4

    fun payerKey(merchant: String) = RecurringDetector.merchantKey(merchant)

    /** Every payer in [deposits], the one paid most recently first. */
    fun payers(deposits: List<Deposit>): List<Payer> =
        deposits.filter { it.amountCents > 0 }
            .groupBy { payerKey(it.merchant) }
            .map { (key, group) ->
                val newest = group.sortedWith(compareByDescending<Deposit> { it.date }.thenByDescending { it.id })
                val cadence = RecurringDetector.cadenceDays(group.map { RecurringDetector.Charge(it.id, it.merchant, it.date, it.amountCents) })
                Payer(key, newest.first().merchant, cadence, newest)
            }
            .sortedWith(compareByDescending<Payer> { it.deposits.first().date }.thenBy { it.key })

    /** The picker's list: payers that deposited at least twice (repeating). */
    fun candidates(deposits: List<Deposit>): List<Payer> = payers(deposits).filter { it.deposits.size >= 2 }
}

/**
 * Gives newly found recurring charges the "Recurring" label (created on first use). Runs after every
 * sync. A charge someone labeled Recurring by hand teaches it that merchant, so later charges from it
 * are labeled as they arrive. Merchants hidden from Upcoming ("Not recurring", `recurring_dismissals`) get no
 * new labels until they're brought back.
 */
class RecurringTagger {
    /** Returns how many transactions got the label. */
    fun tag(tx: Tx, userId: UUID): Int {
        data class Row(val charge: RecurringDetector.Charge, val tagged: Boolean)
        val rows = tx.query(
            """SELECT t.id, t.merchant, t.date, t.amount_cents, t.pending, t.recurring_tagged FROM $VISIBLE_TRANSACTIONS t
               WHERE t.user_id = ? AND NOT t.excluded""",
            userId,
        ) {
            Row(
                RecurringDetector.Charge(it.uuid("id"), it.getString("merchant"), it.date("date"), it.getLong("amount_cents"), it.getBoolean("pending")),
                it.getBoolean("recurring_tagged"),
            )
        }
        val markedByHand = tx.recurringMarkedByHand(userId)
        val hidden = tx.dismissedMerchantKeys(userId)
        val recurring = RecurringDetector.series(rows.map { it.charge }, markedByHand)
            .filter { it.key !in hidden }
            .flatMap { s -> s.charges.map { it.id } }.toSet()
        val toTag = rows.filter { !it.tagged && it.charge.id in recurring }.map { it.charge.id }
        if (toTag.isEmpty()) return 0
        val labelId = tx.recurringLabelId(userId)
            ?: tx.one("INSERT INTO labels (user_id, name) VALUES (?, 'Recurring') RETURNING id", userId) { it.uuid("id") }!!
        toTag.forEach { id ->
            tx.addTransactionLabel(id, labelId)
            tx.update("UPDATE transactions SET recurring_tagged = true WHERE id = ?", id)
        }
        return toTag.size
    }
}

/** The owner's "Recurring" label, if it exists yet. */
internal fun Tx.recurringLabelId(userId: UUID): UUID? =
    one("SELECT id FROM labels WHERE user_id = ? AND lower(name) = 'recurring'", userId) { it.uuid("id") }

/** Charges labeled Recurring by hand (not by the tagger): they teach the detector their merchant. */
internal fun Tx.recurringMarkedByHand(userId: UUID): Set<UUID> = query(
    """SELECT tl.transaction_id FROM transaction_labels tl JOIN labels l ON l.id = tl.label_id
       JOIN transactions t ON t.id = tl.transaction_id
       WHERE l.user_id = ? AND lower(l.name) = 'recurring' AND NOT t.recurring_tagged""",
    userId,
) { it.uuid("transaction_id") }.toSet()

/** Merchant keys hidden from Upcoming for this data owner. */
internal fun Tx.dismissedMerchantKeys(userId: UUID): Set<String> =
    query("SELECT merchant_key FROM recurring_dismissals WHERE owner_id = ?", userId) { it.getString("merchant_key") }.toSet()

/**
 * Labeling a charge Recurring by hand teaches its merchant again, so it also brings a hidden merchant back
 * ([transactionIds] = charges that just gained the Recurring label by hand).
 */
internal fun Tx.clearDismissalsFor(userId: UUID, transactionIds: Collection<UUID>) {
    if (transactionIds.isEmpty()) return
    val keys = query("SELECT DISTINCT merchant FROM transactions WHERE user_id = ? AND id = ANY(?)", userId, uuids(transactionIds)) {
        RecurringDetector.merchantKey(it.getString("merchant"))
    }.distinct()
    if (keys.isEmpty()) return
    update("DELETE FROM recurring_dismissals WHERE owner_id = ? AND merchant_key = ANY(?)", userId, texts(keys))
}
