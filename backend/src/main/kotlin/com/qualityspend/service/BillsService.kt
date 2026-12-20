package com.qualityspend.service

import com.qualityspend.ApiException
import com.qualityspend.badRequest
import com.qualityspend.conflict
import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.db.uuidOrNull
import com.qualityspend.notFound
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillContinuesOnDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillLabelUseDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypePreviousDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.model.toHistoryDto
import com.qualityspend.shared.model.withTotals
import com.qualityspend.toUuidOr400
import io.ktor.http.HttpStatusCode
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID

/**
 * Budgets › Bills: the household's monthly bill sheet as cards (design/bills-setup/plan.md §2 has the rules).
 *
 * - A card is on the screen from its `start_month` until its `end_month` (removed). One without a start (an old import)
 *   shows only in a month with an amount, or the month after one. Removing never changes a month before the removal.
 * - A bill's amount is its imported entry (the sheet's months); else the sum of the month's posted transactions
 *   carrying the card's label, from `label_from` on; else what the person typed while paying it ("manual"). So a typed
 *   amount holds the bill's place until its transaction posts, then flips to the real one and can't be typed over.
 * - One label fills one card: a label still in use can't be picked, and one from an old card counts from where that ended.
 * - Withholding is what the person sets aside for later in the month. A month without any withholding entries shows
 *   the latest earlier month's set ("carried"); setting one amount saves the whole set for that month, so the next
 *   month carries from it. Past months each have their own, so nothing old carries into them.
 * - "Balance before" is the person's snapshot of the account for the month's math (not the bank's balance).
 * - Every write first locks the owner's `users` row ([lockOwner]), so its checks and changes can't interleave.
 */
class BillsService(private val db: Db, private val clock: Clock = Clock.systemUTC()) {

    private data class Value(val cents: Long, val payee: String?, val paid: Boolean, val source: String)

    /** The client's `today` when it's within 2 days of the date in Chicago, else that date. "This month" is its month. */
    fun today(param: String?): LocalDate = clientToday(param, clock, CHICAGO)

    suspend fun month(userId: UUID, month: YearMonth, today: LocalDate): BillMonthDto = db.tx { monthIn(userId, month, today) }

    private fun Tx.monthIn(userId: UUID, month: YearMonth, today: LocalDate): BillMonthDto {
        val types = types(userId)
        // The month before too: a bill that had an amount then keeps its place while this month's is due.
        val values = values(userId, month.minusMonths(1), month)
        val cards = types.filter { shown(it, month, values) }.map { t ->
            val v = values[t.id to month]
            t.toCard().copy(amountCents = v?.cents, payee = v?.payee, paid = v?.paid ?: false, source = v?.source)
        }
        val before = one("SELECT balance_before_cents FROM bill_months WHERE user_id = ? AND month = ?", userId, month.atDay(1)) {
            it.getLong("balance_before_cents")
        }
        val (suggestions, canRestore) = suggestions(userId, month, today, types)
        return BillMonthDto(
            month.toString(), cards, before,
            suggestions = suggestions.map { it.toDto() }, canRestoreSuggestions = canRestore,
            labelUse = labelUse(userId, month, types),
        ).withTotals()
    }

    private fun shown(t: BillType, m: YearMonth, values: Map<Pair<UUID, YearMonth>, Value>): Boolean =
        t.live(m) && (t.permanent(m) || (t.id to m) in values || (t.id to m.minusMonths(1)) in values)

    private fun BillType.toCard() = BillCardDto(
        typeId = id.toString(), name = name, kind = kind, labelId = labelId?.toString(), labelName = labelName,
        endMonth = end?.toString(), labelFrom = labelFrom?.toString(),
    )

    // ---------- Chart (§2.8): goes by the card's label

    /** The 12 months up to [month] for one card (oldest first); a month without an amount has none. */
    suspend fun history(userId: UUID, typeId: UUID, month: YearMonth): List<BillPointDto> = db.tx { pointsIn(userId, typeId, month) }

    /** [history], the chart sheet's average / high / low (the shared math), and where a removed card's label went. */
    suspend fun chart(userId: UUID, typeId: UUID, month: YearMonth): BillHistoryDto = db.tx {
        val points = pointsIn(userId, typeId, month)
        val types = types(userId)
        val t = types.first { it.id == typeId }
        val next = BillLabels(types).after(t)
        points.toHistoryDto().copy(continuesOn = next?.let { BillContinuesOnDto(it.name, it.labelFrom.toString()) })
    }

