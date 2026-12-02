package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.toUuidOr400
import java.time.YearMonth
import java.util.UUID

/**
 * Budgets › Bills: the person's monthly bill sheet as cards. Each card keeps its place every month.
 *
 * - A bill's amount is its entry (imported from the sheet, or typed in) or, without one, the sum of that month's
 *   transactions carrying the card's label, so linked bills fill themselves in from then on.
 * - Withholding is what the person sets aside for later in the month. A month without any withholding entries shows
 *   the latest earlier month's set ("carried"); setting one amount saves the whole set for that month, so the next
 *   month carries from it. Past months each have their own, so nothing old carries into them.
 * - "Balance before" is the person's snapshot of the account for the month's math (not the bank's balance).
 */
class BillsService(private val db: Db) {

    private data class BillType(val id: UUID, val name: String, val kind: String, val labelId: UUID?, val labelName: String?)
    private data class Value(val cents: Long, val payee: String?, val paid: Boolean, val source: String)

    suspend fun month(userId: UUID, month: YearMonth): BillMonthDto = db.tx { monthIn(userId, month) }

    private fun Tx.monthIn(userId: UUID, month: YearMonth): BillMonthDto {
        val types = types(userId)
        // The month before too: a bill that had an amount then keeps its place while this month's is due.
        val values = values(userId, month.minusMonths(1), month)
        val cards = types.mapNotNull { t ->
            val v = values[t.id to month]
            if (v == null && (t.id to month.minusMonths(1)) !in values) return@mapNotNull null
            BillCardDto(
                typeId = t.id.toString(), name = t.name, kind = t.kind,
                amountCents = v?.cents, payee = v?.payee, paid = v?.paid ?: false, source = v?.source,
                labelId = t.labelId?.toString(), labelName = t.labelName,
            )
        }
        val before = one("SELECT balance_before_cents FROM bill_months WHERE user_id = ? AND month = ?", userId, month.atDay(1)) {
            it.getLong("balance_before_cents")
        }
        return BillMonthDto(month.toString(), cards, before)
    }

    /** The 12 months up to [month] for one card (oldest first); a month without an amount has none. */
    suspend fun history(userId: UUID, typeId: UUID, month: YearMonth): List<BillPointDto> = db.tx {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val from = month.minusMonths(11)
        val values = values(userId, from, month)
        (0L until 12L).map { i ->
            val m = from.plusMonths(i)
            val v = values[typeId to m]
            BillPointDto(m.toString(), v?.cents, v?.payee)
        }
    }

    /** Ties a bill card to one of the person's labels (or clears it). Withholding can't have one (it's set by hand). */
    suspend fun update(userId: UUID, typeId: UUID, req: BillTypeUpdate): BillCardDto = db.tx {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val label = req.labelId?.toUuidOr400("labelId")
        when {
            req.clearLabel -> update("UPDATE bill_types SET label_id = NULL WHERE id = ?", typeId)
            label != null -> {
                requireOwned(Owned.LABEL, label, userId)
                if (kindOf(typeId) == WITHHOLDING) throw badRequest("Withholding is set by hand, not from a label.")
                update("UPDATE bill_types SET label_id = ? WHERE id = ?", label, typeId)
            }
        }
        val t = types(userId).first { it.id == typeId }
        BillCardDto(t.id.toString(), t.name, t.kind, labelId = t.labelId?.toString(), labelName = t.labelName)
    }

    /**
     * Sets one card's amount for [month]. For withholding, a month still showing last month's set saves that whole set
     * first, so the rest stay as they were and the next month carries from this one.
     */
    suspend fun setAmount(userId: UUID, month: YearMonth, typeId: UUID, cents: Long): BillMonthDto = db.tx {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        if (cents < 0) throw badRequest("Enter an amount of \$0 or more.")
        val first = month.atDay(1)
        val latest = if (kindOf(typeId) == WITHHOLDING) withholdingMonths(userId, month).lastOrNull() else null
        if (latest != null && latest != month) {
            update(
                """INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid)
                   SELECT e.type_id, ?, e.amount_cents, e.payee, false FROM bill_entries e JOIN bill_types bt ON bt.id = e.type_id
                   WHERE bt.user_id = ? AND bt.kind = 'withholding' AND e.month = ? ON CONFLICT DO NOTHING""",
                first, userId, latest.atDay(1),
            )
        }
        update(
            """INSERT INTO bill_entries (type_id, month, amount_cents, paid) VALUES (?, ?, ?, false)
               ON CONFLICT (type_id, month) DO UPDATE SET amount_cents = EXCLUDED.amount_cents""",
            typeId, first, cents,
        )
        monthIn(userId, month)
    }

