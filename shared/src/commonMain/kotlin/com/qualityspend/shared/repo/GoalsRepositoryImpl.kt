package com.qualityspend.shared.repo

import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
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
    !GoalMath.isValidAmount(contribution) -> AppError.Validation("Enter how much to set aside each month.")
    !GoalMath.isValidDay(scheduleDay) -> AppError.Validation("Pick a day from 1 to 28, or the last day.")
    else -> null
}

internal fun entryProblem(goal: SavingsGoal?, amount: Money, takeOut: Boolean): AppError? = when {
    !GoalMath.isValidAmount(amount) -> AppError.Validation("Enter an amount.")
    goal != null && !goal.status.holdsMoney -> AppError.Validation("This goal is complete. Reopen it to change its history.")
    takeOut && goal != null && !GoalMath.canWithdraw(amount, goal.saved) ->
        AppError.Validation("You can take out up to ${goal.saved.formatShort()}.")
    else -> null
}

/** Removing [entry] would leave less than $0 saved (a later take-out depends on it). */
internal fun removeProblem(goal: SavingsGoal?, entry: SavingsEntry?): AppError? = when {
    goal == null || entry == null -> null
    !goal.status.holdsMoney -> AppError.Validation("This goal is complete. Reopen it to change its history.")
    goal.saved.cents - entry.amount.cents < 0 -> AppError.Validation("Remove the later take-outs first: saved can't go below \$0.")
    else -> null
}

/** Only the fields of [draft] that differ from [before] (everything when nothing is cached). */
internal fun GoalDraft.changesFrom(before: SavingsGoal?): UpdateGoalRequest {
    val name = name.trim()
    return UpdateGoalRequest(
        name = name.takeIf { before == null || it != before.name },
        goalCents = goal.cents.takeIf { before == null || it != before.goal.cents },
        accountId = accountId?.takeIf { before == null || it != before.accountId },
        contributionCents = contribution.cents.takeIf { before == null || it != before.contribution.cents },
        scheduleDay = scheduleDay.takeIf { before == null || it != before.scheduleDay },
    )
}

internal class GoalsRepositoryImpl(
    private val api: QualitySpendApi,
    private val clock: AppClock,
    coordinator: CacheCoordinator,
) : GoalsRepository {
    private val _goals = MutableStateFlow(Loadable<List<SavingsGoal>>())
    override val goals: StateFlow<Loadable<List<SavingsGoal>>> = _goals.asStateFlow()
    /** Ledger flows by goal id; the map itself is swapped atomically (callers may be on any thread). */
    private val ledgers = MutableStateFlow<Map<String, MutableStateFlow<Loadable<List<SavingsEntry>>>>>(emptyMap())
    private val tempIds = MutableStateFlow(0)

    init {
        coordinator.onClear {
            _goals.value = Loadable()
            ledgers.value = emptyMap()
        }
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
        val r = _goals.loadFrom { api.goals().map { l -> l.map { it.toDomain() }.sorted() } }
        if (r is ApiResult.Ok) {
            ledgers.value.filterValues { it.value.value != null }.keys.forEach { refreshEntries(it) }
        }
        return r
    }

    override fun entries(goalId: String): StateFlow<Loadable<List<SavingsEntry>>> = ledger(goalId).asStateFlow()

    override suspend fun refreshEntries(goalId: String): ApiResult<List<SavingsEntry>> =
        ledger(goalId).loadFrom { api.goalEntries(goalId).map { l -> l.map { it.toDomain() } } }

    override suspend fun create(draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        val accountId = draft.accountId ?: return ApiResult.Err(AppError.Validation("Pick an account."))
        val req = CreateGoalRequest(draft.name.trim(), draft.goal.cents, accountId, draft.contribution.cents, scheduleDay = draft.scheduleDay)
        return api.createGoal(req).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) _goals.update { it.copy(value = (it.value.orEmpty() + r.value).sorted()) }
        }
    }

    override suspend fun update(id: String, draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        val before = goal(id)
        val req = draft.changesFrom(before)
        if (before != null && req == UpdateGoalRequest()) return ApiResult.Ok(before)
        return edit(id, req) { g ->
            g.copy(name = draft.name.trim(), goal = draft.goal, accountId = draft.accountId ?: g.accountId, contribution = draft.contribution, scheduleDay = draft.scheduleDay)
                .withSaved(Money.ZERO, clock.today())
        }
    }

    override suspend fun setStatus(id: String, status: GoalStatus): ApiResult<SavingsGoal> =
        edit(id, UpdateGoalRequest(status = status.wire)) { g ->
            when {
                status == GoalStatus.Active && g.status == GoalStatus.Completed -> g.reopened(clock.today())
                status == GoalStatus.Active -> g // only completed goals reopen; anything else is the server's call
                else -> g.copy(status = status)
            }
        }

    override suspend fun delete(id: String): ApiResult<Unit> {
        val before = _goals.value.value
        _goals.update { l -> l.copy(value = before?.filterNot { it.id == id }) }
        return api.deleteGoal(id).also { r -> if (r is ApiResult.Err) _goals.update { it.copy(value = before) } }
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
            is ApiResult.Ok -> { replace(r.value); r }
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
                replace(r.value.goal.toDomain())
                ApiResult.Ok(r.value.entry.toDomain())
            }
            is ApiResult.Err -> {
                changeSaved(goalId, -entry.amount)
                ledger(goalId).update { l -> l.copy(value = l.value?.filterNot { it.id == entry.id }) }
                r
            }
        }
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