    private fun Tx.pointsIn(userId: UUID, typeId: UUID, month: YearMonth): List<BillPointDto> {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val from = month.minusMonths(11)
        val types = types(userId)
        val values = values(userId, from, month)
        val card = types.first { it.id == typeId }
        val labels = BillLabels(types)
        return (0L until 12L).map { i ->
            val m = from.plusMonths(i)
            val (source, v) = chartValue(card, m, labels, values) ?: return@map BillPointDto(m.toString())
            BillPointDto(m.toString(), v.cents, v.payee, cardName = source.name.takeIf { source.key != card.key })
        }
    }

    /**
     * [t]'s own amount in [m]; else, for a month before its label counts, that of the card that held the label last
     * before it, and so on back. Each step goes to a card that ended before the one it's read for, so it always ends.
     */
    private fun chartValue(t: BillType, m: YearMonth, labels: BillLabels, values: Map<Pair<UUID, YearMonth>, Value>): Pair<BillType, Value>? {
        if (t.live(m)) values[t.id to m]?.let { return t to it }
        if (t.labelFrom == null || m >= t.labelFrom) return null
        return labels.before(t)?.let { chartValue(it, m, labels, values) }
    }

    // ---------- Adding, renaming, labels

    /**
     * Adds a card from [month] on. A name on an old import that isn't on the screen brings that card back, with its
     * label and earlier months ("back"). Sending the same `createId` again changes nothing. Second: true when it was added.
     */
    suspend fun create(userId: UUID, month: YearMonth, req: CreateBillTypeRequest, today: LocalDate): Pair<CreatedBillTypeDto, Boolean> = db.tx {
        val createId = req.createId.toUuidOr400("createId")
        if (req.kind != BILL && req.kind != WITHHOLDING) throw badRequest("kind must be bill or withholding", field = "kind")
        val name = cleanName(req.name)
        if (req.suggestionKey != null && (req.kind != BILL || req.suggestionKey !in BillSuggestion.KEYS)) {
            throw badRequest("Unknown suggestion", field = "suggestionKey")
        }
        if (req.kind == BILL && req.amountCents != null) throw badRequest("A bill is added without an amount.", field = "amountCents")
        if (req.kind == WITHHOLDING && (req.amountCents == null || req.amountCents!! < 0)) {
            throw badRequest("Enter an amount of \$0 or more.", field = "amountCents")
        }
        lockOwner(userId)
        one("SELECT id, create_result FROM bill_types WHERE user_id = ? AND create_id = ?", userId, createId) {
            it.uuid("id") to it.getString("create_result")
        }?.let { (id, result) ->
            return@tx CreatedBillTypeDto(id.toString(), result, monthIn(userId, month, today)) to false
        }
        val old = checkName(userId, types(userId), nameKey(name), req.kind, month, adding = true)
        val id = if (old != null) {
            update("UPDATE bill_types SET start_month = ?, create_id = ?, create_result = ? WHERE id = ?", month.atDay(1), createId, BACK, old.id)
            old.id
        } else {
            one(
                """INSERT INTO bill_types (user_id, name, kind, position, start_month, create_id, create_result)
                   SELECT ?, ?, ?, coalesce(max(position), -1) + 1, ?, ?, ? FROM bill_types WHERE user_id = ? RETURNING id""",
                userId, name, req.kind, month.atDay(1), createId, NEW, userId,
            ) { it.uuid("id") }!!
        }
        req.suggestionKey?.let { hideSuggestions(userId, listOf(it)) }
        req.amountCents?.let { setAmountIn(userId, month, id, it) }
        CreatedBillTypeDto(id.toString(), if (old != null) BACK else NEW, monthIn(userId, month, today)) to true
    }

