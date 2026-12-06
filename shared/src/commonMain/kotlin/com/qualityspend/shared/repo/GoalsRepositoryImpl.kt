package com.qualityspend.shared.repo

import com.qualityspend.shared.model.withSavingPaused
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.afterPaying
import com.qualityspend.shared.model.afterUnpaying
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.reopened
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.withSaved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/** Validation shared by the real and fake repositories (the server checks the same things). */
internal fun GoalDraft.problem(): AppError? = when {
    name.isBlank() -> AppError.Validation("Give the goal a name.")
    name.trim().length > GoalMath.NAME_MAX -> AppError.Validation("Goal names can be up to ${GoalMath.NAME_MAX} characters.")
    !GoalMath.isValidAmount(goal) -> AppError.Validation("Enter the goal amount.")
    autoSave && !GoalMath.isValidAmount(contribution) -> AppError.Validation("Enter how much to set aside each month.")
    !autoSave && (paycheck != null || increase != null) -> AppError.Validation("Turn on Auto save to save from paychecks or increase automatically.")
    !GoalMath.isValidDay(scheduleDay) -> AppError.Validation("Pick a day from 1 to 28, or the last day.")
    paycheck != null && !GoalMath.isValidPaycheckEvery(paycheck.every) ->
        AppError.Validation("Save on every 1 to ${GoalMath.PAYCHECK_EVERY_MAX} paychecks.")
    increase != null && !GoalMath.isValidIncrease(increase) -> AppError.Validation("Check the automatic increase.")
    else -> null
}

internal fun entryProblem(goal: SavingsGoal?, amount: Money, takeOut: Boolean): AppError? = when {
    !GoalMath.isValidAmount(amount) -> AppError.Validation("Enter an amount.")
    goal != null && !goal.status.holdsMoney -> AppError.Validation("This goal is complete. Reopen it to change its history.")
    takeOut && goal != null && !GoalMath.canWithdraw(amount, goal.saved) ->
        AppError.Validation("You can take out up to ${goal.saved.formatShort()}.")
    else -> null
}

/** Why [txn] can't be paid from [goal] (the server checks the same); null when it can, or isn't cached. */
internal fun payProblem(txn: Transaction?, goal: SavingsGoal?): AppError? = when {
    txn != null && !txn.canPayFromSavings -> AppError.Validation("Only purchases can be paid from savings.")
    txn?.paidFromGoal != null -> AppError.Validation("This purchase is already paid from ${txn.paidFromGoal.goalName}.")
    goal != null && !goal.status.holdsMoney -> AppError.Validation("This goal is complete. Reopen it to change its history.")
    goal != null && goal.saved.cents <= 0 -> AppError.Validation("Nothing is set aside in ${goal.name} yet.")
    else -> null
}

/** Removing [entry] would leave less than $0 saved (a later take-out depends on it). */
internal fun removeProblem(goal: SavingsGoal?, entry: SavingsEntry?): AppError? = when {
    goal == null || entry == null -> null
    !goal.status.holdsMoney -> AppError.Validation("This goal is complete. Reopen it to change its history.")
    goal.saved.cents - entry.amount.cents < 0 -> AppError.Validation("Remove the later take-outs first: saved can't go below \$0.")
    else -> null
}

/** What creating [this] sends; null without an account. */
internal fun GoalDraft.createRequest(): CreateGoalRequest? {
    val accountId = accountId ?: return null
    return CreateGoalRequest(
        name.trim(), goal.cents, accountId, if (autoSave) contribution.cents else 0,
        schedule = (if (paycheck != null) GoalSchedule.Paycheck else GoalSchedule.DayOfMonth).wire,
        scheduleDay = scheduleDay,
        paycheckPayer = paycheck?.payer,
        paycheckEvery = paycheck?.every ?: 1,
        autoIncrease = increase?.toDto(),
        autoSave = autoSave,
    )
}

