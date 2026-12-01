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
    data class Charge(val id: UUID, val merchant: String, val date: LocalDate, val amountCents: Long)

    /** Allowed gap between charges, in days, for each cadence (loose: bills slide around weekends). */
    enum class Cadence(val days: IntRange) {
        Weekly(6..8), Biweekly(13..16), Monthly(26..35), Quarterly(84..98), Yearly(350..380),
    }

    /** "STARBUCKS #1234 " and "Starbucks" are the same merchant. */
    fun merchantKey(merchant: String): String =
        merchant.lowercase().replace(Regex("""#\s*\d+"""), " ").replace(Regex("""\s+"""), " ").trim()

    /**
     * Ids of charges that belong to a recurring series. [markedByHand] = charges someone labeled
     * Recurring themselves: their merchant counts as recurring, and other charges from it near the
     * same amount join the series even before a steady interval shows up.
     */
    fun recurringIds(charges: List<Charge>, markedByHand: Set<UUID> = emptySet()): Set<UUID> =
        charges.filter { it.amountCents > 0 }
            .groupBy { merchantKey(it.merchant) }
            .values
            .flatMap { group ->
                val marked = group.filter { it.id in markedByHand }
                if (marked.isEmpty()) seriesIds(group) else seriesIds(group) + nearAmount(group, median(marked.map { it.amountCents }))
            }
            .toSet()

    /** Charges within a quarter (or $3) of [usual]: the same bill, not a one-off at the same store. */
    private fun nearAmount(group: List<Charge>, usual: Long): List<UUID> =
        group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }.map { it.id }

    private fun seriesIds(group: List<Charge>): List<UUID> = series(group)?.first?.map { it.id }.orEmpty()

    /**
     * The usual gap in days between [group]'s charges (one merchant, amounts positive), or null when they don't
     * repeat steadily. The same rule as recurring charges; paychecks use it for their cadence.
     */
    fun cadenceDays(group: List<Charge>): Int? = series(group)?.second

    /** The charges in a steady series and their median gap, or null. */
    private fun series(group: List<Charge>): Pair<List<Charge>, Int>? {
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
        return similar to gap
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
 * are labeled as they arrive.
 */
class RecurringTagger {
    /** Returns how many transactions got the label. */
    fun tag(tx: Tx, userId: UUID): Int {
        data class Row(val charge: RecurringDetector.Charge, val tagged: Boolean)
        val rows = tx.query(
            """SELECT t.id, t.merchant, t.date, t.amount_cents, t.recurring_tagged FROM $VISIBLE_TRANSACTIONS t
               WHERE t.user_id = ? AND NOT t.excluded""",
            userId,
        ) {
            Row(
                RecurringDetector.Charge(it.uuid("id"), it.getString("merchant"), it.date("date"), it.getLong("amount_cents")),
                it.getBoolean("recurring_tagged"),
            )
        }
        val markedByHand = tx.query(
            """SELECT tl.transaction_id FROM transaction_labels tl JOIN labels l ON l.id = tl.label_id
               JOIN transactions t ON t.id = tl.transaction_id
               WHERE l.user_id = ? AND lower(l.name) = 'recurring' AND NOT t.recurring_tagged""",
            userId,
        ) { it.uuid("transaction_id") }.toSet()
        val recurring = RecurringDetector.recurringIds(rows.map { it.charge }, markedByHand)
        val toTag = rows.filter { !it.tagged && it.charge.id in recurring }.map { it.charge.id }
        if (toTag.isEmpty()) return 0
        val labelId = tx.one("SELECT id FROM labels WHERE user_id = ? AND lower(name) = 'recurring'", userId) { it.uuid("id") }
            ?: tx.one("INSERT INTO labels (user_id, name) VALUES (?, 'Recurring') RETURNING id", userId) { it.uuid("id") }!!
        toTag.forEach { id ->
            tx.addTransactionLabel(id, labelId)
            tx.update("UPDATE transactions SET recurring_tagged = true WHERE id = ?", id)
        }
        return toTag.size
    }
}
