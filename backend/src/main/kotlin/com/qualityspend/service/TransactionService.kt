package com.qualityspend.service

import com.qualityspend.shared.model.CategorySource
import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.conflict
import com.qualityspend.notFound
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.PaidFromGoalDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSummaryDto
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.toUuidOr400
import java.time.LocalDate
import java.time.YearMonth
import java.util.Base64
import java.util.UUID

data class TransactionFilter(
    val month: YearMonth? = null,
    /** Inclusive date range; either end may be open. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** A category id, or "uncategorized". */
    val category: String? = null,
    val accountId: UUID? = null,
    val labelId: UUID? = null,
    val needsReview: Boolean? = null,
    val pending: Boolean? = null,
    val search: String? = null,
    /** Only accounts counted on Overview (Overview's review card and Recent transactions). */
    val overviewOnly: Boolean = false,
    val limit: Int = 50,
    val cursor: String? = null,
)

class TransactionService(private val db: Db, private val categorizer: Categorizer = Categorizer()) {

    /** Newest first, paged with an opaque cursor so pages stay stable while new transactions arrive. */
    /** The WHERE clause (and its parameters) for [f]'s filters, shared by [list] and [summary]. Cursor and limit aren't in it. */
    private fun whereFor(userId: UUID, f: TransactionFilter): Pair<StringBuilder, MutableList<Any?>> {
        val where = StringBuilder("t.user_id = ?")
        val params = mutableListOf<Any?>(userId)

        f.month?.let {
            where.append(" AND t.date >= ? AND t.date < ?")
            params += it.atDay(1); params += it.plusMonths(1).atDay(1)
        }
        f.from?.let { where.append(" AND t.date >= ?"); params += it }
        f.to?.let { where.append(" AND t.date <= ?"); params += it }
        when (f.category) {
            null -> {}
            "uncategorized" -> where.append(" AND $IS_UNCATEGORIZED")
            else -> {
                val c = f.category.toUuidOr400("category")
                where.append(" AND (t.category_id = ? OR EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id AND s.category_id = ?))")
                params += c; params += c
            }
        }
        f.accountId?.let { where.append(" AND t.account_id = ?"); params += it }
        f.labelId?.let {
            where.append(" AND EXISTS (SELECT 1 FROM transaction_labels tl WHERE tl.transaction_id = t.id AND tl.label_id = ?)")
            params += it
        }
        f.needsReview?.let { where.append(" AND t.needs_review = ?"); params += it }
        f.pending?.let { where.append(" AND t.pending = ?"); params += it }
        f.search?.trim()?.take(MAX_SEARCH_LENGTH)?.takeIf { it.isNotEmpty() }?.let {
            // Merchant, note or any label name ("Spring Break"), as the search field promises.
            where.append(
                """ AND (t.merchant ILIKE ? OR t.note ILIKE ? OR EXISTS (SELECT 1 FROM transaction_labels tl JOIN labels l ON l.id = tl.label_id
                   WHERE tl.transaction_id = t.id AND l.name ILIKE ?))""",
            )
            val pattern = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            repeat(3) { params += pattern }
        }
        return where to params
    }

    private fun sourceFor(f: TransactionFilter) = if (f.overviewOnly) OVERVIEW_TRANSACTIONS else VISIBLE_TRANSACTIONS

    /**
     * Totals for everything [f] matches (not just one page): how many, and the net of purchases minus
     * refunds. Card payments, transfers and income (`excluded`) are counted but not added.
     */
    suspend fun summary(userId: UUID, f: TransactionFilter): TransactionSummaryDto = db.tx {
        val (where, params) = whereFor(userId, f)
        one(
            """SELECT count(*) AS n, coalesce(sum(t.amount_cents) FILTER (WHERE NOT t.excluded), 0) AS total,
                      count(*) FILTER (WHERE t.excluded) AS excluded
               FROM ${sourceFor(f)} t WHERE $where""",
            *params.toTypedArray(),
        ) { TransactionSummaryDto(count = it.getInt("n"), totalCents = it.getLong("total"), excludedCount = it.getInt("excluded")) }!!
    }

    suspend fun list(userId: UUID, f: TransactionFilter): TransactionPage = db.tx {
        val (where, params) = whereFor(userId, f)
        f.cursor?.let {
            val (date, id) = decodeCursor(it)
            where.append(" AND (t.date, t.id) < (?, ?)")
            params += date; params += id
        }
        val limit = f.limit.coerceIn(1, 200)
        params += limit + 1

        val rows = query(
            "SELECT t.* FROM ${sourceFor(f)} t WHERE $where ORDER BY t.date DESC, t.id DESC LIMIT ?",
            *params.toTypedArray(),
        ) { it.toRow() }

        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { encodeCursor(it.date, it.id) } else null
        TransactionPage(toDtos(page), next)
    }

