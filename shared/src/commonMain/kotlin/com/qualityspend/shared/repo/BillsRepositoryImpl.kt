package com.qualityspend.shared.repo

import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.api.RestoreBillTypeRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.getOrNull
import com.qualityspend.shared.core.map
import com.qualityspend.shared.core.onOk
import com.qualityspend.shared.model.AddedBillCard
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NewBillCard
import com.qualityspend.shared.model.billNameKey
import com.qualityspend.shared.model.toDomain
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth

/** The calls [BillsRepositoryImpl] makes: the real server's ([ServerBillsApi]) or the fake's. */
internal interface BillsApi {
    suspend fun month(month: YearMonth): ApiResult<BillMonthDto>
    suspend fun chart(typeId: String, month: YearMonth): ApiResult<BillHistoryDto>
    suspend fun create(month: YearMonth, req: CreateBillTypeRequest): ApiResult<CreatedBillTypeDto>
    suspend fun update(typeId: String, req: BillTypeUpdate): ApiResult<BillCardDto>
    suspend fun remove(typeId: String, month: YearMonth): ApiResult<RemovedBillTypeDto>
    suspend fun restore(typeId: String, req: RestoreBillTypeRequest): ApiResult<BillMonthDto>
    suspend fun dismissSuggestions(req: BillSuggestionsRequest): ApiResult<Unit>
    suspend fun restoreSuggestions(req: BillSuggestionsRequest): ApiResult<Unit>
    suspend fun setAmount(typeId: String, month: YearMonth, cents: Long): ApiResult<BillMonthDto>
    suspend fun removeAmount(typeId: String, month: YearMonth): ApiResult<BillMonthDto>
    suspend fun setBalance(month: YearMonth, cents: Long?): ApiResult<BillMonthDto>
    suspend fun markGuideSeen(guide: String): ApiResult<Unit>
}

/** [QualitySpendApi] with the device's date on every call that takes it. */
internal class ServerBillsApi(private val api: QualitySpendApi, private val clock: AppClock) : BillsApi {
    private val today get() = clock.today().toString()

    override suspend fun month(month: YearMonth) = api.bills(month.toString(), today)
    override suspend fun chart(typeId: String, month: YearMonth) = api.billChart(typeId, month.toString())
    override suspend fun create(month: YearMonth, req: CreateBillTypeRequest) = api.createBillType(month.toString(), req, today)
    override suspend fun update(typeId: String, req: BillTypeUpdate) = api.updateBillType(typeId, req, today)
    override suspend fun remove(typeId: String, month: YearMonth) = api.removeBillType(typeId, month.toString(), today)
    override suspend fun restore(typeId: String, req: RestoreBillTypeRequest) = api.restoreBillType(typeId, req, today)
    override suspend fun dismissSuggestions(req: BillSuggestionsRequest) = api.dismissBillSuggestions(req)
    override suspend fun restoreSuggestions(req: BillSuggestionsRequest) = api.restoreBillSuggestions(req)
    override suspend fun setAmount(typeId: String, month: YearMonth, cents: Long) = api.setBillAmount(month.toString(), typeId, cents, today)
    override suspend fun removeAmount(typeId: String, month: YearMonth) = api.removeBillAmount(month.toString(), typeId, today)
    override suspend fun setBalance(month: YearMonth, cents: Long?) = api.setBillBalance(month.toString(), cents, today)
    override suspend fun markGuideSeen(guide: String) = api.markGuideSeen(guide)
}

/**
 * What's on screen for a month is the server's last answer with the edits under way ([Edit]) drawn over it, so a refetch
 * that lands during an edit can't undo it, and a rollback just drops the edit.
 *
 * A change on the server [marks][Slot.marks] the months it may have touched. A fetch that started before the mark is
 * asked again rather than stored, and a marked month nobody is fetching is fetched once in the background.
 */