/** Only the fields of [draft] that differ from [before] (everything when nothing is cached). */
internal fun GoalDraft.changesFrom(before: SavingsGoal?): UpdateGoalRequest {
    val name = name.trim()
    return UpdateGoalRequest(
        name = name.takeIf { before == null || it != before.name },
        goalCents = goal.cents.takeIf { before == null || it != before.goal.cents },
        accountId = accountId?.takeIf { before == null || it != before.accountId },
        contributionCents = contribution.cents.takeIf { autoSave && (before == null || it != before.contribution.cents) },
        scheduleDay = scheduleDay.takeIf { before == null || it != before.scheduleDay },
        schedule = (if (paycheck != null) GoalSchedule.Paycheck else GoalSchedule.DayOfMonth).wire
            .takeIf { before == null || it != before.schedule.wire },
        paycheckPayer = paycheck?.payer?.takeIf { before == null || it != before.paycheck?.payer },
        paycheckEvery = paycheck?.every?.takeIf { before == null || it != before.paycheck?.every },
        autoIncrease = when {
            before != null && increase == before.increase?.plan -> null
            increase == null -> if (before == null) null else AutoIncreaseDto(INCREASE_OFF, 0, 0)
            else -> increase.toDto()
        },
        autoSave = autoSave.takeIf { before == null || it != before.autoSave },
    )
}

/** [AutoIncreaseDto.kind] that turns an auto increase off. */
internal const val INCREASE_OFF = "off"

