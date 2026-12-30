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
import com.qualityspend.shared.api.BulkUpdateResponse
import com.qualityspend.shared.api.RestoreTransactionsRequest
import com.qualityspend.shared.api.RestoreTransactionsResponse
import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionSnapshotDto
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
    /** Category ids and/or "uncategorized"; a row matching any of them (a split counts under each of its categories). */
    val categories: List<String> = emptyList(),
    val accountId: UUID? = null,
    val labelId: UUID? = null,
    val needsReview: Boolean? = null,
    val pending: Boolean? = null,
    val excluded: Boolean? = null,
    /** [CategorySource] wire values; a row matching any of them. */
    val categorySources: List<String> = emptyList(),
    val search: String? = null,
    /** Only accounts counted on Overview (Overview's review card and Recent transactions). */
    val overviewOnly: Boolean = false,
    /**
     * Only what budgets count ([SPENDING_TRANSACTIONS], not excluded), so a category's month adds up to its budget line.
     * [categories] then go by what's counted too: a split purchase by its lines alone, not the category it had before.
     */
    val spendingOnly: Boolean = false,
    val sort: TransactionSort = TransactionSort.Date,
    /** Null = the sort's own default ([TransactionSort.defaultDescending]). */
    val descending: Boolean? = null,
    val limit: Int = 50,
    val cursor: String? = null,
)

/**
 * List order for `GET /v1/transactions?sort=...&order=asc|desc`. Ties are broken by date, then id (newest first), so the
 * order is total and the cursor (which carries the sort, the direction and the last row's keys) pages stably.
 */
enum class TransactionSort(val wire: String, val defaultDescending: Boolean) {
    Date("date", true), Amount("amount", true), Merchant("merchant", false);

    companion object {
        fun parse(s: String): TransactionSort =
            entries.firstOrNull { it.wire == s } ?: throw badRequest("sort must be date, amount or merchant", field = "sort")
    }
}

