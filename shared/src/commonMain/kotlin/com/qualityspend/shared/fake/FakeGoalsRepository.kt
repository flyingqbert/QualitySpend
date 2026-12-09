package com.qualityspend.shared.fake

import com.qualityspend.shared.model.withSavingPaused
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.withSaved
import com.qualityspend.shared.model.afterPaying
import com.qualityspend.shared.model.afterUnpaying
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.reopened
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.EntriesPaging
import com.qualityspend.shared.repo.problem
import com.qualityspend.shared.repo.entryProblem
import com.qualityspend.shared.repo.payProblem
import com.qualityspend.shared.repo.ledgerOrder
import com.qualityspend.shared.repo.removeProblem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeGoalsRepository(private val b: FakeBackend) : GoalsRepository {
    private val flow = MutableStateFlow(Loadable(b.goalList.value))
    override val goals: StateFlow<Loadable<List<SavingsGoal>>> = flow.asStateFlow()
    private val ledgers = HashMap<String, MutableStateFlow<Loadable<List<SavingsEntry>>>>()
    private val today get() = b.data.today

    private fun publish() {
        flow.update { Loadable(b.goalList.value.sortedBy { it.position }) }
        ledgers.forEach { (id, f) -> f.value = Loadable(b.goalLedgers[id].orEmpty()) }
    }
    private fun ledgerFlow(id: String) = ledgers.getOrPut(id) { MutableStateFlow(Loadable(b.goalLedgers[id].orEmpty())) }
    private fun find(id: String) = b.goalList.value.firstOrNull { it.id == id }
    private fun put(g: SavingsGoal) { b.goalList.update { l -> l.map { if (it.id == g.id) g else it } } }

    override suspend fun refresh() = ok(b.goalList.value).also { publish() }
    override fun entries(goalId: String): StateFlow<Loadable<List<SavingsEntry>>> = ledgerFlow(goalId).asStateFlow()
    override suspend fun refreshEntries(goalId: String) = ok(b.goalLedgers[goalId].orEmpty()).also { publish() }
    /** The sample ledgers fit in one page. */
    override fun entriesPaging(goalId: String): StateFlow<EntriesPaging> = MutableStateFlow(EntriesPaging()).asStateFlow()
    override suspend fun loadMoreEntries(goalId: String) = ok(b.goalLedgers[goalId].orEmpty())

    override suspend fun create(draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (b.goalList.value.any { it.name.equals(draft.name.trim(), true) }) return ApiResult.Err(AppError.DuplicateName("You already have a goal called ${draft.name.trim()}."))
        val accountId = draft.accountId ?: return ApiResult.Err(AppError.Validation("Pick an account."))
        var g = draft.copy(accountId = accountId).newGoal(today, b.newId("goal")).copy(position = b.goalList.value.size)
        b.goalLedgers[g.id] = emptyList()
        // Like the server: a goal made on its scheduled day sets that day's amount aside straight away.
        val first = GoalMath.nextScheduledDate(g.scheduleDay, g.scheduleStart, null)
        if (g.autoSave && g.paycheck == null && first == today) {
            val amount = GoalMath.cappedContribution(g.contribution, g.saved, g.goal)
            b.goalLedgers[g.id] = listOf(SavingsEntry(b.newId("entry"), g.id, EntryKind.Scheduled, amount, today, createdAt = b.data.now))
            g = g.copy(scheduledThrough = today).withSaved(amount, today)
        }
        b.goalList.update { it + g }
        publish()
        return ok(g)
    }

    override suspend fun update(id: String, draft: GoalDraft): ApiResult<SavingsGoal> {
        draft.problem()?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val g = find(id) ?: return ApiResult.Err(AppError.NotFound())
        if (b.goalList.value.any { it.id != id && it.name.equals(draft.name.trim(), true) }) return ApiResult.Err(AppError.DuplicateName("You already have a goal called ${draft.name.trim()}."))
        val updated = g.edited(draft, today)
        put(updated); publish()
        return ok(updated)
    }

    override suspend fun paycheckCandidates(accountId: String): ApiResult<List<PaycheckCandidate>> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        return ok(b.data.paycheckCandidates[accountId].orEmpty())
    }

    override suspend fun setSavingPaused(id: String, paused: Boolean): ApiResult<SavingsGoal> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val g = find(id) ?: return ApiResult.Err(AppError.NotFound())
        if (!g.canPause) return ApiResult.Err(AppError.Validation("Only a goal that's saving on its own can be paused."))
        val updated = g.withSavingPaused(paused, today)
        put(updated); publish()
        return ok(updated)
    }

    override suspend fun setStatus(id: String, status: GoalStatus): ApiResult<SavingsGoal> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val g = find(id) ?: return ApiResult.Err(AppError.NotFound())
        val updated = when {
            status == GoalStatus.Active && !g.status.holdsMoney -> g.reopened(today)
            status == GoalStatus.Active -> g
            status == GoalStatus.Paid && !g.status.holdsMoney -> g
            status == GoalStatus.Paid && b.goalLedgers[id].orEmpty().none { it.kind == EntryKind.Paid } ->
                return ApiResult.Err(AppError.Validation("Mark a purchase as paid from this goal first."))
            else -> g.copy(status = status)
        }
        put(updated); publish()
        return ok(updated)
    }

    override suspend fun delete(id: String): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        // Its purchases count in budgets again (the server deletes the goal's ledger with it).
        b.txns.value.filter { it.paidFromGoal?.goalId == id }.forEach { setPaidFrom(it.id, null) }
        b.goalList.update { l -> l.filterNot { it.id == id } }
        b.goalLedgers.remove(id)
        publish()
        return ok(Unit)
    }

    override suspend fun addMoney(goalId: String, amount: Money, note: String?): ApiResult<SavingsEntry> {
        entryProblem(find(goalId), amount, takeOut = false)?.let { return ApiResult.Err(it) }
        return add(goalId, EntryKind.OneTime, amount, note)
    }

    override suspend fun takeOut(goalId: String, amount: Money, note: String?): ApiResult<SavingsEntry> {
        entryProblem(find(goalId), amount, takeOut = true)?.let { return ApiResult.Err(it) }
        return add(goalId, EntryKind.Withdrawal, -amount, note)
    }

    private fun add(goalId: String, kind: EntryKind, signed: Money, note: String?): ApiResult<SavingsEntry> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val g = find(goalId) ?: return ApiResult.Err(AppError.NotFound())
        val e = SavingsEntry(b.newId("entry"), goalId, kind, signed, today, note = note?.trim()?.ifEmpty { null }, createdAt = b.data.now)
        b.goalLedgers[goalId] = listOf(e) + b.goalLedgers[goalId].orEmpty()
        put(g.withSaved(signed, today)); publish()
        return ok(e)
    }

    override suspend fun removeEntry(goalId: String, entryId: String): ApiResult<SavingsGoal> {
        val g = find(goalId) ?: return ApiResult.Err(AppError.NotFound())
        val e = b.goalLedgers[goalId]?.firstOrNull { it.id == entryId } ?: return ApiResult.Err(AppError.NotFound())
        removeProblem(g, e)?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.goalLedgers[goalId] = b.goalLedgers[goalId].orEmpty().filterNot { it.id == entryId }
        val updated = g.withSaved(-e.amount, today)
        put(updated)
        e.transactionId?.let { setPaidFrom(it, null) }
        publish()
        return ok(updated)
    }

    override suspend fun restoreEntry(goalId: String, entry: SavingsEntry): ApiResult<SavingsEntry> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val g = find(goalId) ?: return ApiResult.Err(AppError.NotFound())
        if (!g.status.holdsMoney) return ApiResult.Err(AppError.Validation("This goal is complete. Reopen it to change its history."))
        if (entry.transactionId != null && b.txns.value.any { it.id == entry.transactionId && it.paidFromGoal != null }) {
            return ApiResult.Err(AppError.Validation("That purchase is already paid from a goal."))
        }
        b.goalLedgers[goalId] = (b.goalLedgers[goalId].orEmpty() + entry).sortedWith(ledgerOrder)
        put(g.withSaved(entry.amount, today))
        entry.transactionId?.let { setPaidFrom(it, PaidFromGoal(goalId, g.name, entry.id, -entry.amount)) }
        publish()
        return ok(entry)
    }

    override suspend fun payFromGoal(transactionId: String, goalId: String): ApiResult<GoalPayment> {
        val t = b.txns.value.firstOrNull { it.id == transactionId } ?: return ApiResult.Err(AppError.NotFound())
        val g = find(goalId) ?: return ApiResult.Err(AppError.NotFound())
        payProblem(t, g)?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val amount = GoalMath.paidAmount(t.amount, g.saved)
        val e = SavingsEntry(b.newId("entry"), goalId, EntryKind.Paid, -amount, t.date, transactionId, t.merchant, b.data.now)
        b.goalLedgers[goalId] = (b.goalLedgers[goalId].orEmpty() + e).sortedWith(ledgerOrder)
        val goal = g.afterPaying(amount, today)
        put(goal)
        val paid = setPaidFrom(transactionId, PaidFromGoal(goalId, g.name, e.id, amount))!!
        publish()
        return ok(GoalPayment(paid, goal, reachedBefore = g.status == GoalStatus.Reached))
    }

    override suspend fun removePaidFromGoal(transactionId: String): ApiResult<GoalPayment> {
        val t = b.txns.value.firstOrNull { it.id == transactionId } ?: return ApiResult.Err(AppError.NotFound())
        val p = t.paidFromGoal ?: return ApiResult.Err(AppError.NotFound())
        val g = find(p.goalId) ?: return ApiResult.Err(AppError.NotFound())
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.goalLedgers[g.id] = b.goalLedgers[g.id].orEmpty().filterNot { it.id == p.entryId }
        val goal = g.afterUnpaying(p.amount, today)
        put(goal)
        val back = setPaidFrom(transactionId, null)!!
        publish()
        return ok(GoalPayment(back, goal))
    }

    /** The purchase's "Paid from", with November's budget following (left out while paid). */
    private fun setPaidFrom(transactionId: String, paid: PaidFromGoal?): Transaction? {
        val t = b.txns.value.firstOrNull { it.id == transactionId } ?: return null
        if ((t.paidFromGoal == null) != (paid == null)) b.countInBudget(t, if (paid == null) 1 else -1)
        val updated = t.copy(paidFromGoal = paid)
        b.txns.update { l -> l.map { if (it.id == transactionId) updated else it } }
        b.txnsChanged()
        return updated
    }
}
