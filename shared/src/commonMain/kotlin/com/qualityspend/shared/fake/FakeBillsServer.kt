package com.qualityspend.shared.fake

import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillContinuesOnDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillLabelUseDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BillSuggestionDto
import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypePreviousDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.api.RestoreBillTypeRequest
import com.qualityspend.shared.display.BILL_LABEL_MAX
import com.qualityspend.shared.display.BILL_NAME_MAX
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.billNameKey
import com.qualityspend.shared.model.toHistoryDto
import com.qualityspend.shared.model.withTotals
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minusMonth
import kotlinx.datetime.plusMonth
import kotlinx.datetime.yearMonth

/** A stored card: `bill_types`. [start] null: an old import, on the screen only in months with an amount or the one after. */
data class FakeBillCard(
    val id: String,
    val name: String,
    val kind: BillKind = BillKind.Bill,
    val position: Int = 0,
    val labelId: String? = null,
    val labelFrom: YearMonth? = null,
    val start: YearMonth? = null,
    /** The first month it's gone; null: not removed. */
    val end: YearMonth? = null,
) {
    internal val key get() = billNameKey(name)
    internal fun live(m: YearMonth) = end == null || m < end
    internal fun permanent(m: YearMonth) = start != null && start <= m
}

/** A stored amount: imported, or [typed] by hand. */
data class FakeBillEntry(val typeId: String, val month: YearMonth, val cents: Long, val payee: String? = null, val typed: Boolean = false, val paid: Boolean = false)

/** A month's posted transactions with a label, added up. */
data class FakeLabeledSum(val labelId: String, val month: YearMonth, val cents: Long, val payee: String? = null)

/** What the server answers instead: turned into an `AppError` as a real answer is. */
internal class FakeBillsError(val status: Int, val code: String, override val message: String, val field: String? = null) : Exception(message)

/**
 * The server's Bills rules (design/bills-setup/plan.md §2) in memory, for previews and tests. It answers every call in
 * `web/test/golden/bills-rules.json` exactly as the real server did; when the rules change, that file changes first.
 * Ids made here are "new-1", "new-label-1".
 *
 * Start it empty (a first visit), from [FakeBills.sample], or with the cards a test needs.
 */