    /**
     * Renames a card and/or ties it to a label (one of the household's, or a new one), or clears the label, as of the
     * month on screen. Withholding can't have a label (it's set by hand), and a removed card can't be changed.
     */
    suspend fun update(userId: UUID, typeId: UUID, req: BillTypeUpdate, today: LocalDate): BillCardDto = db.tx {
        val month = req.month?.let { parseMonthField(it, "month") } ?: YearMonth.from(today)
        val name = req.name?.let(::cleanName)
        val newLabel = req.newLabelName?.let(::cleanLabelName)
        if (newLabel != null && (req.labelId != null || req.clearLabel)) throw badRequest("Pick one label change.", field = "newLabelName")
        lockOwner(userId)
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val types = types(userId)
        val card = types.first { it.id == typeId }
        // The label's row is locked before any card changes, the order a label delete (which clears cards) uses too.
        val label = req.labelId?.toUuidOr400("labelId")?.takeUnless { req.clearLabel }?.also { lockLabel(userId, it) }
        if ((label != null || newLabel != null) && card.kind == WITHHOLDING) {
            throw badRequest("Withholding is set by hand, not from a label.")
        }
        if (card.end != null && (name != null || label != null || newLabel != null || req.clearLabel)) throw cardRemoved()
        val tie = label ?: newLabel?.let { labelNamed(userId, it) }
        if (name != null && name != card.name) {
            checkName(userId, types, nameKey(name), card.kind, month, adding = false, self = typeId)
            update("UPDATE bill_types SET name = ? WHERE id = ?", name, typeId)
        }
        when {
            req.clearLabel -> update("UPDATE bill_types SET label_id = NULL, label_from = NULL WHERE id = ?", typeId)
            tie != null && tie != card.labelId -> tieLabel(userId, types, card, tie, month)
        }
        types(userId).first { it.id == typeId }.toCard()
    }

    /**
     * Checks a name ([key]) for a card of [kind] in [month] (§2.3's table). Returns the old import to bring back, if
     * that's what [adding] the name means; null when the name is free.
     */
    private fun Tx.checkName(
        userId: UUID, types: List<BillType>, key: String, kind: String, month: YearMonth, adding: Boolean, self: UUID? = null,
    ): BillType? {
        val same = types.filter { it.key == key && it.id != self }
        if (same.isEmpty()) return null
        same.filter { it.end != null && it.end > month }.latestEnded()?.let {
            val until = "${it.name} is on your bills until ${it.end!!.words()}."
            throw nameConflict(if (adding) "$until Add it again from that month on." else "$until Pick another name.", "name_until")
        }
        val values = values(userId, month.minusMonths(1), month)
        val current = same.filter { it.end == null }.sortedBy { it.position }
        current.firstOrNull { it.kind != kind || shown(it, month, values) }?.let { throw nameConflict("You already have a card called ${it.name}.") }
        val old = current.firstOrNull() ?: return null
        if (adding) return old
        throw nameConflict("An older card is called ${old.name}. Pick another name, or add ${old.name} to bring it back.")
    }

    /** Ties [label] to [card] as of [month] (§2.4): refused while another card on the screen uses it. */
    private fun Tx.tieLabel(userId: UUID, types: List<BillType>, card: BillType, label: UUID, month: YearMonth) {
        val pick = BillLabels(types).pick(label, month, showingFrom(userId, month, types), by = card.id)
        pick.inUse.firstOrNull()?.let {
            throw conflict("\"${it.labelName}\" already fills in ${it.name}. Pick another label.", "label_in_use")
        }
        pick.losing.forEach { update("UPDATE bill_types SET label_id = NULL, label_from = NULL WHERE id = ?", it.id) }
        pick.ending.forEach { update("UPDATE bill_types SET end_month = ? WHERE id = ?", month.atDay(1), it.id) }
        update("UPDATE bill_types SET label_id = ?, label_from = ? WHERE id = ?", label, pick.from?.atDay(1), card.id)
    }

    /** The cards, not removed, that are on the screen in [month] or a later one. Only bills matter here (labels). */
    private fun Tx.showingFrom(userId: UUID, month: YearMonth, types: List<BillType>): Set<UUID> {
        // An amount in the month before still shows the card in this one.
        val since = month.minusMonths(1).atDay(1)
        val withAmounts = query(
            """SELECT e.type_id AS id FROM bill_entries e JOIN bill_types bt ON bt.id = e.type_id
               WHERE bt.user_id = ? AND bt.kind = 'bill' AND e.month >= ?
               UNION
               SELECT bt.id FROM $LABELED_TRANSACTIONS WHERE bt.user_id = ? AND t.date >= ?""",
            userId, since, userId, since,
        ) { it.uuid("id") }.toSet()
        return types.filter { it.end == null && (it.start != null || it.id in withAmounts) }.map { it.id }.toSet()
    }