class TransactionService(
    private val db: Db,
    private val categorizer: Categorizer = Categorizer(),
    /** Told after each edit commits which category-months it touched (E1, design/push-notifications/events.md §2.1). */
    private val notifications: NotificationHooks = NotificationHooks.None,
) {
    /** After commit: [touched] by [actor]'s edit of [userId]'s data. Never throws into the edit. */
    private suspend fun spendingChanged(userId: UUID, touched: Set<SpendingKey>, actor: UUID?) {
        if (touched.isEmpty()) return
        runCatching { notifications.spendingChanged(userId, touched, actor) }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            org.slf4j.LoggerFactory.getLogger(TransactionService::class.java).error("Spending notification hook failed", it)
        }
    }


    /** The WHERE clause (and its parameters) for [f]'s filters, shared by [list] and [summary]. Cursor and limit aren't in it. */
    private fun whereFor(userId: UUID, f: TransactionFilter): Pair<StringBuilder, MutableList<Any?>> {
        val where = StringBuilder("t.user_id = ?")
        val params = mutableListOf<Any?>(userId)

        if (f.spendingOnly) where.append(" AND NOT t.excluded")
        f.month?.let {
            where.append(" AND t.date >= ? AND t.date < ?")
            params += it.atDay(1); params += it.plusMonths(1).atDay(1)
        }
        f.from?.let { where.append(" AND t.date >= ?"); params += it }
        f.to?.let { where.append(" AND t.date <= ?"); params += it }
        val categories = f.categories.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (categories.size > MAX_FILTER_CATEGORIES) throw badRequest("At most $MAX_FILTER_CATEGORIES categories at a time", field = "category")
        if (categories.isNotEmpty()) {
            val any = categories.map { c ->
                if (c == "uncategorized") {
                    "($IS_UNCATEGORIZED)"
                } else {
                    val id = c.toUuidOr400("category")
                    params += id; params += id
                    val own = if (f.spendingOnly) "(t.category_id = ? AND NOT EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id))" else "t.category_id = ?"
                    "($own OR EXISTS (SELECT 1 FROM splits s WHERE s.transaction_id = t.id AND s.category_id = ?))"
                }
            }
            where.append(" AND (").append(any.joinToString(" OR ")).append(")")
        }
        f.accountId?.let { where.append(" AND t.account_id = ?"); params += it }
        f.labelId?.let {
            where.append(" AND EXISTS (SELECT 1 FROM transaction_labels tl WHERE tl.transaction_id = t.id AND tl.label_id = ?)")
            params += it
        }
        f.needsReview?.let { where.append(" AND t.needs_review = ?"); params += it }
        f.pending?.let { where.append(" AND t.pending = ?"); params += it }
        f.excluded?.let { where.append(" AND t.excluded = ?"); params += it }
        val sources = f.categorySources.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (sources.isNotEmpty()) {
            val valid = CategorySource.entries.map { it.wire }
            sources.firstOrNull { it !in valid }?.let {
                throw badRequest("categorySource must be one of ${valid.joinToString(", ")}", field = "categorySource")
            }
            where.append(" AND t.category_source IN (").append(sources.joinToString(", ") { "?" }).append(")")
            params.addAll(sources)
        }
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

    private fun sourceFor(f: TransactionFilter) = when {
        f.spendingOnly -> SPENDING_TRANSACTIONS // already only accounts counted on Overview
        f.overviewOnly -> OVERVIEW_TRANSACTIONS
        else -> VISIBLE_TRANSACTIONS
    }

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

    /**
     * One page in [f]'s order (newest first by default), with an opaque cursor so pages stay stable while new
     * transactions arrive. The review queue is `needsReview=true` in the default order (what the apps show), up to
     * [MAX_PAGE] a page.
     */
    suspend fun list(userId: UUID, f: TransactionFilter): TransactionPage = db.tx {
        val (where, params) = whereFor(userId, f)
        val desc = f.descending ?: f.sort.defaultDescending
        val keys = sortKeys(f.sort, desc)
        f.cursor?.let {
            val (sql, args) = keysetAfter(keys, decodeCursor(it, f.sort, desc))
            where.append(" AND ").append(sql)
            params.addAll(args)
        }
        val limit = f.limit.coerceIn(1, MAX_PAGE)
        params += limit + 1

        val orderBy = keys.joinToString(", ") { (expr, d) -> "$expr ${if (d) "DESC" else "ASC"}" }
        val rows = query(
            "SELECT t.*, lower(t.merchant) AS sort_merchant FROM ${sourceFor(f)} t WHERE $where ORDER BY $orderBy LIMIT ?",
            *params.toTypedArray(),
        ) { it.toRow() to it.getString("sort_merchant") }

        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { (r, m) -> encodeCursor(f.sort, desc, r, m) } else null
        TransactionPage(toDtos(page.map { it.first }), next)
    }

    suspend fun get(userId: UUID, id: UUID): TransactionDto = db.tx {
        val row = one("SELECT * FROM transactions WHERE id = ? AND user_id = ?", id, userId) { it.toRow() }
            ?: throw notFound("Transaction")
        toDtos(listOf(row)).single()
    }

    suspend fun update(userId: UUID, id: UUID, req: TransactionUpdate, actor: UUID? = null): TransactionDto {
        val touched = db.tx {
            requireOwned(Owned.TRANSACTION, id, userId)
            val before = spendingKeys(listOf(id))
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
                // Labeling a charge Recurring by hand teaches its merchant, so it also brings it back to Upcoming.
                val recurring = recurringLabelId(userId)?.takeIf { it in labels }
                val hadRecurring = recurring != null &&
                    exists("SELECT 1 FROM transaction_labels WHERE transaction_id = ? AND label_id = ?", id, recurring)
                update("DELETE FROM transaction_labels WHERE transaction_id = ?", id)
                labels.forEach { addTransactionLabel(id, it) }
                if (recurring != null && !hadRecurring) clearDismissalsFor(userId, listOf(id))
            }
            if (req.excluded == true && exists("SELECT 1 FROM savings_entries WHERE transaction_id = ? AND kind = 'paid' AND removed_at IS NULL", id)) {
                // Excluded rows aren't spending, so they can't be paid from savings: undo that first.
                throw conflict("Remove Paid from savings first.", "paid_from_savings")
            }
            req.excluded?.let { update("UPDATE transactions SET excluded = ?, updated_at = now() WHERE id = ?", it, id) }
            req.reviewed?.let { setReviewed(listOf(id), it) }
            if (req.clearCategory || req.categoryId != null || req.autoCategory || req.excluded != null) before + spendingKeys(listOf(id)) else emptySet()
        }
        spendingChanged(userId, touched, actor)
        return get(userId, id)
    }

    /**
     * The web app's bulk bar: on [BulkTransactionUpdate.ids], or on everything its filter matches (visible rows only, at
     * most [BULK_MAX]), set a category (by hand), add or remove labels, mark reviewed or back to Needs review, and/or set
     * excluded. A category never touches split purchases: their lines, category and review state stay (as on the detail,
     * where a split purchase offers no category), and `splitsKept` counts them; labels and excluded in the same request
     * still reach them. Returns each changed row as it was before, for Undo ([restore]).
     */
    suspend fun bulkUpdate(userId: UUID, req: BulkTransactionUpdate, actor: UUID? = null): BulkUpdateResponse {
        val (result, touched) = db.tx { bulk(userId, req) }
        spendingChanged(userId, touched, actor)
        return result
    }

    private fun Tx.bulk(userId: UUID, req: BulkTransactionUpdate): Pair<BulkUpdateResponse, Set<SpendingKey>> {
        val filter = req.filter
        if (filter != null && req.ids.isNotEmpty()) throw badRequest("Send ids or filter, not both", field = "filter")
        val ids = if (filter != null) {
            val f = filter.toFilter()
            val (where, params) = whereFor(userId, f)
            params += BULK_MAX + 1
            val found = query(
                "SELECT t.id FROM ${sourceFor(f)} t WHERE $where ORDER BY t.date DESC, t.bank_order ASC, t.id DESC LIMIT ?",
                *params.toTypedArray(),
            ) { it.uuid("id") }
            if (found.size > BULK_MAX) {
                throw badRequest("That's more than $BULK_MAX_TEXT transactions. Narrow the filter and try again.", field = "filter")
            }
            req.expectedCount?.let { expected ->
                if (found.size != expected) {
                    val now = if (found.size == 1) "1 transaction matches" else "${found.size} transactions match"
                    throw conflict("The list changed: $now now, not $expected. Check it and try again.", "count_changed")
                }
            }
            found
        } else {
            if (req.expectedCount != null) throw badRequest("expectedCount goes with filter, not ids", field = "expectedCount")
            if (req.ids.size > BULK_MAX) throw badRequest("At most $BULK_MAX_TEXT transactions at a time", field = "ids")
            requireAllOwned(Owned.TRANSACTION, req.ids, userId, "ids")
        }
        if (req.markReviewed && req.reviewed == false) {
            throw badRequest("markReviewed and reviewed: false contradict each other", field = "reviewed")
        }
        val category = req.categoryId?.toUuidOr400("categoryId")?.also { requireOwned(Owned.CATEGORY, it, userId) }
        val add = requireAllOwned(Owned.LABEL, req.addLabelIds, userId, "addLabelIds")
        val remove = requireAllOwned(Owned.LABEL, req.removeLabelIds, userId, "removeLabelIds")
        if (add.any { it in remove }) throw badRequest("A label can't be added and removed at once", field = "removeLabelIds")
        if (ids.isEmpty()) return BulkUpdateResponse(0) to emptySet()

        if (req.excluded == true) {
            val paid = one(
                "SELECT count(DISTINCT transaction_id) AS n FROM savings_entries WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL",
                uuids(ids),
            ) { it.getInt("n") }!!
            // Excluded rows aren't spending, so they can't be paid from savings (as for one row).
            if (paid > 0) {
                throw conflict("$paid of these ${if (paid == 1) "is" else "are"} paid from savings. Remove Paid from savings first.", "paid_from_savings")
            }
        }

        val split = if (category == null) emptySet() else {
            query("SELECT DISTINCT transaction_id FROM splits WHERE transaction_id = ANY(?)", uuids(ids)) { it.uuid("transaction_id") }.toSet()
        }
        // The category, and the reviewed flag that comes with it, skip split purchases.
        val filed = ids.filter { it !in split }
        val onlyCategory = category != null && add.isEmpty() && remove.isEmpty() && req.excluded == null
        val previous = snapshots(if (onlyCategory) filed else ids)
        val before = if (category != null || req.excluded != null) spendingKeys(ids) else emptySet()
        category?.let { c -> filed.forEach { id -> setManualCategory(id, c) } }
        // Rows gaining the Recurring label by hand bring their merchant back to Upcoming (as for one row).
        val recurring = recurringLabelId(userId)?.takeIf { it in add }
        val newlyRecurring = recurring?.let { label ->
            val had = query("SELECT transaction_id FROM transaction_labels WHERE label_id = ? AND transaction_id = ANY(?)", label, uuids(ids)) {
                it.uuid("transaction_id")
            }.toSet()
            ids.filter { it !in had }
        }.orEmpty()
        addTransactionLabels(ids.flatMap { id -> add.map { id to it } })
        clearDismissalsFor(userId, newlyRecurring)
        if (remove.isNotEmpty()) {
            update("DELETE FROM transaction_labels WHERE transaction_id = ANY(?) AND label_id = ANY(?)", uuids(ids), uuids(remove))
        }
        val reviewed = if (req.markReviewed) true else req.reviewed
        reviewed?.let { setReviewed(filed, it) }
        val filedIds = filed.mapTo(HashSet()) { it.toString() }
        val movedOut = if (reviewed == true) previous.count { it.needsReview && it.id in filedIds } else 0
        req.excluded?.let { update("UPDATE transactions SET excluded = ?, updated_at = now() WHERE id = ANY(?)", it, uuids(ids)) }
        val touched = if (category != null || req.excluded != null) before + spendingKeys(ids) else emptySet()
        return BulkUpdateResponse(previous.size, previous, splitsKept = split.size, reviewed = movedOut) to touched
    }

    /**
     * Undo for a bulk change: puts each snapshot back exactly (category, `category_source` and the filing rule, excluded,
     * Needs review, labels), so a `manual` category stays manual and rules keep leaving it alone. Ownership is per row:
     * rows that are gone, hidden or someone else's are skipped and counted (never an error that says they exist), and so
     * are rows whose category is gone, or that are now paid from savings while the snapshot says excluded. Labels that
     * no longer exist are dropped; a rule that no longer exists leaves `rule_id` empty.
     */
    suspend fun restore(userId: UUID, req: RestoreTransactionsRequest, actor: UUID? = null): RestoreTransactionsResponse {
        val touched = HashSet<SpendingKey>()
        if (req.items.size > BULK_MAX) throw badRequest("At most $BULK_MAX_TEXT transactions at a time", field = "items")
        val sources = CategorySource.entries.map { it.wire }
        req.items.firstOrNull { it.categorySource !in sources }?.let {
            throw badRequest("categorySource must be one of ${sources.joinToString(", ")}", field = "items.categorySource")
        }
        fun parse(s: String?): UUID? = s?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val restored = db.tx {
            val items = req.items.mapNotNull { item -> parse(item.id)?.let { it to item } }.distinctBy { it.first }
            val ids = items.map { it.first }
            if (ids.isEmpty()) return@tx emptyList()
            val visible = query(
                "SELECT t.id FROM $VISIBLE_TRANSACTIONS t WHERE t.user_id = ? AND t.id = ANY(?)", userId, uuids(ids),
            ) { it.uuid("id") }.toSet()
            fun owned(kind: Owned, wanted: List<UUID>): Set<UUID> = if (wanted.isEmpty()) emptySet() else {
                query("SELECT id FROM ${kind.table} WHERE user_id = ? AND id = ANY(?)", userId, uuids(wanted.distinct())) { it.uuid("id") }.toSet()
            }
            val categories = owned(Owned.CATEGORY, items.mapNotNull { parse(it.second.categoryId) })
            val labels = owned(Owned.LABEL, items.flatMap { (_, i) -> i.labelIds.mapNotNull(::parse) })
            val rules = owned(Owned.RULE, items.mapNotNull { parse(it.second.ruleId) })
            val paid = query(
                "SELECT DISTINCT transaction_id FROM savings_entries WHERE transaction_id = ANY(?) AND kind = 'paid' AND removed_at IS NULL",
                uuids(ids),
            ) { it.uuid("transaction_id") }.toSet()

            touched += spendingKeys(ids.filter { it in visible })
            val done = mutableListOf<UUID>()
            for ((id, item) in items) {
                if (id !in visible) continue
                val category = parse(item.categoryId)?.takeIf { it in categories }
                if (item.categoryId != null && category == null) continue
                if (item.excluded && id in paid) continue
                val rule = parse(item.ruleId)?.takeIf { it in rules && item.categorySource == CategorySource.Rule.wire }
                update(
                    """UPDATE transactions SET category_id = ?, category_source = ?, rule_id = ?, excluded = ?, needs_review = ?,
                           reviewed_at = CASE WHEN ? THEN NULL ELSE coalesce(reviewed_at, now()) END, updated_at = now()
                       WHERE id = ? AND user_id = ?""",
                    category, item.categorySource, rule, item.excluded, item.needsReview, item.needsReview, id, userId,
                )
                update("DELETE FROM transaction_labels WHERE transaction_id = ?", id)
                item.labelIds.mapNotNull(::parse).filter { it in labels }.distinct().forEach { addTransactionLabel(id, it) }
                done += id
            }
            touched += spendingKeys(done)
            val byId = if (done.isEmpty()) emptyMap() else {
                query("SELECT * FROM transactions WHERE id = ANY(?)", uuids(done)) { it.toRow() }.associateBy { it.id }
            }
            toDtos(done.mapNotNull { byId[it] })
        }
        spendingChanged(userId, touched, actor)
        return RestoreTransactionsResponse(restored = restored.size, skipped = req.items.size - restored.size, items = restored)
    }

    /** What a bulk change can touch, per row, in [ids]' order. */
    private fun Tx.snapshots(ids: List<UUID>): List<TransactionSnapshotDto> {
        val labels = query(
            "SELECT transaction_id, label_id FROM transaction_labels WHERE transaction_id = ANY(?) ORDER BY label_id", uuids(ids),
        ) { it.uuid("transaction_id") to it.uuid("label_id").toString() }.groupBy({ it.first }, { it.second })
        val rows = query(
            "SELECT id, category_id, category_source, rule_id, excluded, needs_review FROM transactions WHERE id = ANY(?)", uuids(ids),
        ) {
            TransactionSnapshotDto(
                id = it.uuid("id").toString(),
                categoryId = it.uuidOrNull("category_id")?.toString(),
                categorySource = it.getString("category_source"),
                ruleId = it.uuidOrNull("rule_id")?.toString(),
                excluded = it.getBoolean("excluded"),
                needsReview = it.getBoolean("needs_review"),
                labelIds = labels[it.uuid("id")].orEmpty(),
            )
        }.associateBy { it.id }
        return ids.mapNotNull { rows[it.toString()] }
    }

    /** Replaces a transaction's split lines. Lines must add up to the transaction amount; an empty list un-splits it. */
    suspend fun setSplits(userId: UUID, id: UUID, splits: List<SplitDto>, actor: UUID? = null): TransactionDto {
        val touched = db.tx {
            requireOwned(Owned.TRANSACTION, id, userId)
            val before = spendingKeys(listOf(id))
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
            before + spendingKeys(listOf(id))
        }
        spendingChanged(userId, touched, actor)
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

    /** ORDER BY keys for [sort]: the sort key, then date and id as tiebreaks (newest first; date sort keeps its direction). */
    private fun sortKeys(sort: TransactionSort, desc: Boolean): List<Pair<String, Boolean>> = when (sort) {
        // Within a day the bank lists charges in Plaid's order: lowest bank_order on top when newest first.
        TransactionSort.Date -> listOf("t.date" to desc, "t.bank_order" to !desc, "t.id" to desc)
        TransactionSort.Amount -> listOf("t.amount_cents" to desc, "t.date" to true, "t.bank_order" to false, "t.id" to true)
        TransactionSort.Merchant -> listOf("lower(t.merchant)" to desc, "t.date" to true, "t.bank_order" to false, "t.id" to true)
    }

    /** "Comes after the cursor row" for keys with mixed directions: k1 beyond v1, or k1 = v1 and the rest beyond. */
    private fun keysetAfter(keys: List<Pair<String, Boolean>>, values: List<Any>): Pair<String, List<Any>> {
        val (expr, desc) = keys.first()
        val op = if (desc) "<" else ">"
        if (keys.size == 1) return "$expr $op ?" to listOf(values.first())
        val (rest, restArgs) = keysetAfter(keys.drop(1), values.drop(1))
        return "($expr $op ? OR ($expr = ? AND $rest))" to listOf(values.first(), values.first()) + restArgs
    }

    /**
     * Opaque cursor. The default order (date, newest first) keeps its original `date|id` form; the others also carry
     * the sort and direction ("amount.asc|1250|2026-11-20|<id>"; the merchant key is base64), so a cursor can't be
     * reused with a different order.
     */
    private fun encodeCursor(sort: TransactionSort, desc: Boolean, r: TxnRow, sortMerchant: String): String = b64(
        when (sort) {
            TransactionSort.Date -> if (desc) "${r.date}|${r.bankOrder}|${r.id}" else "${tag(sort, desc)}|${r.date}|${r.bankOrder}|${r.id}"
            TransactionSort.Amount -> "${tag(sort, desc)}|${r.amountCents}|${r.date}|${r.bankOrder}|${r.id}"
            TransactionSort.Merchant -> "${tag(sort, desc)}|${b64(sortMerchant)}|${r.date}|${r.bankOrder}|${r.id}"
        },
    )

    private fun decodeCursor(s: String, sort: TransactionSort, desc: Boolean): List<Any> = runCatching {
        val parts = String(Base64.getUrlDecoder().decode(s)).split('|')
        val legacy = sort == TransactionSort.Date && desc
        val tagged = if (legacy) parts else parts.also { check(it.first() == tag(sort, desc)) }.drop(1)
        // A cursor from before bank_order (V25): `…|date|id`. Carry on from the next day rather than repeat rows.
        val values = if (tagged.size == (if (sort == TransactionSort.Date) 2 else 3)) {
            // bank_order runs ascending except in the oldest-first date order: past its end means the next day.
            val ascending = !(sort == TransactionSort.Date && !desc)
            tagged.dropLast(1) + (if (ascending) Long.MAX_VALUE else Long.MIN_VALUE).toString() + tagged.last()
        } else tagged
        when (sort) {
            TransactionSort.Date -> {
                check(values.size == 3)
                listOf(LocalDate.parse(values[0]), values[1].toLong(), UUID.fromString(values[2]))
            }
            TransactionSort.Amount -> {
                check(values.size == 4)
                listOf(values[0].toLong(), LocalDate.parse(values[1]), values[2].toLong(), UUID.fromString(values[3]))
            }
            TransactionSort.Merchant -> {
                check(values.size == 4)
                listOf(String(Base64.getUrlDecoder().decode(values[0])), LocalDate.parse(values[1]), values[2].toLong(), UUID.fromString(values[3]))
            }
        }
    }.getOrElse { throw badRequest("Invalid cursor", field = "cursor") }

    private fun tag(sort: TransactionSort, desc: Boolean) = "${sort.wire}.${if (desc) "desc" else "asc"}"

    private fun b64(s: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
}

/** A bulk body's filter as the list's [TransactionFilter] (same checks as the query parameters; fields under `filter.`). */
internal fun TransactionFilterDto.toFilter(): TransactionFilter {
    fun date(s: String?, name: String) = s?.let {
        runCatching { LocalDate.parse(it) }.getOrElse { throw badRequest("$name must look like 2026-11-30", field = "filter.$name") }
    }
    return TransactionFilter(
        month = month?.let { runCatching { YearMonth.parse(it) }.getOrElse { throw badRequest("month must look like 2026-11", field = "filter.month") } },
        from = date(from, "from"),
        to = date(to, "to"),
        categories = category,
        accountId = accountId?.toUuidOr400("filter.accountId"),
        labelId = labelId?.toUuidOr400("filter.labelId"),
        needsReview = needsReview,
        pending = pending,
        excluded = excluded,
        categorySources = categorySource,
        search = search,
        overviewOnly = overview,
        spendingOnly = spending,
    )
}

/** Most rows one bulk change (or one restore) can touch. */
const val BULK_MAX = 1_000
private const val BULK_MAX_TEXT = "1,000"

/** Largest page `GET /v1/transactions` returns (the review queue loads one page this size). */
const val MAX_PAGE = 200
private const val MAX_FILTER_CATEGORIES = 50

internal data class TxnRow(
    val id: UUID,
    val accountId: UUID,
    val date: LocalDate,
    /** Place within the day in the bank's list (lower = nearer the top). */
    val bankOrder: Long = 0,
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
    val ruleId: UUID? = null,
)

internal fun java.sql.ResultSet.toRow() = TxnRow(
    id = uuid("id"),
    accountId = uuid("account_id"),
    date = date("date"),
    bankOrder = getLong("bank_order"),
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
    ruleId = uuidOrNull("rule_id"),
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
            // Only while the rule still owns the category (rule_id is cleared whenever the category is set otherwise).
            ruleId = r.ruleId?.takeIf { r.categorySource == CategorySource.Rule.wire }?.toString(),
            bankOrder = r.bankOrder,
        )
    }
}

/** Longer search text is cut, not refused: nobody types 100 characters into the search field. */
private const val MAX_SEARCH_LENGTH = 100