class FakeBillsServer(
    cards: List<FakeBillCard> = emptyList(),
    labels: List<Label> = emptyList(),
    entries: List<FakeBillEntry> = emptyList(),
    sums: List<FakeLabeledSum> = emptyList(),
    balances: Map<YearMonth, Long> = emptyMap(),
    /** Suggestions already hidden, by key ([SUGGESTION_KEYS]: all of them, as for a household that had cards). */
    hidden: Set<String> = emptySet(),
    /** The server's own date: a client's `today` more than 2 days off it is ignored. Null: whatever the client says. */
    private val date: LocalDate? = null,
    /** Extra chart months for a card, used where the rules find no amount. */
    private val chartExtras: (typeId: String, month: YearMonth) -> List<BillPoint>? = { _, _ -> null },
) {
    /** While set, changes wait for it before they reach the server, so a test can act while one is under way. */
    var gate: CompletableDeferred<Unit>? = null
    /** Every call that arrived, oldest first ("POST /v1/bills/2026-12/types"). */
    val calls: List<String> get() = log
    private var log = emptyList<String>()

    /** Labels made elsewhere in the app, and where one made here goes: set by [FakeBackend]. */
    internal var otherLabels: () -> List<Label> = { emptyList() }
    internal var onLabelMade: (Label) -> Unit = {}

    private data class Created(val typeId: String, val result: String)
    private data class Data(
        val cards: List<FakeBillCard>, val labels: List<Label>, val entries: Map<Pair<String, YearMonth>, FakeBillEntry>,
        val balances: Map<YearMonth, Long>, val hidden: Set<String>, val created: Map<String, Created> = emptyMap(),
    )

    private val sums = sums.groupBy { it.labelId to it.month }
    private var data = Data(cards, labels, entries.associateBy { it.typeId to it.month }, balances, hidden)
    private var madeCards = 0
    private var madeLabels = 0

    internal suspend fun <T> call(line: String, write: Boolean, block: () -> T): T {
        log = log + line
        if (write) gate?.await()
        val before = data
        return try { block() } catch (e: FakeBillsError) { data = before; throw e }
    }

    // ---------- Reading

    private data class Value(val cents: Long, val payee: String?, val paid: Boolean, val source: String)

    private fun cards() = data.cards.sortedWith(compareBy({ it.kind == BillKind.Withholding }, { it.position }, { it.name }, { it.id }))
    private fun allLabels() = data.labels + otherLabels().filter { o -> data.labels.none { it.id == o.id } }
    private fun labelName(id: String?) = allLabels().firstOrNull { it.id == id }?.name

    private fun sum(c: FakeBillCard, m: YearMonth): Value? {
        if (c.kind != BillKind.Bill || c.labelId == null || (c.labelFrom != null && m < c.labelFrom)) return null
        val posted = sums[c.labelId to m] ?: return null
        return Value(posted.sumOf { it.cents }, posted.maxBy { it.cents }.payee, true, "label")
    }

    /** A card's amount in a month, whether or not the card is on the screen then. */
    private fun value(c: FakeBillCard, m: YearMonth): Value? {
        val own = data.entries[c.id to m]
        if (c.kind == BillKind.Withholding) {
            val set = withholdingMonth(m) ?: return null
            if (set == m) return own?.let { Value(it.cents, it.payee, it.paid, "entry") }
            return data.entries[c.id to set]?.let { Value(it.cents, it.payee, false, "carried") }
        }
        if (own != null && !own.typed) return Value(own.cents, own.payee, own.paid, "entry")
        return sum(c, m) ?: own?.let { Value(it.cents, it.payee, it.paid, "manual") }
    }

    /** The latest month up to [m] with a withholding set of its own. */
    private fun withholdingMonth(m: YearMonth): YearMonth? {
        val ids = data.cards.filter { it.kind == BillKind.Withholding }.map { it.id }.toSet()
        return data.entries.keys.filter { (id, month) -> id in ids && month <= m }.maxOfOrNull { it.second }
    }

    private fun shown(c: FakeBillCard, m: YearMonth) = c.live(m) && (c.permanent(m) || value(c, m) != null || value(c, m.minusMonth()) != null)

    private fun dto(c: FakeBillCard) = BillCardDto(
        c.id, c.name, c.kind.wire, labelId = c.labelId, labelName = labelName(c.labelId),
        endMonth = c.end?.toString(), labelFrom = c.labelFrom?.takeIf { c.labelId != null }?.toString(),
    )

    internal fun month(m: YearMonth, today: LocalDate): BillMonthDto {
        val thisMonth = trusted(today).yearMonth
        val offered = if (m == thisMonth || m == thisMonth.plusMonth()) {
            val here = data.cards.filter { it.live(m) && it.permanent(m) }
            Suggestion.entries.filter { s -> here.none { s.matches(it.name) } }
        } else emptyList()
        return BillMonthDto(
            m.toString(),
            cards().filter { shown(it, m) }.map { c ->
                val v = value(c, m)
                dto(c).copy(amountCents = v?.cents, payee = v?.payee, paid = v?.paid ?: false, source = v?.source)
            },
            data.balances[m],
            suggestions = offered.filter { it.key !in data.hidden }.map { BillSuggestionDto(it.key, it.label) },
            canRestoreSuggestions = offered.any { it.key in data.hidden },
            labelUse = cards().mapNotNull { it.labelId }.distinct().flatMap { label ->
                val pick = pick(label, m, by = null)
                fun FakeBillCard.use(inUse: Boolean) = BillLabelUseDto(label, id, name, inUse)
                pick.inUse.map { it.use(true) }.ifEmpty { listOfNotNull(pick.source?.use(false)) }
            },
        ).withTotals()
    }

    internal fun chart(typeId: String, to: YearMonth): BillHistoryDto {
        val card = card(typeId)
        val extras = chartExtras(typeId, to)
        var m = to
        repeat(11) { m = m.minusMonth() }
        val points = List(12) { i ->
            val month = m.also { m = m.plusMonth() }
            val found = chartValue(card, month)
            when {
                found != null -> BillPointDto(month.toString(), found.second.cents, found.second.payee, found.first.name.takeIf { found.first.key != card.key })
                else -> BillPointDto(month.toString(), extras?.getOrNull(i)?.amount?.cents, extras?.getOrNull(i)?.payee)
            }
        }
        val next = if (card.labelId == null || card.end == null) null else holders(card.labelId, card.id)
            .filter { it.labelFrom != null && it.labelFrom >= card.end }.minWithOrNull(compareBy({ it.labelFrom }, { it.position }))
        return points.toHistoryDto().copy(continuesOn = next?.let { BillContinuesOnDto(it.name, it.labelFrom.toString()) })
    }

    private fun chartValue(c: FakeBillCard, m: YearMonth): Pair<FakeBillCard, Value>? {
        if (c.live(m)) value(c, m)?.let { return c to it }
        if (c.labelId == null || c.labelFrom == null || m >= c.labelFrom) return null
        return holders(c.labelId, c.id).filter { it.end != null && it.end <= c.labelFrom }.latestEnded()?.let { chartValue(it, m) }
    }

    // ---------- Adding, renaming, labels

    /** The second is true when it was added now (201), false for a repeated `createId` (200). */
    internal fun create(m: YearMonth, req: CreateBillTypeRequest, today: LocalDate): Pair<CreatedBillTypeDto, Boolean> {
        val kind = BillKind.entries.firstOrNull { it.wire == req.kind } ?: bad("kind must be bill or withholding", "kind")
        val name = clean(req.name, BILL_NAME_MAX) ?: bad("Enter a name, up to $BILL_NAME_MAX characters.", "name")
        if (req.suggestionKey != null && (kind != BillKind.Bill || req.suggestionKey !in SUGGESTION_KEYS)) bad("Unknown suggestion", "suggestionKey")
        if (kind == BillKind.Bill && req.amountCents != null) bad("A bill is added without an amount.", "amountCents")
        if (kind == BillKind.Withholding && (req.amountCents == null || req.amountCents < 0)) bad("Enter an amount of \$0 or more.", "amountCents")
        data.created[req.createId]?.let { return CreatedBillTypeDto(it.typeId, it.result, month(m, today)) to false }
        val old = checkName(billNameKey(name), kind, m, adding = true, self = null)
        val id = old?.id ?: "new-${++madeCards}"
        if (old != null) edit(id) { it.copy(start = m) }
        else data = data.copy(cards = data.cards + FakeBillCard(id, name, kind, (data.cards.maxOfOrNull { it.position } ?: -1) + 1, start = m))
        val result = if (old != null) "back" else "new"
        data = data.copy(created = data.created + (req.createId to Created(id, result)), hidden = data.hidden + setOfNotNull(req.suggestionKey))
        req.amountCents?.let { saveAmount(card(id), m, it) }
        return CreatedBillTypeDto(id, result, month(m, today)) to true
    }

    internal fun update(typeId: String, req: BillTypeUpdate, today: LocalDate): BillCardDto {
        val m = req.month?.let(YearMonth::parse) ?: trusted(today).yearMonth
        val name = req.name?.let { clean(it, BILL_NAME_MAX) ?: bad("Enter a name, up to $BILL_NAME_MAX characters.", "name") }
        val newLabel = req.newLabelName?.let { clean(it, BILL_LABEL_MAX) ?: bad("Label name must be 1–$BILL_LABEL_MAX characters", "newLabelName") }
        if (newLabel != null && (req.labelId != null || req.clearLabel)) bad("Pick one label change.", "newLabelName")
        val card = card(typeId)
        val label = req.labelId?.takeUnless { req.clearLabel }?.also(::requireLabel)
        if ((label != null || newLabel != null) && card.kind == BillKind.Withholding) bad("Withholding is set by hand, not from a label.")
        if (card.end != null && (name != null || label != null || newLabel != null || req.clearLabel)) removed()
        if (name != null && name != card.name) {
            checkName(billNameKey(name), card.kind, m, adding = false, self = typeId)
            edit(typeId) { it.copy(name = name) }
        }
        val tie = label ?: newLabel?.let(::labelNamed)
        when {
            req.clearLabel -> edit(typeId) { it.copy(labelId = null, labelFrom = null) }
            tie != null && tie != card.labelId -> {
                val pick = pick(tie, m, by = typeId)
                pick.inUse.firstOrNull()?.let { conflict("label_in_use", "\"${labelName(tie)}\" already fills in ${it.name}. Pick another label.") }
                pick.losing.forEach { c -> edit(c.id) { it.copy(labelId = null, labelFrom = null) } }
                pick.ending.forEach { c -> edit(c.id) { it.copy(end = m) } }
                edit(typeId) { it.copy(labelId = tie, labelFrom = pick.source?.end?.let { end -> maxOf(end, m) }) }
            }
        }
        return dto(card(typeId))
    }

    /** §2.3: the old import to bring back when [adding] its name; null when the name is free. */
    private fun checkName(key: String, kind: BillKind, m: YearMonth, adding: Boolean, self: String?): FakeBillCard? {
        val same = cards().filter { it.key == key && it.id != self }
        same.filter { it.end != null && it.end > m }.latestEnded()?.let {
            val until = "${it.name} is on your bills until ${Formatters.monthTitle(it.end!!)}."
            conflict("name_until", if (adding) "$until Add it again from that month on." else "$until Pick another name.", "name")
        }
        val current = same.filter { it.end == null }.sortedBy { it.position }
        current.firstOrNull { it.kind != kind || shown(it, m) }?.let { conflict("duplicate_name", "You already have a card called ${it.name}.", "name") }
        val old = current.firstOrNull() ?: return null
        if (adding) return old
        conflict("duplicate_name", "An older card is called ${old.name}. Pick another name, or add ${old.name} to bring it back.", "name")
    }

    /** §2.4: the cards that stop a pick, the old imports that end or lose the label, and the old card it's taken from. */
    private class Pick(val inUse: List<FakeBillCard>, val ending: List<FakeBillCard>, val losing: List<FakeBillCard>, val source: FakeBillCard?)

    private fun pick(label: String, m: YearMonth, by: String?): Pick {
        val holders = holders(label, by)
        val (losing, ending) = holders.filter { it.end == null }.partition { it.labelFrom != null && it.labelFrom >= m }
        val source = (holders - losing.toSet()).map { if (it.end == null) it.copy(end = m) else it }.latestEnded()
        return Pick(holders.filter { showingFrom(it, m) }, ending, losing, source)
    }

    /** Not removed, and on the screen in [m] or a later month (an amount the month before counts too). */
    private fun showingFrom(c: FakeBillCard, m: YearMonth): Boolean {
        val since = m.minusMonth()
        return c.end == null && (
            c.start != null || data.entries.keys.any { (id, month) -> id == c.id && month >= since } ||
                sums.keys.any { (label, month) -> label == c.labelId && month >= since && sum(c, month) != null }
            )
    }

    private fun holders(label: String, except: String?) = cards().filter { it.labelId == label && it.id != except }
    private fun List<FakeBillCard>.latestEnded() = filter { it.end != null }.sortedBy { it.position }.maxByOrNull { it.end!! }

    private fun requireLabel(id: String) { if (allLabels().none { it.id == id }) missing("Label") }

    private fun labelNamed(name: String): String {
        allLabels().firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it.id }
        val label = Label("new-label-${++madeLabels}", name)
        data = data.copy(labels = data.labels + label)
        onLabelMade(label)
        return label.id
    }

    // ---------- Removing and Undo

    internal fun remove(typeId: String, m: YearMonth, today: LocalDate): RemovedBillTypeDto {
        val c = card(typeId)
        if (c.end != null) {
            if (c.end != m) removed()
            return RemovedBillTypeDto(month(m, today))
        }
        val keepsLabel = c.labelId != null && (c.labelFrom == null || c.labelFrom < m)
        edit(typeId) {
            it.copy(end = m, start = it.start?.takeIf { s -> s < m }, labelId = it.labelId.takeIf { keepsLabel }, labelFrom = it.labelFrom.takeIf { keepsLabel })
        }
        return RemovedBillTypeDto(month(m, today), BillTypePreviousDto(c.start?.toString(), c.labelId, c.labelFrom?.takeIf { c.labelId != null }?.toString()))
    }

    internal fun restore(typeId: String, req: RestoreBillTypeRequest, today: LocalDate): BillMonthDto {
        val m = YearMonth.parse(req.month)
        val start = req.previous.startMonth?.let(YearMonth::parse)
        val from = req.previous.labelFrom?.let(YearMonth::parse)
        val label = req.previous.labelId
        val c = card(typeId)
        if (c.end == null) return month(m, today)
        label?.let(::requireLabel)
        if (c.end != m) conflict("undo_changed", "Can't undo. ${c.name} has changed since.")
        cards().firstOrNull { it.id != typeId && it.key == c.key && (it.end == null || it.end > m) }
            ?.let { conflict("undo_name_taken", "Can't undo. ${it.name} is on your bills again.") }
        if (label != null) {
            holders(label, typeId).firstOrNull { o ->
                val overlaps = o.end == null || from == null || o.end > from
                val sharedBefore = c.labelId == label && (o.labelFrom == null || o.labelFrom < m)
                overlaps && !sharedBefore
            }?.let { conflict("undo_label_taken", "Can't undo. \"${labelName(label)}\" now fills in ${it.name}.") }
        }
        edit(typeId) { it.copy(end = null, start = start, labelId = label, labelFrom = from.takeIf { label != null }) }
        return month(m, today)
    }

    // ---------- Suggestions

    internal fun dismiss(req: BillSuggestionsRequest) { data = data.copy(hidden = data.hidden + keys(req)) }
    internal fun showAgain(req: BillSuggestionsRequest) { data = data.copy(hidden = data.hidden - keys(req)) }

    private fun keys(req: BillSuggestionsRequest): Set<String> {
        val keys = req.keys
        if (req.all == (keys != null)) bad("Send keys or all.", "keys")
        if (keys == null) return SUGGESTION_KEYS
        if (keys.isEmpty() || !SUGGESTION_KEYS.containsAll(keys)) bad("Unknown suggestion", "keys")
        return keys.toSet()
    }

    // ---------- Amounts

    internal fun setAmount(typeId: String, m: YearMonth, cents: Long, today: LocalDate): BillMonthDto {
        val c = onScreen(typeId, m)
        if (cents < 0) bad("Enter an amount of \$0 or more.", "amountCents")
        saveAmount(c, m, cents)
        return month(m, today)
    }

    private fun saveAmount(c: FakeBillCard, m: YearMonth, cents: Long) {
        if (c.kind == BillKind.Bill && value(c, m)?.source == "label") bad("This bill's transaction has posted, so its amount comes from the transaction.")
        val entries = data.entries.toMutableMap()
        val set = if (c.kind == BillKind.Withholding) withholdingMonth(m) else null
        if (set != null && set != m) {
            // The carried set becomes this month's own. One removed from this month is copied too (hidden), for Undo.
            data.cards.filter { it.kind == BillKind.Withholding && (it.end == null || it.end >= m) }.forEach { o ->
                data.entries[o.id to set]?.let { entries[o.id to m] = it.copy(month = m, paid = false, typed = false) }
            }
        }
        entries[c.id to m] = FakeBillEntry(c.id, m, cents, payee = entries[c.id to m]?.payee, typed = true)
        data = data.copy(entries = entries)
    }

    internal fun removeAmount(typeId: String, m: YearMonth, today: LocalDate): BillMonthDto {
        val c = onScreen(typeId, m)
        if (c.kind == BillKind.Bill && data.entries[c.id to m]?.typed == true) data = data.copy(entries = data.entries - (c.id to m))
        return month(m, today)
    }

    internal fun setBalance(m: YearMonth, cents: Long?, today: LocalDate): BillMonthDto {
        data = data.copy(balances = if (cents == null) data.balances - m else data.balances + (m to cents))
        return month(m, today)
    }

    // ---------- Helpers

    private fun trusted(today: LocalDate) = date?.takeIf { abs(it.daysUntil(today)) > 2 } ?: today
    private fun card(id: String) = data.cards.firstOrNull { it.id == id } ?: missing("Bill")
    private fun onScreen(id: String, m: YearMonth) = card(id).also { if (!it.live(m)) missing("Bill") }
    private fun edit(id: String, f: (FakeBillCard) -> FakeBillCard) { data = data.copy(cards = data.cards.map { if (it.id == id) f(it) else it }) }
    private fun clean(raw: String, max: Int) = raw.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() && it.length <= max }

    private fun bad(message: String, field: String? = null): Nothing = throw FakeBillsError(400, "bad_request", message, field)
    private fun missing(what: String): Nothing = throw FakeBillsError(404, "not_found", "$what not found")
    private fun conflict(code: String, message: String, field: String? = null): Nothing = throw FakeBillsError(409, code, message, field)
    private fun removed(): Nothing = conflict("card_removed", "This card was removed, so it can't be changed.")

    private enum class Suggestion(val key: String, val label: String, vararg val words: String) {
        Electricity("electricity", "Electricity", "electric", "electricity"),
        Water("water", "Water/Sewer", "water", "sewer"),
        Gas("gas", "Gas", "gas"),
        Internet("internet", "Internet", "internet", "wifi"),
        Tv("tv", "TV", "tv", "cable"),
        Phone("phone", "Phone", "phone", "mobile"),
        Trash("trash", "Trash", "trash", "waste", "garbage"),
        Insurance("insurance", "Insurance", "insurance");

        fun matches(cardName: String) = cardName.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { it in words }
    }

    companion object {
        /** Every suggestion's key, in order. */
        val SUGGESTION_KEYS: Set<String> = Suggestion.entries.map { it.key }.toSet()
    }
}
