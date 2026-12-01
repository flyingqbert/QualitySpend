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

    private fun seriesIds(group: List<Charge>): List<UUID> {
        // Charges with an amount near the merchant's usual one; one-off big or small charges don't count.
        val usual = median(group.map { it.amountCents })
        val similar = group.filter { abs(it.amountCents - usual) <= maxOf(usual / 4, 300L) }
        // Two charges a year apart are enough for a yearly bill; anything more frequent needs three.
        if (similar.size < 2 || similar.size * 3 < group.size * 2) return emptyList()
        val dates = similar.map { it.date }.distinct().sorted()
        if (dates.size < 2) return emptyList()
        val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }
        val cadence = Cadence.entries.firstOrNull { median(gaps.map(Int::toLong)).toInt() in it.days } ?: return emptyList()
        if (cadence != Cadence.Yearly && dates.size < 3) return emptyList()
        // Most gaps (two in three) have to fit the cadence; one skipped or late month is fine.
        if (gaps.count { it in cadence.days } * 3 < gaps.size * 2) return emptyList()
        return similar.map { it.id }
    }

    private fun median(values: List<Long>): Long = values.sorted().let { it[it.size / 2] }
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
            tx.update("INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?) ON CONFLICT DO NOTHING", id, labelId)
            tx.update("UPDATE transactions SET recurring_tagged = true WHERE id = ?", id)
        }
        return toTag.size
    }
}
