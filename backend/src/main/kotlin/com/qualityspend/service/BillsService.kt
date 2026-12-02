package com.qualityspend.service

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
 * Budgets › Bills: the person's monthly bill sheet as cards. Each bill type keeps its place every month; a month's
 * amount is its entry (imported from the sheet, or typed in) or, without one, the sum of that month's transactions
 * carrying the type's label, so linked bills fill themselves in from then on.
 */
class BillsService(private val db: Db) {

    private data class BillType(val id: UUID, val name: String, val kind: String, val labelId: UUID?, val labelName: String?)
    private data class Value(val cents: Long, val payee: String?, val paid: Boolean, val source: String)

    suspend fun month(userId: UUID, month: YearMonth): BillMonthDto = db.tx {
        val types = types(userId)
        // The month before too: a card that had an amount then keeps its place while this month's bill is due.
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
        BillMonthDto(month.toString(), cards, before)
    }

    /** The 12 months up to [month] for one bill type (oldest first); a month without an amount has none. */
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

    /** Ties a bill card to one of the person's labels (or clears it): its transactions fill months without an entry. */
    suspend fun update(userId: UUID, typeId: UUID, req: BillTypeUpdate): BillCardDto = db.tx {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val label = req.labelId?.toUuidOr400("labelId")
        when {
            req.clearLabel -> update("UPDATE bill_types SET label_id = NULL WHERE id = ?", typeId)
            label != null -> {
                requireOwned(Owned.LABEL, label, userId)
                update("UPDATE bill_types SET label_id = ? WHERE id = ?", label, typeId)
            }
        }
        val t = types(userId).first { it.id == typeId }
        BillCardDto(t.id.toString(), t.name, t.kind, labelId = t.labelId?.toString(), labelName = t.labelName)
    }

    private fun Tx.types(userId: UUID): List<BillType> = query(
        """SELECT bt.id, bt.name, bt.kind, bt.label_id, l.name AS label_name FROM bill_types bt
           LEFT JOIN labels l ON l.id = bt.label_id
           WHERE bt.user_id = ? ORDER BY bt.kind = 'withholding', bt.position, bt.name""",
        userId,
    ) { BillType(it.uuid("id"), it.getString("name"), it.getString("kind"), it.uuidOrNull("label_id"), it.getString("label_name")) }

    /**
     * Each type's amount per month in [from]..[to]: its entry, else the sum of the month's visible transactions with
     * its label (paid once none of them is pending; the payee is the biggest one's merchant).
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
               WHERE bt.user_id = ? AND t.date >= ? AND t.date < ?
               GROUP BY bt.id, m""",
            userId, start, end,
        ) { (it.uuid("id") to YearMonth.from(it.date("m"))) to Value(it.getLong("total"), it.getString("payee"), it.getBoolean("paid"), "label") }
        val entries = query(
            """SELECT e.type_id, e.month, e.amount_cents, e.payee, e.paid FROM bill_entries e
               JOIN bill_types bt ON bt.id = e.type_id
               WHERE bt.user_id = ? AND e.month >= ? AND e.month < ?""",
            userId, start, end,
        ) { (it.uuid("type_id") to YearMonth.from(it.date("month"))) to Value(it.getLong("amount_cents"), it.getString("payee"), it.getBoolean("paid"), "entry") }
        // An entry wins over the label's sum for the same month.
        return labeled.toMap() + entries.toMap()
    }
}