internal class BillsRepositoryImpl(
    private val api: BillsApi,
    coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
    private val labels: LabelsRepository? = null,
    private val guides: SeenGuides = SeenGuides(coordinator),
) : BillsRepository {

    private class Edit(val apply: (BillMonth) -> BillMonth)

    /** [load]: the server's month, without edits. Stale when [marks] went past [seen], the mark its last fetch started at. */
    private data class Slot(val load: Loadable<BillMonth> = Loadable(), val marks: Int = 0, val seen: Int = 0, val fetching: Int = 0) {
        val stale get() = marks != seen && fetching == 0 && load.value != null
        fun marked() = if (load.value != null || fetching > 0) copy(marks = marks + 1) else this
        fun fetched(load: Loadable<BillMonth>) = copy(load = load.copy(loading = fetching > 1), fetching = fetching - 1)
    }

    /**
     * An add this session. [result]: the saved card's id or the error; null while it's under way. [savedId]: the saved
     * card's id, there before the months list it ([result] comes after).
     */
    private data class Add(val name: String, val result: ApiResult<String>? = null, val savedId: String? = null)

    private data class State(
        /** Bumped when the caches are cleared (sign-out, another family): nothing from before may be written after. */
        val epoch: Int = 0,
        val slots: Map<YearMonth, Slot> = emptyMap(),
        val edits: List<Edit> = emptyList(),
        /** Adds that got no answer (with an empty `createId`) → the `createId` they used. */
        val unanswered: Map<NewBillCard, String> = emptyMap(),
        /** By [NewBillCard.pendingId]. */
        val adds: Map<String, Add> = emptyMap(),
        /** The walkthrough's "seen" wasn't saved; the next month that loads sends it once more. */
        val guideUnsaved: Boolean = false,
    ) {
        fun slot(m: YearMonth) = slots[m] ?: Slot()
        fun with(m: YearMonth, slot: Slot) = copy(slots = slots + (m to slot))
        fun shown(b: BillMonth) = edits.fold(b) { month, e -> e.apply(month) }
        fun shown(m: YearMonth): Loadable<BillMonth> = slot(m).load.let { l -> l.copy(value = l.value?.let(::shown)) }
    }

    private val state = MutableStateFlow(State())
    private val flows = MutableStateFlow<Map<YearMonth, MutableStateFlow<Loadable<BillMonth>>>>(emptyMap())

    init {
        coordinator.onDataChanged {
            change { s -> s.copy(slots = s.slots.mapValues { it.value.marked() }) }
            fetchStale()
        }
        coordinator.onClear { change { State(epoch = it.epoch + 1) } }
    }

    private fun flow(m: YearMonth) =
        flows.updateAndGet { if (m in it) it else it + (m to MutableStateFlow(Loadable())) }.getValue(m)

    private fun change(f: (State) -> State) {
        state.update(f)
        // Whoever published last checks that it published the latest, so two threads can't leave an older month showing.
        do {
            val s = state.value
            flows.value.forEach { (m, flow) -> flow.value = s.shown(m) }
        } while (state.value !== s)
    }

    // ---------- Loading

    override fun month(month: YearMonth): StateFlow<Loadable<BillMonth>> = flow(month).asStateFlow()

    override suspend fun refresh(month: YearMonth): ApiResult<BillMonth> = fetch(month)!!

    override suspend fun history(typeId: String, month: YearMonth): ApiResult<BillHistory> = api.chart(typeId, month).map { it.toDomain() }

    /** [onlyStale]: null without a request when the month is fresh, or being fetched, by now. */
    private suspend fun fetch(m: YearMonth, onlyStale: Boolean = false): ApiResult<BillMonth>? {
        flow(m)
        while (true) {
            var start: State? = null
            change { s ->
                start = null
                val slot = s.slot(m)
                if (onlyStale && !slot.stale) return@change s
                s.with(m, slot.copy(load = slot.load.copy(loading = true, error = null), fetching = slot.fetching + 1)).also { start = it }
            }
            val began = start ?: return null
            val marks = began.slot(m).marks
            val r = try {
                api.month(m).map { it.toDomain() }
            } catch (e: CancellationException) {
                change { s -> if (s.epoch != began.epoch) s else s.with(m, s.slot(m).let { it.fetched(it.load) }) }
                fetchStale()
                throw e
            }
            var again = false
            change { s ->
                again = false
                if (s.epoch != began.epoch) return@change s
                val slot = s.slot(m)
                if (slot.marks != marks) {
                    again = true
                    // Still loading: the next round starts right away.
                    return@change s.with(m, slot.copy(fetching = slot.fetching - 1))
                }
                s.with(m, slot.copy(seen = marks).fetched(if (r is ApiResult.Err) slot.load.copy(error = r.error) else Loadable(r.getOrNull())))
            }
            if (again && !onlyStale) continue
            if (r is ApiResult.Ok) saveGuideAgain()
            return r.map { state.value.shown(it) }
        }
    }

    private fun fetchStale() {
        scope.launch {
            while (true) {
                val m = state.value.let { s -> s.slots.keys.firstOrNull { s.slot(it).stale } } ?: break
                fetch(m, onlyStale = true)
            }
        }
    }

    // ---------- Writing

    /**
     * What a saved change does to the months here. [reply]: the server's copy of one. [apply]: the change drawn on the
     * others until their refetch lands. [reload]: which ones to refetch.
     */
    private class Saved(val reply: BillMonth? = null, val apply: (BillMonth) -> BillMonth = { it }, val reload: (YearMonth) -> Boolean = { true })

    /**
     * Shows [edit] while [call] runs, then drops it: for the [saved] change, or (failed or cancelled) for nothing. Then the
     * loaded months refetch once; after a failure only with [reloadOnError].
     *
     * [call] gets the real id of [typeId]: a pending card's write waits for its add. If that fails, or the session ends
     * first, nothing is sent and the write fails too.
     */
    private suspend fun <T> write(
        edit: Edit? = null,
        reloadOnError: Boolean = true,
        typeId: String = "",
        epoch: Int = state.value.epoch,
        saved: (T) -> Saved,
        call: suspend (typeId: String) -> ApiResult<T>,
    ): ApiResult<T> {
        if (edit != null) change { if (it.epoch == epoch) it.copy(edits = it.edits + edit) else it }
        var done = Saved()
        try {
            val id = when (val real = realId(typeId)) {
                is ApiResult.Ok -> real.value
                // The add refetched already.
                is ApiResult.Err -> { done = Saved(reload = { false }); return real }
            }
            val r = call(id)
            done = if (r is ApiResult.Ok) saved(r.value) else Saved(reload = { reloadOnError })
            return r
        } finally {
            change { s -> if (s.epoch == epoch) s.copy(slots = s.settled(done), edits = s.edits.filterNot { it === edit }) else s }
            fetchStale()
        }
    }

    /** [typeId], or for a [BillCard.pending] card the saved card's id, once its add has an answer. */
    private suspend fun realId(typeId: String): ApiResult<String> {
        if (!typeId.startsWith(BillCard.PENDING_PREFIX)) return ApiResult.Ok(typeId)
        // Not there: from before the caches were cleared (which also ends the wait).
        return state.first { s -> s.adds[typeId].let { it == null || it.result != null } }.adds[typeId]?.result ?: ApiResult.Err(AppError.Unauthorized)
    }

    private fun State.settled(done: Saved): Map<YearMonth, Slot> {
        val reply = done.reply
        val all = if (reply != null && reply.month !in slots) slots + (reply.month to Slot()) else slots
        return all.mapValues { (m, slot) ->
            when {
                // A fetch under way is older than the reply; one isn't needed unless the caller wants it.
                m == reply?.month -> slot.copy(load = slot.load.copy(value = reply, error = null)).marked().let { if (done.reload(m)) it else it.copy(seen = it.marks) }
                done.reload(m) -> slot.copy(load = slot.load.copy(value = slot.load.value?.let(done.apply))).marked()
                else -> slot
            }
        }
    }

    // ---------- Adding, renaming, labels

    @OptIn(ExperimentalUuidApi::class)
    override fun newCard(month: YearMonth, kind: BillKind, name: String, amount: Money?, suggestionKey: String?): NewBillCard {
        val card = NewBillCard(month, kind, name, amount, suggestionKey, createId = "")
        val new = card.copy(createId = state.value.unanswered[card] ?: Uuid.random().toString())
        // Known from here on, so a write on it waits even if it gets here before [add] does (iOS starts both as tasks).
        state.update { it.copy(adds = it.adds + (new.pendingId to Add(name))) }
        return new
    }

    override suspend fun add(card: NewBillCard): ApiResult<AddedBillCard> {
        val req = CreateBillTypeRequest(card.createId, card.kind.wire, card.name, card.suggestionKey, card.amount?.cents)
        // Until there's a clear answer, the same card again is the same add (also if the screen goes away meanwhile).
        val unanswered = card.copy(createId = "")
        val epoch = state.value.epoch
        state.update {
            if (it.epoch != epoch) it else it.copy(unanswered = it.unanswered + (unanswered to card.createId), adds = it.adds + (card.pendingId to Add(card.name)))
        }
        val optimistic = card.suggestionKey != null
        // Cancelled: no answer, as offline.
        var result: ApiResult<String> = ApiResult.Err(AppError.Offline)
        try {
            return send(card, req, unanswered, optimistic, epoch).also { r -> result = r.map { it.typeId } }
        } finally {
            // Last, so a waiting write finds the saved card in the months.
            change { if (it.epoch == epoch) it.copy(adds = it.adds + (card.pendingId to Add(card.name, result, result.getOrNull()))) else it }
        }
    }

    override fun savedCardId(pendingId: String): String? = state.value.adds[pendingId]?.savedId

    private suspend fun send(card: NewBillCard, req: CreateBillTypeRequest, unanswered: NewBillCard, optimistic: Boolean, epoch: Int): ApiResult<AddedBillCard> =
        write(
            epoch = epoch,
            edit = if (optimistic) Edit { it.withAdded(card, card.pendingId) } else null,
            saved = { added: AddedBillCard -> Saved(added.month, { if (optimistic) it.withAdded(card, added.typeId) else it }) },
        ) {
            var r = api.create(card.month, req)
            if (r is ApiResult.Err && r.error == AppError.Offline) r = api.create(card.month, req)
            val error = (r as? ApiResult.Err)?.error
            if (error != AppError.Offline && error !is AppError.Server) {
                state.update { if (it.epoch == epoch) it.copy(unanswered = it.unanswered - unanswered) else it }
            }
            r.map { it.toDomain() }.onOk { added ->
                state.update { if (it.epoch == epoch) it.copy(adds = it.adds + (card.pendingId to (it.adds[card.pendingId] ?: Add(card.name)).copy(savedId = added.typeId))) else it }
            }
        }

    /**
     * [card] as [typeId], from its month on, in place of its suggestion. A month that has a card with the name already (the
     * server saved it, or someone in the family did) keeps that one.
     */
    private fun BillMonth.withAdded(card: NewBillCard, typeId: String): BillMonth {
        if (month < card.month) return this
        val rest = suggestions.filterNot { it.key == card.suggestionKey }
        val key = billNameKey(card.name)
        if (cards.any { billNameKey(it.name) == key && (it.endMonth == null || it.endMonth > month) }) return copy(suggestions = rest)
        val new = BillCard(typeId, card.name, card.kind, card.amount, payee = null, paid = false, fromLabel = false, labelId = null, labelName = null)
        val at = if (card.kind == BillKind.Bill) bills.size else cards.size
        return copy(cards = cards.take(at) + new + cards.drop(at), suggestions = rest)
    }

    override suspend fun rename(typeId: String, name: String, month: YearMonth) =
        update(typeId, BillTypeUpdate(name = name, month = month.toString())) { copy(name = it.name) }

    override suspend fun setLabel(typeId: String, labelId: String?, month: YearMonth) =
        update(typeId, BillTypeUpdate(labelId = labelId, clearLabel = labelId == null, month = month.toString())) { withLabelOf(it) }

    override suspend fun createLabel(typeId: String, name: String, month: YearMonth) =
        update(typeId, BillTypeUpdate(newLabelName = name, month = month.toString())) { withLabelOf(it) }
            // The label list doesn't know the new one yet.
            .onOk { if (labels?.labels?.value?.value != null) scope.launch { labels.refresh() } }

    private fun BillCard.withLabelOf(c: BillCard) = copy(labelId = c.labelId, labelName = c.labelName, labelFrom = c.labelFrom)

    /** [changed]: the card in each loaded month, given the server's copy (which has no month's amount). */
    private suspend fun update(typeId: String, req: BillTypeUpdate, changed: BillCard.(BillCard) -> BillCard): ApiResult<BillCard> =
        write(typeId = typeId, saved = { new: BillCard ->
            Saved(apply = { m -> m.copy(cards = m.cards.map { if (it.typeId == new.typeId) it.changed(new) else it }) })
        }) { id -> api.update(id, req).map { it.toDomain() } }

    // ---------- Removing and Undo

    override suspend fun remove(typeId: String, month: YearMonth): ApiResult<BillRemoval> {
        fun isIt(c: BillCard): Boolean {
            if (c.typeId == typeId) return true
            val add = state.value.adds[typeId] ?: return false
            // While the add is under way a refetch can bring the saved card before its id is known here: it has the name.
            return if (add.result != null) add.result.getOrNull() == c.typeId else c.endMonth == null && billNameKey(c.name) == billNameKey(add.name)
        }
        val here = loaded().mapNotNull { m -> m.cards.withIndex().firstOrNull { isIt(it.value) }?.let { m.month to it } }.toMap()
        val name = here.values.firstOrNull()?.value?.name ?: state.value.adds[typeId]?.name.orEmpty()
        val gone = Edit { m -> if (m.month < month) m else m.copy(cards = m.cards.filterNot(::isIt)) }
        var id = typeId
        val epoch = state.value.epoch
        return write(gone, typeId = typeId, epoch = epoch, saved = { r: RemovedBillTypeDto -> Saved(r.month.toDomain(), gone.apply) }) {
            id = it
            // The card may be one whose add got no answer. Its `createId` would find the removed card again and add nothing.
            // Dropped as the remove goes out, as its answer can get lost too. A card that's still there refuses its name.
            state.update { s -> if (s.epoch == epoch) s.copy(unanswered = emptyMap()) else s }
            api.remove(it, month)
        }
            .map { r ->
                val cards = here.filterKeys { it >= month }.mapValues { (_, c) -> IndexedValue(c.index, c.value.copy(typeId = id)) }
                BillRemoval(id, name, month, r.previous, cards)
            }
    }

    override suspend fun undoRemove(removal: BillRemoval): ApiResult<Unit> {
        val previous = removal.previous ?: return ApiResult.Err(AppError.fromCode(409, "undo_changed", null))
        val back = Edit { m ->
            val card = removal.cards[m.month]
            if (card == null || m.cards.any { it.typeId == removal.typeId }) m else m.copy(cards = m.cards.toMutableList().apply { add(card.index.coerceIn(0, size), card.value) })
        }
        return write(back, saved = { r: BillMonth -> Saved(r, back.apply) }) {
            api.restore(removal.typeId, RestoreBillTypeRequest(removal.month.toString(), previous)).map { it.toDomain() }
        }.map { }
    }

    private fun loaded(): List<BillMonth> = state.value.let { s -> s.slots.keys.mapNotNull { s.shown(it).value } }

    // ---------- Suggestions

    override suspend fun hideSuggestions(month: YearMonth, key: String?): ApiResult<HiddenBillSuggestions> {
        val before = loaded().associate { it.month to it.suggestions }.filterValues { it.isNotEmpty() }
        val hidden = before[month].orEmpty().filter { key == null || it.key == key }
        fun hides(k: String) = key == null || k == key
        val gone = Edit { m ->
            if (m.suggestions.none { hides(it.key) }) m else m.copy(suggestions = m.suggestions.filterNot { hides(it.key) }, canRestoreSuggestions = true)
        }
        val req = if (key == null) BillSuggestionsRequest(all = true) else BillSuggestionsRequest(keys = listOf(key))
        return write(gone, saved = { _: Unit -> Saved(apply = gone.apply) }) { api.dismissSuggestions(req) }
            .map { HiddenBillSuggestions(hidden, all = key == null, before) }
    }

    override suspend fun restoreSuggestions(hidden: HiddenBillSuggestions?): ApiResult<Unit> {
        val keys = hidden?.suggestions?.map { it.key }
        if (keys != null && keys.isEmpty()) return ApiResult.Ok(Unit)
        // "Show suggestions" has nothing to draw until the months refetch: only the server knows what was hidden.
        val back = if (hidden == null || keys == null) null else Edit { m ->
            val was = hidden.before[m.month].orEmpty()
            val now = m.suggestions.map { it.key }.toSet()
            m.copy(suggestions = was.filter { it.key in now || it.key in keys } + m.suggestions.filter { s -> was.none { it.key == s.key } })
        }
        val req = if (keys == null) BillSuggestionsRequest(all = true) else BillSuggestionsRequest(keys = keys)
        return write(back, saved = { _: Unit -> Saved(apply = back?.apply ?: { it }) }) { api.restoreSuggestions(req) }
    }

    // ---------- Amounts

    override suspend fun setAmount(typeId: String, month: YearMonth, amount: Money) =
        // Later months carry this month's withholding.
        saveMonth(reload = { it > month }) { api.setAmount(typeId, month, amount.cents) }

    override suspend fun removeAmount(typeId: String, month: YearMonth) = saveMonth { api.removeAmount(typeId, month) }

    override suspend fun setBalanceBefore(month: YearMonth, balance: Money?) = saveMonth { api.setBalance(month, balance?.cents) }

    private suspend fun saveMonth(reload: (YearMonth) -> Boolean = { false }, call: suspend () -> ApiResult<BillMonthDto>): ApiResult<BillMonth> =
        write(reloadOnError = false, saved = { r: BillMonth -> Saved(r, reload = reload) }) { call().map { it.toDomain() } }
            .map { state.value.shown(it) }

    // ---------- Walkthrough

    override suspend fun markWalkthroughSeen(): ApiResult<Unit> {
        val epoch = state.value.epoch
        guides.add(Me.GUIDE_BILLS)
        // Unsaved until the server says so, also when the screen goes away first. Not for whoever signs in next.
        var saved = false
        try {
            return api.markGuideSeen(Me.GUIDE_BILLS).onOk { saved = true }
        } finally {
            if (!saved) state.update { if (it.epoch == epoch) it.copy(guideUnsaved = true) else it }
        }
    }

    private fun saveGuideAgain() {
        if (!state.getAndUpdate { it.copy(guideUnsaved = false) }.guideUnsaved) return
        scope.launch { api.markGuideSeen(Me.GUIDE_BILLS) }
    }
}