    suspend fun get(userId: UUID, id: UUID): TransactionDto = db.tx {
        val row = one("SELECT * FROM transactions WHERE id = ? AND user_id = ?", id, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        toDtos(listOf(row)).single()
    }

    suspend fun update(userId: UUID, id: UUID, req: TransactionUpdate): TransactionDto {
        db.tx {
            requireOwned(Owned.TRANSACTION, id, userId)
            val newCategory = req.categoryId
            when {
                req.clearCategory -> setManualCategory(id, null)
                newCategory != null -> {
                    val c = newCategory.toUuidOr400("categoryId")
                    requireOwned(Owned.CATEGORY, c, userId)
                    setManualCategory(id, c)
                }
                req.autoCategory -> categorizer.recategorizeOne(this, userId, id)
            }
            req.note?.let {
                if (it.length > 500) throw badRequest("Note is too long (500 characters max)", field = "note")
                update("UPDATE transactions SET note = ?, updated_at = now() WHERE id = ?", it.trim().ifEmpty { null }, id)
            }
            req.labelIds?.let { ids ->
                val labels = requireAllOwned(Owned.LABEL, ids, userId, "labelIds")
                update("DELETE FROM transaction_labels WHERE transaction_id = ?", id)
                labels.forEach { addTransactionLabel(id, it) }
            }
            if (req.excluded == true && exists("SELECT 1 FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL", id)) {
                // Excluded rows aren't spending, so they can't be paid from savings: undo that first.
                throw conflict("Remove Paid from savings first.", "paid_from_savings")
            }
            req.excluded?.let { update("UPDATE transactions SET excluded = ?, updated_at = now() WHERE id = ?", it, id) }
            req.reviewed?.let { setReviewed(listOf(id), it) }
        }
        return get(userId, id)
    }

    /** The web app's bulk bar: set a category, add labels, and/or mark reviewed for many rows at once. */
    suspend fun bulkUpdate(userId: UUID, req: BulkTransactionUpdate): Int = db.tx {
        if (req.ids.size > 500) throw badRequest("At most 500 transactions at a time")
        val ids = requireAllOwned(Owned.TRANSACTION, req.ids, userId, "ids")
        req.categoryId?.let {
            val c = it.toUuidOr400("categoryId")
            requireOwned(Owned.CATEGORY, c, userId)
            ids.forEach { id -> setManualCategory(id, c) }
        }
        val labels = requireAllOwned(Owned.LABEL, req.addLabelIds, userId, "addLabelIds")
        ids.forEach { id -> labels.forEach { l -> addTransactionLabel(id, l) } }
        if (req.markReviewed) setReviewed(ids, true)
        ids.size
    }

    /** Replaces a transaction's split lines. Lines must add up to the transaction amount; an empty list un-splits it. */
    suspend fun setSplits(userId: UUID, id: UUID, splits: List<SplitDto>): TransactionDto {
        db.tx {
            requireOwned(Owned.TRANSACTION, id, userId)
            if (splits.isNotEmpty()) {
                if (splits.size < 2) throw badRequest("A split needs at least two lines")
                if (splits.size > 20) throw badRequest("A split can have at most 20 lines")
                val amount = one("SELECT amount_cents FROM transactions WHERE id = ?", id) { it.getLong("amount_cents") }!!
                val total = splits.sumOf { it.amountCents }
                if (total != amount) {
                    throw badRequest("Split lines add up to ${cents(total)} but the transaction is ${cents(amount)}", "split_mismatch")
                }
                requireAllOwned(Owned.CATEGORY, splits.map { it.categoryId }, userId, "splits.categoryId")
            }
            update("DELETE FROM splits WHERE transaction_id = ?", id)
            splits.forEach {
                update(
                    "INSERT INTO splits (transaction_id, category_id, amount_cents) VALUES (?, ?, ?)",
                    id, UUID.fromString(it.categoryId), it.amountCents,
                )
            }
            update("UPDATE transactions SET updated_at = now() WHERE id = ?", id)
        }
        return get(userId, id)
    }

    private fun Tx.setManualCategory(id: UUID, categoryId: UUID?) {
        update(
            "UPDATE transactions SET category_id = ?, category_source = '${CategorySource.Manual.wire}', rule_id = NULL, updated_at = now() WHERE id = ?",
            categoryId, id,
        )
    }

    private fun Tx.setReviewed(ids: List<UUID>, reviewed: Boolean) {
        update(
            """UPDATE transactions SET needs_review = ?, reviewed_at = CASE WHEN ? THEN now() ELSE NULL END,
                   updated_at = now() WHERE id = ANY(?)""",
            !reviewed, reviewed, uuids(ids),
        )
    }

    private fun cents(c: Long): String {
        val abs = kotlin.math.abs(c)
        return "%s$%d.%02d".format(if (c < 0) "-" else "", abs / 100, abs % 100)
    }

    private fun encodeCursor(date: LocalDate, id: UUID): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("$date|$id".toByteArray())

    private fun decodeCursor(s: String): Pair<LocalDate, UUID> = runCatching {
        val (d, id) = String(Base64.getUrlDecoder().decode(s)).split('|', limit = 2)
        LocalDate.parse(d) to UUID.fromString(id)
    }.getOrElse { throw badRequest("Invalid cursor", field = "cursor") }
}

internal data class TxnRow(
    val id: UUID,
    val accountId: UUID,
    val date: LocalDate,
    val merchant: String,
    val amountCents: Long,
    val pending: Boolean,
    val categoryId: UUID?,
    val categorySource: String,
    val plaidPrimary: String?,
    val plaidDetailed: String?,
    val excluded: Boolean,
    val needsReview: Boolean,
    val note: String?,
)

internal fun java.sql.ResultSet.toRow() = TxnRow(
    id = uuid("id"),
    accountId = uuid("account_id"),
    date = date("date"),
    merchant = getString("merchant"),
    amountCents = getLong("amount_cents"),
    pending = getBoolean("pending"),
    categoryId = uuidOrNull("category_id"),
    categorySource = getString("category_source"),
    plaidPrimary = getString("plaid_category_primary"),
    plaidDetailed = getString("plaid_category_detailed"),
    excluded = getBoolean("excluded"),
    needsReview = getBoolean("needs_review"),
    note = getString("note"),
)

/** Adds [labelId] to a transaction unless it's already there. Returns 1 when it was added, 0 otherwise. */
internal fun Tx.addTransactionLabel(transactionId: UUID, labelId: UUID): Int =
    update("INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?) ON CONFLICT DO NOTHING", transactionId, labelId)

/**
 * Adds many (transaction, label) pairs in one statement, skipping ones already there.
 * Returns the ids of transactions that gained at least one label.
 */
internal fun Tx.addTransactionLabels(pairs: Collection<Pair<UUID, UUID>>): Set<UUID> {
    if (pairs.isEmpty()) return emptySet()
    val distinct = pairs.distinct()
    return query(
        """INSERT INTO transaction_labels (transaction_id, label_id)
           SELECT * FROM unnest(?::uuid[], ?::uuid[])
           ON CONFLICT DO NOTHING
           RETURNING transaction_id""",
        uuids(distinct.map { it.first }), uuids(distinct.map { it.second }),
    ) { it.uuid("transaction_id") }.toSet()
}

/** Loads labels and splits for a page of rows in two queries. */
internal fun Tx.toDtos(rows: List<TxnRow>): List<TransactionDto> {
    if (rows.isEmpty()) return emptyList()
    val ids = uuids(rows.map { it.id })
    val labels = query("SELECT transaction_id, label_id FROM transaction_labels WHERE transaction_id = ANY(?)", ids) {
        it.uuid("transaction_id") to it.uuid("label_id").toString()
    }.groupBy({ it.first }, { it.second })
    val splits = query(
        "SELECT transaction_id, category_id, amount_cents FROM splits WHERE transaction_id = ANY(?) ORDER BY amount_cents DESC",
        uuids(rows.map { it.id }),
    ) { it.uuid("transaction_id") to SplitDto(it.uuid("category_id").toString(), it.getLong("amount_cents")) }
        .groupBy({ it.first }, { it.second })
    val paid = query(
        """SELECT e.transaction_id, e.id, e.amount_cents, g.id AS goal_id, g.name FROM savings_entries e
           JOIN savings_goals g ON g.id = e.goal_id
           WHERE e.transaction_id = ANY(?) AND e.kind = 'paid' AND e.removed_at IS NULL""",
        uuids(rows.map { it.id }),
    ) { it.uuid("transaction_id") to PaidFromGoalDto(it.uuid("goal_id").toString(), it.getString("name"), it.uuid("id").toString(), -it.getLong("amount_cents")) }
        .toMap()

    return rows.map { r ->
        TransactionDto(
            id = r.id.toString(),
            accountId = r.accountId.toString(),
            date = r.date.toString(),
            merchant = r.merchant,
            amountCents = r.amountCents,
            pending = r.pending,
            categoryId = r.categoryId?.toString(),
            categorySource = r.categorySource,
            plaidCategory = r.plaidDetailed ?: r.plaidPrimary,
            excluded = r.excluded,
            needsReview = r.needsReview,
            note = r.note,
            labelIds = labels[r.id].orEmpty(),
            splits = splits[r.id].orEmpty(),
            paidFromGoal = paid[r.id],
        )
    }
}

/** Longer search text is cut, not refused: nobody types 100 characters into the search field. */
private const val MAX_SEARCH_LENGTH = 100