    /** Every card using a label now; for a label nobody uses, the old card whose months a new pick's chart would show. */
    private fun Tx.labelUse(userId: UUID, month: YearMonth, types: List<BillType>): List<BillLabelUseDto> {
        val held = types.mapNotNull { it.labelId }.distinct()
        if (held.isEmpty()) return emptyList()
        val labels = BillLabels(types)
        val showing = showingFrom(userId, month, types)
        fun BillType.use(inUse: Boolean) = BillLabelUseDto(labelId.toString(), id.toString(), name, inUse)
        return held.flatMap { label ->
            val pick = labels.pick(label, month, showing)
            pick.inUse.map { it.use(true) }.ifEmpty { listOfNotNull(pick.source?.use(false)) }
        }
    }

    // ---------- Removing and Undo

    /** Takes a card off the screen from [month] on. Earlier months keep it. Repeating it returns no `previous`. */
    suspend fun remove(userId: UUID, typeId: UUID, rawMonth: String, today: LocalDate): RemovedBillTypeDto = db.tx {
        val month = parseMonthField(rawMonth, "month")
        lockOwner(userId)
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val t = types(userId).first { it.id == typeId }
        if (t.end != null) {
            if (t.end != month) throw cardRemoved()
            return@tx RemovedBillTypeDto(monthIn(userId, month, today))
        }
        // Neither date may be at or after the end. A label_from without a label means nothing, so it goes too.
        update(
            """UPDATE bill_types SET end_month = ?,
                   start_month = CASE WHEN start_month < ? THEN start_month END,
                   label_id = CASE WHEN label_from >= ? THEN NULL ELSE label_id END,
                   label_from = CASE WHEN label_from < ? AND label_id IS NOT NULL THEN label_from END
               WHERE id = ?""",
            month.atDay(1), month.atDay(1), month.atDay(1), month.atDay(1), typeId,
        )
        RemovedBillTypeDto(
            monthIn(userId, month, today),
            BillTypePreviousDto(t.start?.toString(), t.labelId?.toString(), t.labelFrom?.toString()),
        )
    }

    /**
     * Undo of a remove from [rawMonth]: puts the card back as [previous] (the remove's answer) says. Refused when its
     * name or label has been taken since, or it was removed from another month; repeating it changes nothing.
     */
    suspend fun restore(userId: UUID, typeId: UUID, rawMonth: String, previous: BillTypePreviousDto, today: LocalDate): BillMonthDto = db.tx {
        val month = parseMonthField(rawMonth, "month")
        val start = previous.startMonth?.let { parseMonthField(it, "startMonth") }
        val labelFrom = previous.labelFrom?.let { parseMonthField(it, "labelFrom") }
        val label = previous.labelId?.toUuidOr400("labelId")
        lockOwner(userId)
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        val types = types(userId)
        val t = types.first { it.id == typeId }
        // Before the label is looked at: a repeated Undo is fine even if the label was deleted since.
        if (t.end == null) return@tx monthIn(userId, month, today)
        label?.let { lockLabel(userId, it) }
        if (t.end != month) throw conflict("Can't undo. ${t.name} has changed since.", "undo_changed")
        if (label != null && t.kind == WITHHOLDING) throw badRequest("Withholding is set by hand, not from a label.", field = "labelId")
        val others = types.filter { it.id != typeId }
        others.firstOrNull { it.key == t.key && (it.end == null || it.end > month) }?.let {
            throw conflict("Can't undo. ${it.name} is on your bills again.", "undo_name_taken")
        }
        if (label != null) {
            BillLabels(types).takenSince(t, label, labelFrom)?.let {
                throw conflict("Can't undo. \"${it.labelName}\" now fills in ${it.name}.", "undo_label_taken")
            }
        }
        update(
            "UPDATE bill_types SET end_month = NULL, start_month = ?, label_id = ?, label_from = ? WHERE id = ?",
            start?.atDay(1), label, labelFrom?.atDay(1).takeIf { label != null }, typeId,
        )
        monthIn(userId, month, today)
    }

    // ---------- Suggestions (§2.7)