internal class GoalsRepositoryImpl(
    private val api: QualitySpendApi,
    private val clock: AppClock,
    private val coordinator: CacheCoordinator,
    /** The transactions cache, so "Paid from savings" updates the purchase everywhere it's shown. */
    private val store: TransactionStore,
) : GoalsRepository {
    private val _goals = MutableStateFlow(Loadable<List<SavingsGoal>>())
    override val goals: StateFlow<Loadable<List<SavingsGoal>>> = _goals.asStateFlow()
    /** Ledger flows by goal id; the map itself is swapped atomically (callers may be on any thread). */
    private val ledgers = MutableStateFlow<Map<String, MutableStateFlow<Loadable<List<SavingsEntry>>>>>(emptyMap())
    private val tempIds = MutableStateFlow(0)
    /** Ledger paging by goal id: what the app sees, plus the next page's cursor and a load counter (both private). */
    private val pagings = MutableStateFlow<Map<String, MutableStateFlow<EntriesPaging>>>(emptyMap())
    private val cursors = MutableStateFlow<Map<String, LedgerCursor>>(emptyMap())

    /** [loads] changes on every first-page load, so a load-more that finishes after one drops its stale page. */
    private data class LedgerCursor(val next: String?, val loads: Int)

    init {
        coordinator.onClear {
            _goals.value = Loadable()
            ledgers.value = emptyMap()
            pagings.value = emptyMap()
            cursors.value = emptyMap()
        }
    }

    private fun paging(goalId: String): MutableStateFlow<EntriesPaging> {
        pagings.value[goalId]?.let { return it }
        pagings.update { m -> if (goalId in m) m else m + (goalId to MutableStateFlow(EntriesPaging())) }
        return pagings.value.getValue(goalId)
    }

    private fun ledger(goalId: String): MutableStateFlow<Loadable<List<SavingsEntry>>> {
        ledgers.value[goalId]?.let { return it }
        ledgers.update { m -> if (goalId in m) m else m + (goalId to MutableStateFlow(Loadable())) }
        return ledgers.value.getValue(goalId)
    }

    private val refreshLock = Mutex()
    private var running: CompletableDeferred<ApiResult<List<SavingsGoal>>>? = null

    /**
     * One request at a time: a refresh asked for while one is running (two screens opening at once) waits
     * for that one's result instead of sending another.
     */
    override suspend fun refresh(): ApiResult<List<SavingsGoal>> {
        val (mine, shared) = refreshLock.withLock {
            running?.let { false to it } ?: (true to CompletableDeferred<ApiResult<List<SavingsGoal>>>().also { running = it })
        }
        if (!mine) {
            return try {
                shared.await()
            } catch (e: CancellationException) {
                // The caller that sent it was cancelled (left its screen): ask again unless we were cancelled too.
                currentCoroutineContext().ensureActive()
                refresh()
            }
        }
        try {
            val r = loadGoals()
            shared.complete(r)
            return r
        } catch (e: Throwable) {
            shared.completeExceptionally(e)
            throw e
        } finally {
            refreshLock.withLock { if (running === shared) running = null }
        }
    }

    private suspend fun loadGoals(): ApiResult<List<SavingsGoal>> {
        val r = _goals.loadFrom(coordinator) { api.goals().map { l -> l.map { it.toDomain() }.sorted() } }
        if (r is ApiResult.Ok) {
            ledgers.value.filterValues { it.value.value != null }.keys.forEach { refreshEntries(it) }
        }
        return r
    }

    override fun entries(goalId: String): StateFlow<Loadable<List<SavingsEntry>>> = ledger(goalId).asStateFlow()

    override fun entriesPaging(goalId: String): StateFlow<EntriesPaging> = paging(goalId).asStateFlow()

    override suspend fun refreshEntries(goalId: String): ApiResult<List<SavingsEntry>> {
        val flow = ledger(goalId)
        flow.startLoading()
        return when (val r = api.goalEntries(goalId, ENTRIES_PAGE_SIZE)) {
            is ApiResult.Ok -> {
                val items = r.value.items.map { it.toDomain() }
                cursors.update { m -> m + (goalId to LedgerCursor(r.value.nextCursor, (m[goalId]?.loads ?: 0) + 1)) }
                paging(goalId).value = EntriesPaging(hasMore = r.value.nextCursor != null)
                flow.loaded(items)
                ApiResult.Ok(items)
            }
            is ApiResult.Err -> r.also { flow.failed(it.error) }
        }
    }

    override suspend fun loadMoreEntries(goalId: String): ApiResult<List<SavingsEntry>> {
        val flow = ledger(goalId)
        val p = paging(goalId)
        val loaded = flow.value.value ?: return ApiResult.Ok(emptyList())
        val at = cursors.value[goalId]
        val cursor = at?.next ?: return ApiResult.Ok(loaded)
        val before = p.value
        if (before.loadingMore || !p.compareAndSet(before, before.copy(loadingMore = true, error = null))) return ApiResult.Ok(loaded)
        val r = api.goalEntries(goalId, ENTRIES_PAGE_SIZE, cursor)
        // The first page was reloaded meanwhile (a refresh): that ledger wins, this page is dropped.
        if (cursors.value[goalId]?.loads != at.loads) {
            p.update { it.copy(loadingMore = false) }
            return ApiResult.Ok(flow.value.value.orEmpty())
        }
        return when (r) {
            is ApiResult.Ok -> {
                val more = r.value.items.map { it.toDomain() }
                cursors.update { m -> m + (goalId to at.copy(next = r.value.nextCursor)) }
                // Keyset pages don't overlap, but an entry added on this device may already be in the list.
                flow.update { l -> l.copy(value = l.value?.let { cur -> cur + more.filter { e -> cur.none { it.id == e.id } } }) }
                p.value = EntriesPaging(hasMore = r.value.nextCursor != null)
                ApiResult.Ok(flow.value.value.orEmpty())
            }
            is ApiResult.Err -> r.also { p.update { it.copy(loadingMore = false, error = r.error) } }
        }
    }

    override suspend fun create(draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        val req = draft.createRequest() ?: return ApiResult.Err(AppError.Validation("Pick an account."))
        return api.createGoal(req).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) _goals.update { it.copy(value = (it.value.orEmpty() + r.value).sorted()) }
        }
    }

    override suspend fun update(id: String, draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        val before = goal(id)
        val req = draft.changesFrom(before)
        if (before != null && req == UpdateGoalRequest()) return ApiResult.Ok(before)
        return edit(id, req) { g -> g.edited(draft, clock.today()) }
    }

    override suspend fun setStatus(id: String, status: GoalStatus): ApiResult<SavingsGoal> =
        edit(id, UpdateGoalRequest(status = status.wire)) { g ->
            when {
                status == GoalStatus.Active && !g.status.holdsMoney -> g.reopened(clock.today())
                status == GoalStatus.Active -> g // only completed and paid goals reopen; anything else is the server's call
                else -> g.copy(status = status)
            }
        }

    override suspend fun setSavingPaused(id: String, paused: Boolean): ApiResult<SavingsGoal> {
        val g = goal(id)
        if (g != null && !g.canPause) return ApiResult.Err(AppError.Validation("Only a goal that's saving on its own can be paused."))
        return edit(id, UpdateGoalRequest(paused = paused)) { it.withSavingPaused(paused, clock.today()) }
    }

    override suspend fun paycheckCandidates(accountId: String): ApiResult<List<PaycheckCandidate>> =
        api.paycheckCandidates(accountId).map { l -> l.map { it.toDomain() } }

    override suspend fun delete(id: String): ApiResult<Unit> {
        val before = _goals.value.value
        _goals.update { l -> l.copy(value = before?.filterNot { it.id == id }) }
        return api.deleteGoal(id).also { r ->
            if (r is ApiResult.Err) {
                _goals.update { it.copy(value = before) }
            } else {
                // Its ledger went with it: purchases paid from it count in budgets again.
                store.cache.value.values.filter { it.paidFromGoal?.goalId == id }.forEach { t -> store.replace(t, t.copy(paidFromGoal = null)) }
                coordinator.dataChanged()
            }
        }
    }

    override suspend fun addMoney(goalId: String, amount: Money, note: String?): ApiResult<SavingsEntry> {
        entryProblem(goal(goalId), amount, takeOut = false)?.let { return ApiResult.Err(it) }
        return addEntry(goalId, EntryKind.OneTime, amount, note)
    }

    override suspend fun takeOut(goalId: String, amount: Money, note: String?): ApiResult<SavingsEntry> {
        entryProblem(goal(goalId), amount, takeOut = true)?.let { return ApiResult.Err(it) }
        return addEntry(goalId, EntryKind.Withdrawal, amount, note)
    }

    private suspend fun addEntry(goalId: String, kind: EntryKind, amount: Money, note: String?): ApiResult<SavingsEntry> {
        val signed = if (kind == EntryKind.Withdrawal) -amount else amount
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val temp = SavingsEntry(
            "${SavingsEntry.PENDING_PREFIX}${tempIds.updateAndGet { it + 1 }}", goalId, kind, signed, clock.today(),
            note = cleanNote, createdAt = clock.now(),
        )
        changeSaved(goalId, signed)
        ledger(goalId).update { l -> l.copy(value = l.value?.let { listOf(temp) + it }) }
        return when (val r = api.addGoalEntry(goalId, AddEntryRequest(kind.wire, amount.cents, cleanNote))) {
            is ApiResult.Ok -> {
                val entry = r.value.entry.toDomain()
                replace(r.value.goal.toDomain())
                ledger(goalId).update { l -> l.copy(value = l.value?.map { if (it.id == temp.id) entry else it }) }
                ApiResult.Ok(entry)
            }
            is ApiResult.Err -> {
                changeSaved(goalId, -signed) // only this add's own amount, so a later edit isn't undone
                ledger(goalId).update { l -> l.copy(value = l.value?.filterNot { it.id == temp.id }) }
                r
            }
        }
    }

    override suspend fun removeEntry(goalId: String, entryId: String): ApiResult<SavingsGoal> {
        val entry = ledger(goalId).value.value?.firstOrNull { it.id == entryId }
        removeProblem(goal(goalId), entry)?.let { return ApiResult.Err(it) }
        var position = -1
        if (entry != null) {
            changeSaved(goalId, -entry.amount)
            ledger(goalId).update { l ->
                position = l.value?.indexOfFirst { it.id == entryId } ?: -1
                l.copy(value = l.value?.filterNot { it.id == entryId })
            }
        }
        return when (val r = api.deleteGoalEntry(goalId, entryId).map { it.toDomain() }) {
            is ApiResult.Ok -> {
                replace(r.value)
                // A removed "Paid" line puts its purchase back in budgets.
                entry?.transactionId?.let { tid -> setPaidFrom(tid, null, onlyEntryId = entryId) }
                r
            }
            is ApiResult.Err -> {
                if (entry != null) {
                    changeSaved(goalId, entry.amount)
                    ledger(goalId).update { l -> l.copy(value = l.value?.let { insertAt(it, position, entry) }) }
                }
                r
            }
        }
    }

    override suspend fun restoreEntry(goalId: String, entry: SavingsEntry): ApiResult<SavingsEntry> {
        changeSaved(goalId, entry.amount)
        ledger(goalId).update { l -> l.copy(value = l.value?.let { (it + entry).sortedWith(ledgerOrder) }) }
        return when (val r = api.restoreGoalEntry(goalId, entry.id)) {
            is ApiResult.Ok -> {
                val goal = r.value.goal.toDomain()
                val restored = r.value.entry.toDomain()
                replace(goal)
                restored.transactionId?.let { tid -> setPaidFrom(tid, PaidFromGoal(goalId, goal.name, restored.id, -restored.amount)) }
                ApiResult.Ok(restored)
            }
            is ApiResult.Err -> {
                changeSaved(goalId, -entry.amount)
                ledger(goalId).update { l -> l.copy(value = l.value?.filterNot { it.id == entry.id }) }
                r
            }
        }
    }

    override suspend fun payFromGoal(transactionId: String, goalId: String): ApiResult<GoalPayment> {
        val txn = store[transactionId]
        val before = goal(goalId)
        payProblem(txn, before)?.let { return ApiResult.Err(it) }
        val amount = if (txn != null && before != null) GoalMath.paidAmount(txn.amount, before.saved) else null
        val guessTxn = if (txn != null && before != null && amount != null) {
            txn.copy(paidFromGoal = PaidFromGoal(goalId, before.name, "${SavingsEntry.PENDING_PREFIX}${tempIds.updateAndGet { it + 1 }}", amount))
        } else null
        val guessGoal = if (before != null && amount != null) before.afterPaying(amount, clock.today()) else null
        if (guessTxn != null) store.replace(txn, guessTxn)
        if (guessGoal != null) replace(guessGoal)
        return when (val r = api.payFromGoal(transactionId, goalId)) {
            is ApiResult.Ok -> ApiResult.Ok(
                settlePayment(r.value.transaction.toDomain(), r.value.goal.toDomain()).copy(reachedBefore = before?.status == GoalStatus.Reached),
            )
            is ApiResult.Err -> {
                if (guessTxn != null && store[transactionId] == guessTxn) store.replace(guessTxn, txn)
                if (guessGoal != null && before != null && goal(goalId) == guessGoal) replace(before)
                r
            }
        }
    }

    override suspend fun removePaidFromGoal(transactionId: String): ApiResult<GoalPayment> {
        val txn = store[transactionId]
        val paid = txn?.paidFromGoal
        if (paid?.isPending == true) return ApiResult.Err(AppError.Validation("Still saving. Try again in a moment."))
        val before = paid?.let { goal(it.goalId) }
        val guessTxn = txn?.copy(paidFromGoal = null)
        val guessGoal = if (paid != null) before?.afterUnpaying(paid.amount, clock.today()) else null
        if (guessTxn != null && paid != null) store.replace(txn, guessTxn)
        if (guessGoal != null) replace(guessGoal)
        return when (val r = api.removePaidFromGoal(transactionId)) {
            is ApiResult.Ok -> ApiResult.Ok(settlePayment(r.value.transaction.toDomain(), r.value.goal.toDomain()))
            is ApiResult.Err -> {
                if (guessTxn != null && store[transactionId] == guessTxn) store.replace(guessTxn, txn)
                if (guessGoal != null && before != null && goal(before.id) == guessGoal) replace(before)
                r
            }
        }
    }

    /** The server's purchase and goal win; budgets refresh, and an open ledger reloads (its "Paid" line came or went). */
    private suspend fun settlePayment(txn: Transaction, goal: SavingsGoal): GoalPayment {
        store.replace(store[txn.id], txn)
        replace(goal)
        coordinator.dataChanged()
        if (ledgers.value[goal.id]?.value?.value != null) refreshEntries(goal.id)
        return GoalPayment(txn, goal)
    }

    /** Sets the cached purchase's "Paid from" ([onlyEntryId]: only if it's still that ledger line) and refreshes budgets. */
    private fun setPaidFrom(transactionId: String, paid: PaidFromGoal?, onlyEntryId: String? = null) {
        val t = store[transactionId]
        if (t != null && (onlyEntryId == null || t.paidFromGoal?.entryId == onlyEntryId)) store.replace(t, t.copy(paidFromGoal = paid))
        coordinator.dataChanged()
    }

    private suspend fun edit(id: String, req: UpdateGoalRequest, optimistic: (SavingsGoal) -> SavingsGoal): ApiResult<SavingsGoal> {
        val before = goal(id)
        if (before != null) replace(optimistic(before))
        return when (val r = api.updateGoal(id, req).map { it.toDomain() }) {
            is ApiResult.Ok -> { replace(r.value); r }
            is ApiResult.Err -> { if (before != null) replace(before); r }
        }
    }

    private fun changeSaved(goalId: String, delta: Money) =
        _goals.update { l -> l.copy(value = l.value?.map { if (it.id == goalId) it.withSaved(delta, clock.today()) else it }) }

    private fun replace(g: SavingsGoal) = _goals.update { l -> l.copy(value = l.value?.map { if (it.id == g.id) g else it }) }

    private fun List<SavingsGoal>.sorted() = sortedWith(compareBy<SavingsGoal> { it.position }.thenBy { it.name })
}

/** Newest first, like the server. */
internal val ledgerOrder = compareByDescending<SavingsEntry> { it.onDate }.thenByDescending { it.createdAt }

private fun <T> insertAt(list: List<T>, index: Int, item: T): List<T> =
    if (index < 0 || index > list.size) listOf(item) + list else list.toMutableList().apply { add(index, item) }

/** Ledger lines per request: a screenful and then some (the server allows up to 200). */
internal const val ENTRIES_PAGE_SIZE = 50