    /** The month's "Balance before" (null clears it). */
    suspend fun setBalanceBefore(userId: UUID, month: YearMonth, cents: Long?): BillMonthDto = db.tx {
        if (cents == null) {
            update("DELETE FROM bill_months WHERE user_id = ? AND month = ?", userId, month.atDay(1))
        } else {
            update(
                """INSERT INTO bill_months (user_id, month, balance_before_cents) VALUES (?, ?, ?)
                   ON CONFLICT (user_id, month) DO UPDATE SET balance_before_cents = EXCLUDED.balance_before_cents""",
                userId, month.atDay(1), cents,
            )
        }
        monthIn(userId, month)
    }

    private fun Tx.kindOf(typeId: UUID): String = one("SELECT kind FROM bill_types WHERE id = ?", typeId) { it.getString("kind") }!!

    /** Months up to [to] that have withholding entries, oldest first. */
    private fun Tx.withholdingMonths(userId: UUID, to: YearMonth): List<YearMonth> = query(
        """SELECT DISTINCT e.month FROM bill_entries e JOIN bill_types bt ON bt.id = e.type_id
           WHERE bt.user_id = ? AND bt.kind = 'withholding' AND e.month <= ? ORDER BY e.month""",
        userId, to.atDay(1),
    ) { YearMonth.from(it.date("month")) }

    private fun Tx.types(userId: UUID): List<BillType> = query(
        """SELECT bt.id, bt.name, bt.kind, bt.label_id, l.name AS label_name FROM bill_types bt
           LEFT JOIN labels l ON l.id = bt.label_id
           WHERE bt.user_id = ? ORDER BY bt.kind = 'withholding', bt.position, bt.name""",
        userId,
    ) { BillType(it.uuid("id"), it.getString("name"), it.getString("kind"), it.uuidOrNull("label_id"), it.getString("label_name")) }

    /**
     * Each card's amount per month in [from]..[to]: its entry; else, for a bill, the sum of the month's visible
     * transactions with its label (paid once none is pending; the payee is the biggest one's merchant); else, for
     * withholding in a month without any, the latest earlier month's set (carried).
     */
    private fun Tx.values(userId: UUID, from: YearMonth, to: YearMonth): Map<Pair<UUID, YearMonth>, Value> {
        val start = from.atDay(1)
        val end = to.plusMonths(1).atDay(1)
        val labeled = query(
            """SELECT bt.id, date_trunc('month', t.date)::date AS m, sum(t.amount_cents) AS total,
                      (array_agg(t.merchant ORDER BY t.amount_cents DESC))[1] AS payee, bool_and(NOT t.pending) AS paid
               FROM bill_types bt
               JOIN transaction_labels tl ON tl.label_id = bt.label_id
               JOIN $VISIBLE_TRANSACTIONS t ON t.id = tl.transaction_id
               WHERE bt.user_id = ? AND bt.kind = 'bill' AND t.date >= ? AND t.date < ?
               GROUP BY bt.id, m""",
            userId, start, end,
        ) { (it.uuid("id") to YearMonth.from(it.date("m"))) to Value(it.getLong("total"), it.getString("payee"), it.getBoolean("paid"), "label") }
        // Bills in range, and all withholding up to [to] (a month may carry from long before [from]).
        data class Row(val type: UUID, val month: YearMonth, val kind: String, val value: Value)
        val rows = query(
            """SELECT e.type_id, e.month, bt.kind, e.amount_cents, e.payee, e.paid FROM bill_entries e
               JOIN bill_types bt ON bt.id = e.type_id
               WHERE bt.user_id = ? AND e.month < ? AND (e.month >= ? OR bt.kind = 'withholding')""",
            userId, end, start,
        ) { Row(it.uuid("type_id"), YearMonth.from(it.date("month")), it.getString("kind"), Value(it.getLong("amount_cents"), it.getString("payee"), it.getBoolean("paid"), "entry")) }
        val out = HashMap<Pair<UUID, YearMonth>, Value>()
        labeled.forEach { (k, v) -> out[k] = v }
        rows.filter { it.month >= from }.forEach { out[it.type to it.month] = it.value } // an entry wins over the label's sum
        val withholding = rows.filter { it.kind == WITHHOLDING }.groupBy { it.month }.toSortedMap()
        var m = from
        while (m <= to) {
            val earlier = withholding.headMap(m)
            if (m !in withholding && earlier.isNotEmpty()) {
                earlier.getValue(earlier.lastKey()).forEach { out[it.type to m] = it.value.copy(paid = false, source = "carried") }
            }
            m = m.plusMonths(1)
        }
        return out
    }

    private companion object {
        const val WITHHOLDING = "withholding"
    }
}