    /** What to suggest in [month], and whether hidden ones could come back; nothing outside this month and the next. */
    private fun Tx.suggestions(userId: UUID, month: YearMonth, today: LocalDate, types: List<BillType>): Pair<List<BillSuggestion>, Boolean> {
        val thisMonth = YearMonth.from(today)
        if (month != thisMonth && month != thisMonth.plusMonths(1)) return emptyList<BillSuggestion>() to false
        val cards = types.filter { it.live(month) && it.permanent(month) }
        val hidden = query("SELECT suggestion_key FROM bill_suggestion_dismissals WHERE owner_id = ?", userId) { it.getString("suggestion_key") }.toSet()
        val (off, on) = BillSuggestion.entries.filter { s -> cards.none { s.matches(it.name) } }.partition { it.key in hidden }
        return on to off.isNotEmpty()
    }

    /** Hides suggested bills for the household; idempotent. */
    suspend fun dismissSuggestions(userId: UUID, req: BillSuggestionsRequest) = db.tx {
        val keys = suggestionKeys(req)
        lockOwner(userId)
        hideSuggestions(userId, keys)
    }

    /** Shows hidden suggestions again (Undo, or "Show suggestions"); idempotent. */
    suspend fun restoreSuggestions(userId: UUID, req: BillSuggestionsRequest) = db.tx {
        val keys = suggestionKeys(req)
        lockOwner(userId)
        update("DELETE FROM bill_suggestion_dismissals WHERE owner_id = ? AND suggestion_key = ANY(?)", userId, texts(keys))
    }

    private fun suggestionKeys(req: BillSuggestionsRequest): List<String> {
        val keys = req.keys
        if (req.all == (keys != null)) throw badRequest("Send keys or all.", field = "keys")
        if (keys == null) return BillSuggestion.KEYS
        if (keys.isEmpty() || !BillSuggestion.KEYS.containsAll(keys)) throw badRequest("Unknown suggestion", field = "keys")
        return keys
    }

    private fun Tx.hideSuggestions(userId: UUID, keys: List<String>) = update(
        "INSERT INTO bill_suggestion_dismissals (owner_id, suggestion_key) SELECT ?, unnest(?) ON CONFLICT DO NOTHING", userId, texts(keys.distinct()),
    )

    // ---------- Amounts

    /**
     * Sets one card's amount for [month]. For withholding, a month still showing last month's set saves that whole set
     * first, so the rest stay as they were and the next month carries from this one.
     */
    suspend fun setAmount(userId: UUID, month: YearMonth, typeId: UUID, cents: Long, today: LocalDate): BillMonthDto = db.tx {
        lockOwner(userId)
        requireOnScreen(userId, typeId, month)
        if (cents < 0) throw badRequest("Enter an amount of \$0 or more.", field = "amountCents")
        setAmountIn(userId, month, typeId, cents)
        monthIn(userId, month, today)
    }

    private fun Tx.setAmountIn(userId: UUID, month: YearMonth, typeId: UUID, cents: Long) {
        val first = month.atDay(1)
        val kind = kindOf(typeId)
        if (kind != WITHHOLDING && values(userId, month, month)[typeId to month]?.source == LABEL) {
            throw badRequest("This bill's transaction has posted, so its amount comes from the transaction.")
        }
        val latest = if (kind == WITHHOLDING) withholdingMonths(userId, month).lastOrNull() else null
        if (latest != null && latest != month) {
            // Items removed before this month stay out. One removed from this month is copied (hidden), for Undo.
            update(
                """INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid)
                   SELECT e.type_id, ?, e.amount_cents, e.payee, false FROM bill_entries e JOIN bill_types bt ON bt.id = e.type_id
                   WHERE bt.user_id = ? AND bt.kind = 'withholding' AND e.month = ? AND (bt.end_month IS NULL OR bt.end_month >= ?)
                   ON CONFLICT DO NOTHING""",
                first, userId, latest.atDay(1), first,
            )
        }
        update(
            """INSERT INTO bill_entries (type_id, month, amount_cents, paid, manual) VALUES (?, ?, ?, false, true)
               ON CONFLICT (type_id, month) DO UPDATE SET amount_cents = EXCLUDED.amount_cents, paid = false, manual = true""",
            typeId, first, cents,
        )
    }

    /** Removes a bill amount typed in for [month], so the card shows "—" again (imported entries and withholding stay). */
    suspend fun removeAmount(userId: UUID, month: YearMonth, typeId: UUID, today: LocalDate): BillMonthDto = db.tx {
        lockOwner(userId)
        requireOnScreen(userId, typeId, month)
        update("DELETE FROM bill_entries WHERE type_id = ? AND month = ? AND manual AND ? = 'bill'", typeId, month.atDay(1), kindOf(typeId))
        monthIn(userId, month, today)
    }

    /** The month's "Balance before" (null clears it). */
    suspend fun setBalanceBefore(userId: UUID, month: YearMonth, cents: Long?, today: LocalDate): BillMonthDto = db.tx {
        lockOwner(userId)
        if (cents == null) {
            update("DELETE FROM bill_months WHERE user_id = ? AND month = ?", userId, month.atDay(1))
        } else {
            update(
                """INSERT INTO bill_months (user_id, month, balance_before_cents) VALUES (?, ?, ?)
                   ON CONFLICT (user_id, month) DO UPDATE SET balance_before_cents = EXCLUDED.balance_before_cents""",
                userId, month.atDay(1), cents,
            )
        }
        monthIn(userId, month, today)
    }

    // ---------- Helpers

    /**
     * One Bills write per household at a time; family joins, leaves and account deletion lock the same row first.
     * NO KEY: it still blocks all of those and other Bills writes, but not inserts that only refer to the user. With a
     * plain FOR UPDATE, `POST /v1/labels` (holding its new label, waiting for the user row) and a Bills write creating
     * the same label (holding the user row, waiting for the label) would deadlock.
     */
    private fun Tx.lockOwner(userId: UUID) {
        one("SELECT id FROM users WHERE id = ? FOR NO KEY UPDATE", userId) { true } ?: throw notFound("Account")
    }

    /** 404s unless [label] is the household's; locked, so it can't be deleted before it's tied. */
    private fun Tx.lockLabel(userId: UUID, label: UUID) {
        one("SELECT id FROM labels WHERE id = ? AND user_id = ? FOR UPDATE", label, userId) { true } ?: throw notFound(Owned.LABEL.label)
    }

    /** The household's label called [name], created if needed, locked. Labels are also made and deleted outside the Bills lock. */
    private fun Tx.labelNamed(userId: UUID, name: String): UUID {
        repeat(3) {
            update("INSERT INTO labels (user_id, name) VALUES (?, ?) ON CONFLICT (user_id, lower(name)) DO NOTHING", userId, name)
            // Gone again only if someone deleted it in between.
            one("SELECT id FROM labels WHERE user_id = ? AND lower(name) = lower(?) FOR UPDATE", userId, name) { it.uuid("id") }?.let { return it }
        }
        throw notFound(Owned.LABEL.label)
    }

    /** 404s unless the card is the household's and hasn't been removed by [month]. */
    private fun Tx.requireOnScreen(userId: UUID, typeId: UUID, month: YearMonth) {
        requireOwned(Owned.BILL_TYPE, typeId, userId)
        if (exists("SELECT 1 FROM bill_types WHERE id = ? AND end_month <= ?", typeId, month.atDay(1))) throw notFound(Owned.BILL_TYPE.label)
    }

    private fun cleanName(raw: String): String = normalizeName(raw).also {
        if (it.isEmpty() || it.length > NAME_MAX) throw badRequest("Enter a name, up to $NAME_MAX characters.", field = "name")
    }

    private fun cleanLabelName(raw: String): String = normalizeName(raw).also {
        if (it.isEmpty() || it.length > LABEL_MAX) throw badRequest("Label name must be 1–$LABEL_MAX characters", field = "newLabelName")
    }

    private fun parseMonthField(raw: String, field: String): YearMonth =
        try { YearMonth.parse(raw) } catch (e: DateTimeParseException) { throw badRequest("$field must look like 2026-11", field = field) }

    private fun Tx.nameKey(name: String): String = one("SELECT bill_name_key(?) AS k", name) { it.getString("k") }!!

    private fun Tx.kindOf(typeId: UUID): String = one("SELECT kind FROM bill_types WHERE id = ?", typeId) { it.getString("kind") }!!

    /** Months up to [to] that have withholding entries, oldest first. */
    private fun Tx.withholdingMonths(userId: UUID, to: YearMonth): List<YearMonth> = query(
        """SELECT DISTINCT e.month FROM bill_entries e JOIN bill_types bt ON bt.id = e.type_id
           WHERE bt.user_id = ? AND bt.kind = 'withholding' AND e.month <= ? ORDER BY e.month""",
        userId, to.atDay(1),
    ) { YearMonth.from(it.date("month")) }

    /** All the household's cards, removed ones included, in screen order. */
    private fun Tx.types(userId: UUID): List<BillType> = query(
        """SELECT bt.*, bill_name_key(bt.name) AS name_key, l.name AS label_name FROM bill_types bt
           LEFT JOIN labels l ON l.id = bt.label_id
           WHERE bt.user_id = ? ORDER BY bt.kind = 'withholding', bt.position, bt.name, bt.id""",
        userId,
    ) {
        val label = it.uuidOrNull("label_id")
        BillType(
            it.uuid("id"), it.getString("name"), it.getString("name_key"), it.getString("kind"), it.getInt("position"),
            label, it.getString("label_name"), it.monthOrNull("label_from").takeIf { label != null },
            it.monthOrNull("start_month"), it.monthOrNull("end_month"),
        )
    }

    private fun ResultSet.monthOrNull(col: String): YearMonth? = getObject(col, LocalDate::class.java)?.let { YearMonth.from(it) }

    /**
     * Each card's amount per month in [from]..[to]. A bill: its imported entry; else the sum of the month's posted,
     * visible transactions with its label (paid; the payee is the biggest one's merchant); else its typed ("manual")
     * entry. Pending transactions don't count, so a typed amount holds until the real one posts. Withholding: its
     * entry; else, in a month without any, the latest earlier month's set (carried). A label counts from `label_from`.
     * Whether the card is on the screen that month ([BillType.live]) is the caller's to check.
     */
    private fun Tx.values(userId: UUID, from: YearMonth, to: YearMonth): Map<Pair<UUID, YearMonth>, Value> {
        val start = from.atDay(1)
        val end = to.plusMonths(1).atDay(1)
        val labeled = query(
            """SELECT bt.id, date_trunc('month', t.date)::date AS m, sum(t.amount_cents) AS total,
                      (array_agg(t.merchant ORDER BY t.amount_cents DESC))[1] AS payee
               FROM $LABELED_TRANSACTIONS WHERE bt.user_id = ? AND t.date >= ? AND t.date < ?
               GROUP BY bt.id, m""",
            userId, start, end,
        ) { (it.uuid("id") to YearMonth.from(it.date("m"))) to Value(it.getLong("total"), it.getString("payee"), true, LABEL) }
        // Bills in range, and all withholding up to [to] (a month may carry from long before [from]).
        data class Row(val type: UUID, val month: YearMonth, val kind: String, val value: Value)
        val rows = query(
            """SELECT e.type_id, e.month, bt.kind, e.amount_cents, e.payee, e.paid, e.manual FROM bill_entries e
               JOIN bill_types bt ON bt.id = e.type_id
               WHERE bt.user_id = ? AND e.month < ? AND (e.month >= ? OR bt.kind = 'withholding')""",
            userId, end, start,
        ) { Row(it.uuid("type_id"), YearMonth.from(it.date("month")), it.getString("kind"), Value(it.getLong("amount_cents"), it.getString("payee"), it.getBoolean("paid"), if (it.getBoolean("manual") && it.getString("kind") != WITHHOLDING) MANUAL else "entry")) }
        val out = HashMap<Pair<UUID, YearMonth>, Value>()
        labeled.forEach { (k, v) -> out[k] = v }
        rows.filter { it.month >= from }.forEach { r ->
            // An imported entry wins over the label's sum; a typed one only until the transaction posts.
            val key = r.type to r.month
            if (r.kind == WITHHOLDING || r.value.source != MANUAL || out[key]?.source != LABEL) out[key] = r.value
        }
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
        const val LABEL = "label"
        const val MANUAL = "manual"
        const val BILL = "bill"
        const val NEW = "new"
        const val BACK = "back"
        const val NAME_MAX = 60
        const val LABEL_MAX = 40
        val CHICAGO: ZoneId = ZoneId.of("America/Chicago")
        private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

        fun YearMonth.words(): String = format(MONTH_YEAR)

        fun nameConflict(message: String, code: String = "duplicate_name") = ApiException(HttpStatusCode.Conflict, code, message, "name")
        fun cardRemoved() = conflict("This card was removed, so it can't be changed.", "card_removed")
    }
}
