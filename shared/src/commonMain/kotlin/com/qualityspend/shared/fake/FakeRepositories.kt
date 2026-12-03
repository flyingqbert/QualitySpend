package com.qualityspend.shared.fake

import com.qualityspend.shared.repo.TransactionSummary
import com.qualityspend.shared.model.withSavingPaused
import com.qualityspend.shared.model.sameCondition
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.ApplyResult
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Device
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
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.GoalsSummary
import com.qualityspend.shared.model.ReviewQueue
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.RuleSaved
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.DevResetOutcome
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.repo.EntriesPaging
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.problem
import com.qualityspend.shared.repo.entryProblem
import com.qualityspend.shared.repo.payProblem
import com.qualityspend.shared.repo.ledgerOrder
import com.qualityspend.shared.repo.removeProblem
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.repo.TWO_PEOPLE_MAX
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.repo.SessionEvent
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionPager
import com.qualityspend.shared.repo.TransactionsRepository
import com.qualityspend.shared.repo.matches
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import kotlin.time.Instant

class FakeAppClock(private val instant: Instant, private val date: LocalDate) : AppClock {
    override fun now() = instant
    override fun today() = date
}

/**
 * In-memory stand-ins for every repository, seeded with [FakeQualitySpendData]. Edits work (categorize
 * removes the row from the review queue, labels and splits stick), so interactive previews behave.
 * Set [failNext] to make the next write fail, to preview rollback and error UI.
 */
class FakeBackend(val data: FakeQualitySpendData = FakeQualitySpendData()) {
    var failNext: AppError? = null
    private var nextId = 1

    internal val txns = MutableStateFlow(data.transactions)
    internal val cats = MutableStateFlow(data.categories)
    internal val labels = MutableStateFlow(data.labels)
    internal val rules = MutableStateFlow(data.rules)
    internal val connections = MutableStateFlow(data.connections)
    internal val devices = MutableStateFlow(data.devices)
    internal val goalList = MutableStateFlow(data.goals)
    internal val goalLedgers = HashMap(data.goalEntries)
    /** Starts with [FakeQualitySpendData.retirement]; set before first use for the empty or one-person screens. */
    internal val retirementState = MutableStateFlow(Loadable(data.retirement))
    /** One-month budget overrides; a null value is "No budget" that month. */
    internal val overrides = HashMap<Pair<YearMonth, String>, Money?>()
    /** November spending per category (the brief's numbers); other months are empty. */
    internal val spentInMonth = HashMap(data.budget.lines.associate { it.categoryId to it.spent.cents })

    /**
     * The Budgets month computed from the current categories, so edits show up. With no edits, November
     * equals [FakeQualitySpendData.budget] exactly.
     */
    internal fun budgetFor(m: YearMonth): BudgetMonth {
        val nov = m == data.month
        val lines = cats.value.sortedBy { it.position }.mapNotNull { c ->
            val spent = if (nov) spentInMonth[c.id] ?: 0L else 0L
            if (c.archived && spent == 0L) return@mapNotNull null
            val budget = if ((m to c.id) in overrides) overrides[m to c.id] else c.monthlyBudget
            BudgetLine(c.id, c.name, budget, Money.ZERO, Money(spent), budget?.let { Money(it.cents - spent) }, c.rollover)
        }.withColorSlots(rank = data.budget.lines)
        val uncategorized = if (nov) data.budget.uncategorized else Money.ZERO
        return BudgetMonth(
            month = m,
            lines = lines,
            totalBudget = Money(lines.sumOf { it.budget?.cents ?: 0L }),
            totalSpent = Money(lines.sumOf { it.spent.cents } + uncategorized.cents),
            uncategorized = uncategorized,
        )
    }

    private val txnListeners = mutableListOf<() -> Unit>()
    internal fun onTxnsChanged(l: () -> Unit) { txnListeners += l }
    internal fun txnsChanged() = txnListeners.toList().forEach { it() }

    /** Like the server: transactions on hidden accounts are left out of lists and the review queue. */
    /** Like the server's OVERVIEW_TRANSACTIONS: visible, on accounts counted on Overview. */
    internal fun overviewTxns(): List<Transaction> {
        val off = connections.value.flatMap { c -> c.accounts.filter { !it.inOverview }.map { it.id } }.toSet()
        return visibleTxns().filterNot { it.accountId in off }
    }

    /** Like the server's SPENDING_TRANSACTIONS: purchases paid from savings are left out of spending. */
    internal fun spendingTxns(): List<Transaction> = overviewTxns().filter { it.countsInSpending }

    /**
     * Adds [t] to (sign 1) or takes it out of (sign -1) November's per-category spending, split lines included.
     * ("Paid from savings"; the brief's uncategorized total is fixed.)
     */
    internal fun countInBudget(t: Transaction, sign: Int) {
        if (t.date.yearMonth != data.month || t.excluded) return
        val parts = if (t.isSplit) t.splits.map { it.categoryId to it.amount.cents } else listOfNotNull(t.categoryId?.let { it to t.amount.cents })
        parts.forEach { (c, cents) -> spentInMonth[c] = (spentInMonth[c] ?: 0L) + sign * cents }
    }

    internal fun visibleTxns(): List<Transaction> {
        val hidden = connections.value.flatMap { c -> c.accounts.filterNot { it.shown }.map { it.id } }.toSet()
        return txns.value.filterNot { it.accountId in hidden }
    }

    internal fun newId(prefix: String) = "$prefix-new-${nextId++}"

    /** Returns the queued failure (once), or null to go ahead. */
    internal fun takeFailure(): AppError? = failNext.also { failNext = null }

    internal fun updateTxn(id: String, f: (Transaction) -> Transaction): ApiResult<Transaction> {
        takeFailure()?.let { return ApiResult.Err(it) }
        val t = txns.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        val updated = f(t)
        txns.update { l -> l.map { if (it.id == id) updated else it } }
        txnsChanged()
        return ApiResult.Ok(updated)
    }

    val clock: AppClock = FakeAppClock(data.now, data.today)
    val session: SessionRepository = FakeSessionRepository(this)
    val connectionsRepo: ConnectionsRepository = FakeConnectionsRepository(this)
    val transactions: TransactionsRepository = FakeTransactionsRepository(this)
    val categories: CategoriesRepository = FakeCategoriesRepository(this)
    val labelsRepo: LabelsRepository = FakeLabelsRepository(this)
    val rulesRepo: RulesRepository = FakeRulesRepository(this)
    val budgets: BudgetsRepository = FakeBudgetsRepository(this)
    val overview: OverviewRepository = FakeOverviewRepository(this)
    val goals: GoalsRepository = FakeGoalsRepository(this)
    val retirement: RetirementRepository = FakeRetirementRepository(this)

    /** Replaces the retirement plan (empty state, one person, edge cases) for previews and snapshots. */
    fun setRetirement(r: Retirement) { retirementState.value = Loadable(r) }
}

private fun <T> ok(v: T) = ApiResult.Ok(v)

private class FakeSessionRepository(private val b: FakeBackend) : SessionRepository {
    override val me: StateFlow<Loadable<Me>> = MutableStateFlow(Loadable(b.data.me))
    private val deviceSink = MutableStateFlow(Loadable(b.devices.value))
    override val devices: StateFlow<Loadable<List<Device>>> = deviceSink.asStateFlow()
    override val events: SharedFlow<SessionEvent> = MutableSharedFlow()

    private fun publish() { deviceSink.value = Loadable(b.devices.value) }

    override suspend fun refreshMe(): ApiResult<Me> = ok(b.data.me)
    override suspend fun refreshDevices(): ApiResult<List<Device>> = ok(b.devices.value).also { publish() }
    override suspend fun signOutDevice(id: String): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.devices.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override suspend fun signOutOtherDevices(): ApiResult<Int> {
        val n = b.devices.value.count { !it.current }
        b.devices.update { l -> l.filter { it.current } }
        publish()
        return ok(n)
    }
    /** Fake data stays as it is: the app signs out, and fake previews have nothing to delete. */
    override suspend fun deleteAccount(): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        return ok(Unit)
    }
    override fun clear() {}
}

private class FakeConnectionsRepository(private val b: FakeBackend) : ConnectionsRepository {
    private val flow = MutableStateFlow(Loadable(b.connections.value))
    override val connections: StateFlow<Loadable<List<Connection>>> = flow.asStateFlow()
    private fun publish() { flow.value = Loadable(b.connections.value) }

    override suspend fun refresh() = ok(b.connections.value).also { publish() }
    override suspend fun createLinkToken(fixItemId: String?, androidPackageName: String?) = ok("link-sandbox-fake")
    override suspend fun exchange(
        publicToken: String,
        institutionId: String?,
        institutionName: String?,
        accounts: List<com.qualityspend.shared.api.LinkedAccountDto>,
    ): ApiResult<Connection> {
        val c = Connection(b.newId("item"), institutionName, ConnectionStatus.Connected, b.data.now, true, emptyList())
        b.connections.update { it + c }
        publish()
        return ok(c)
    }
    override suspend fun syncNow(itemId: String): ApiResult<SyncResult> {
        val c = b.connections.value.firstOrNull { it.id == itemId } ?: return ApiResult.Err(AppError.NotFound())
        if (c.status == ConnectionStatus.NeedsReauth) return ApiResult.Err(AppError.NeedsReauth(itemId))
        return ok(SyncResult(0, 0, 0))
    }
    override suspend fun syncAll(): ApiResult<SyncResult> = b.takeFailure()?.let { ApiResult.Err(it) } ?: ok(SyncResult(0, 0, 0))
    override suspend fun reauthComplete(itemId: String): ApiResult<Connection> {
        b.connections.update { l -> l.map { if (it.id == itemId) it.copy(status = ConnectionStatus.Connected, lastSyncedAt = b.data.now) else it } }
        publish()
        return ok(b.connections.value.first { it.id == itemId })
    }
    override suspend fun remove(itemId: String): ApiResult<Unit> {
        val gone = b.connections.value.filter { it.id == itemId }.flatMap { c -> c.accounts.map { it.id } }.toSet()
        b.connections.update { l -> l.filterNot { it.id == itemId } }
        // Like the server (ON DELETE SET NULL): goals in those accounts keep their history but lose the account.
        b.goalList.update { l -> l.map { if (it.accountId in gone) it.copy(accountId = null) else it } }
        publish()
        return ok(Unit)
    }
    override suspend fun devResetAndResync(removeRules: Boolean, removeLabels: Boolean): ApiResult<DevResetOutcome> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        // The fake "re-syncs" the same sample rows; only rules and labels actually go.
        if (removeRules) b.rules.value = emptyList()
        if (removeLabels) b.labels.value = emptyList()
        val n = b.visibleTxns().size
        return ok(DevResetOutcome(removed = n, added = n, failedConnections = 0))
    }
    override suspend fun setAccountShown(accountId: String, shown: Boolean) = editAccount(accountId) { it.copy(shown = shown) }
    override suspend fun setAccountInOverview(accountId: String, inOverview: Boolean) = editAccount(accountId) { it.copy(inOverview = inOverview) }
    override suspend fun setCreditLimit(accountId: String, limit: Money?) = editAccount(accountId) { it.copy(manualCreditLimit = limit) }

    private fun editAccount(accountId: String, f: (Account) -> Account): ApiResult<Account> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (b.connections.value.none { c -> c.accounts.any { it.id == accountId } }) return ApiResult.Err(AppError.NotFound())
        b.connections.update { l -> l.map { c -> c.copy(accounts = c.accounts.map { if (it.id == accountId) f(it) else it }) } }
        publish()
        b.txnsChanged()
        return ok(b.connections.value.flatMap { it.accounts }.first { it.id == accountId })
    }
}

private class FakePager(private val b: FakeBackend, override val filter: TransactionFilter) : TransactionPager {
    private val flow = MutableStateFlow(compute())
    override val state: StateFlow<PagedState> = flow.asStateFlow()
    private fun compute() = PagedState(items = (if (filter.overviewOnly) b.overviewTxns() else b.visibleTxns()).filter { t -> filter.matches(t) { id -> b.labels.value.firstOrNull { it.id == id }?.name } }, endReached = true, loaded = true)
    fun publish() { flow.value = compute() }
    override suspend fun refresh() = publish()
    override suspend fun loadMore() {}
}

private class FakeTransactionsRepository(private val b: FakeBackend) : TransactionsRepository {
    private val pagers = mutableListOf<FakePager>()
    private val queue = FakePager(b, TransactionFilter(needsReview = true))
    private val queueFlow = MutableStateFlow(ReviewQueue(queue.state.value.items))
    override val reviewQueue: StateFlow<ReviewQueue> = queueFlow.asStateFlow()
    private var order: List<String> = queue.state.value.items.map { it.id }

    init {
        b.onTxnsChanged { publish() }
    }

    private fun publish() {
        pagers.forEach { it.publish() }
        queue.publish()
        queueFlow.value = ReviewQueue(queue.state.value.items)
    }

    override suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        // Like the server: every match (no paging); excluded rows counted, not added.
        val rows = (if (filter.overviewOnly) b.overviewTxns() else b.visibleTxns())
            .filter { t -> filter.matches(t) { id -> b.labels.value.firstOrNull { it.id == id }?.name } }
        return ok(TransactionSummary(rows.size, Money(rows.filterNot { it.excluded }.sumOf { it.amount.cents }), rows.count { it.excluded }))
    }
    override fun pager(filter: TransactionFilter): TransactionPager = FakePager(b, filter).also { pagers += it }
    override fun observe(id: String): Flow<Transaction?> = b.txns.map { l -> l.firstOrNull { it.id == id } }.distinctUntilChanged()
    override suspend fun get(id: String): ApiResult<Transaction> =
        b.txns.value.firstOrNull { it.id == id }?.let { ok(it) } ?: ApiResult.Err(AppError.NotFound())

    override suspend fun refreshReviewQueue() = publish()
    override fun nextToReview(afterId: String, skip: (Transaction) -> Boolean): Transaction? {
        val visible = queueFlow.value.items.filter { it.id != afterId && !skip(it) }
        if (visible.isEmpty()) return null
        val pos = order.indexOf(afterId)
        return visible.firstOrNull { order.indexOf(it.id) > pos } ?: visible.first()
    }

    private fun edit(id: String, f: (Transaction) -> Transaction) = b.updateTxn(id, f)

    override suspend fun categorize(id: String, categoryId: String?, markReviewed: Boolean) = edit(id) {
        it.copy(categoryId = categoryId, categorySource = CategorySource.Manual, splits = emptyList(), needsReview = if (markReviewed) false else it.needsReview)
    }
    override suspend fun markReviewed(id: String, reviewed: Boolean) = edit(id) { it.copy(needsReview = !reviewed) }
    override suspend fun setLabels(id: String, labelIds: List<String>) = edit(id) { it.copy(labelIds = labelIds) }
    override suspend fun setNote(id: String, note: String) = edit(id) { it.copy(note = note.trim().ifEmpty { null }) }
    override suspend fun setExcluded(id: String, excluded: Boolean) = edit(id) { it.copy(excluded = excluded) }
    override suspend fun setSplits(id: String, splits: List<Split>): ApiResult<Transaction> {
        val t = b.txns.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        val bal = splitBalance(t.amount, splits.map { it.amount })
        if (splits.isNotEmpty() && !bal.fullyAllocated) {
            return ApiResult.Err(AppError.SplitMismatch("Split lines add up to ${bal.allocated.format()} but the transaction is ${t.amount.format()}"))
        }
        return edit(id) { it.copy(splits = splits) }
    }
    override suspend fun restore(previous: Transaction) = edit(previous.id) { previous }
    override suspend fun bulkUpdate(ids: List<String>, categoryId: String?, addLabelIds: List<String>, markReviewed: Boolean): ApiResult<Int> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        ids.forEach { id ->
            b.updateTxn(id) { t ->
                t.copy(
                    categoryId = categoryId ?: t.categoryId,
                    categorySource = if (categoryId != null) CategorySource.Manual else t.categorySource,
                    labelIds = (t.labelIds + addLabelIds).distinct(),
                    needsReview = if (markReviewed) false else t.needsReview,
                )
            }
        }
        publish()
        return ok(ids.size)
    }
}

private class FakeCategoriesRepository(private val b: FakeBackend) : CategoriesRepository {
    private val all = MutableStateFlow(Loadable(b.cats.value))
    private val active = MutableStateFlow(Loadable(b.cats.value.filterNot { it.archived }))
    override val categories: StateFlow<Loadable<List<Category>>> = active.asStateFlow()
    override val allCategories: StateFlow<Loadable<List<Category>>> = all.asStateFlow()

    private fun publish() {
        val sorted = b.cats.value.sortedBy { it.position }
        all.value = Loadable(sorted)
        active.value = Loadable(sorted.filterNot { it.archived })
        b.txnsChanged() // budgets and overview follow category edits
    }

    private fun edit(id: String, f: (Category) -> Category): ApiResult<Category> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val c = b.cats.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        val updated = f(c)
        b.cats.update { l -> l.map { if (it.id == id) updated else it } }
        publish()
        return ok(updated)
    }

    private fun clash(name: String, exceptId: String?): AppError? = when {
        name.isBlank() -> AppError.Validation("Give the category a name.")
        name.trim().equals(Category.UNCATEGORIZED_NAME, true) -> AppError.Validation("\"Uncategorized\" is reserved.")
        b.cats.value.any { it.id != exceptId && it.name.equals(name.trim(), true) } -> AppError.DuplicateName("You already have a category called ${name.trim()}.")
        else -> null
    }

    override suspend fun refresh() = ok(b.cats.value).also { publish() }
    override suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean): ApiResult<Category> {
        clash(name, null)?.let { return ApiResult.Err(it) }
        val c = Category(b.newId("cat"), name.trim(), b.cats.value.size, monthlyBudget, rollover, false)
        b.cats.update { it + c }
        publish()
        return ok(c)
    }
    override suspend fun rename(id: String, name: String): ApiResult<Category> {
        clash(name, id)?.let { return ApiResult.Err(it) }
        return edit(id) { it.copy(name = name.trim()) }
    }
    override suspend fun setBudget(id: String, monthlyBudget: Money?) = edit(id) { it.copy(monthlyBudget = monthlyBudget) }
    override suspend fun setRollover(id: String, rollover: Boolean) = edit(id) { it.copy(rollover = rollover) }
    override suspend fun setArchived(id: String, archived: Boolean) = edit(id) { it.copy(archived = archived) }
    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        b.cats.update { l -> l.map { c -> c.copy(position = ids.indexOf(c.id).takeIf { it >= 0 } ?: c.position) } }
        publish()
        return ok(Unit)
    }
    override suspend fun merge(id: String, intoId: String): ApiResult<Unit> {
        if (id == intoId) return ApiResult.Err(AppError.Validation("Can't merge a category into itself"))
        b.txns.update { l ->
            l.map { t ->
                t.copy(
                    categoryId = if (t.categoryId == id) intoId else t.categoryId,
                    splits = t.splits.map { s -> if (s.categoryId == id) s.copy(categoryId = intoId) else s },
                )
            }
        }
        b.spentInMonth[intoId] = (b.spentInMonth[intoId] ?: 0L) + (b.spentInMonth.remove(id) ?: 0L)
        b.cats.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override fun nameOf(id: String?): String = id?.let { b.cats.value.firstOrNull { c -> c.id == it }?.name } ?: Category.UNCATEGORIZED_NAME
}

private class FakeLabelsRepository(private val b: FakeBackend) : LabelsRepository {
    private val flow = MutableStateFlow(Loadable(b.labels.value))
    override val labels: StateFlow<Loadable<List<Label>>> = flow.asStateFlow()
    private fun publish() { flow.value = Loadable(b.labels.value) }
    override suspend fun refresh() = ok(b.labels.value).also { publish() }
    override suspend fun create(name: String): ApiResult<Label> {
        b.labels.value.firstOrNull { it.name.equals(name.trim(), true) }?.let { return ok(it) }
        val l = Label(b.newId("label"), name.trim())
        b.labels.update { (it + l).sortedBy { x -> x.name.lowercase() } }
        publish()
        return ok(l)
    }
    override suspend fun delete(id: String): ApiResult<Unit> {
        b.labels.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override fun nameOf(id: String): String? = b.labels.value.firstOrNull { it.id == id }?.name
}

private class FakeRulesRepository(private val b: FakeBackend) : RulesRepository {
    private val flow = MutableStateFlow(Loadable(b.rules.value))
    override val rules: StateFlow<Loadable<List<Rule>>> = flow.asStateFlow()
    private fun publish() { flow.value = Loadable(b.rules.value.sortedBy { it.position }) }

    override suspend fun refresh() = ok(b.rules.value).also { publish() }
    override suspend fun create(draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (b.rules.value.sameCondition(draft.field, draft.op, draft.value) != null) return ApiResult.Err(AppError.DuplicateRule())
        val r = Rule(b.newId("rule"), draft.field, draft.op, draft.value, draft.categoryId, draft.labelIds, b.rules.value.size, draft.enabled)
        b.rules.update { it + r }
        publish()
        return ok(RuleSaved(r, if (applyToPast) ApplyResult(0, 0) else null))
    }
    override suspend fun update(id: String, draft: RuleDraft, applyToPast: Boolean): ApiResult<RuleSaved> {
        val old = b.rules.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        if (b.rules.value.sameCondition(draft.field, draft.op, draft.value, exceptId = id) != null) return ApiResult.Err(AppError.DuplicateRule())
        val r = old.copy(field = draft.field, op = draft.op, value = draft.value, categoryId = draft.categoryId, labelIds = draft.labelIds, enabled = draft.enabled)
        b.rules.update { l -> l.map { if (it.id == id) r else it } }
        publish()
        return ok(RuleSaved(r, if (applyToPast) ApplyResult(0, 0) else null))
    }
    override suspend fun setEnabled(id: String, enabled: Boolean): ApiResult<RuleSaved> {
        val old = b.rules.value.firstOrNull { it.id == id } ?: return ApiResult.Err(AppError.NotFound())
        return update(id, old.toDraft().copy(enabled = enabled))
    }
    override suspend fun delete(id: String): ApiResult<Unit> {
        b.rules.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override suspend fun reorder(ids: List<String>): ApiResult<Unit> {
        b.rules.update { l -> l.map { r -> r.copy(position = ids.indexOf(r.id).takeIf { it >= 0 } ?: r.position) } }
        publish()
        return ok(Unit)
    }
    override suspend fun applyToPast(id: String) = ok(ApplyResult(0, 0))
    override suspend fun applyAll(): ApiResult<ApplyResult> = b.takeFailure()?.let { ApiResult.Err(it) } ?: ok(ApplyResult(0, 0))
    override suspend fun alwaysCategorize(merchant: String, categoryId: String): ApiResult<RuleSaved> {
        val existing = b.rules.value.sameCondition(RuleField.Merchant, RuleOp.Is, merchant)
        return if (existing != null) update(existing.id, existing.toDraft().copy(categoryId = categoryId, enabled = true), applyToPast = true)
        else create(RuleDraft(RuleField.Merchant, RuleOp.Is, merchant.trim(), categoryId), applyToPast = true)
    }
}

private class FakeBudgetsRepository(private val b: FakeBackend) : BudgetsRepository {
    private val flows = HashMap<YearMonth, MutableStateFlow<Loadable<BudgetMonth>>>()

    init {
        // Category edits (budget, rollover, rename, archive, merge) show up on the Budgets tab at once.
        b.onTxnsChanged { flows.forEach { (m, f) -> f.value = Loadable(b.budgetFor(m)) } }
    }

    private fun flowFor(m: YearMonth) = flows.getOrPut(m) { MutableStateFlow(Loadable(b.budgetFor(m))) }

    override fun month(month: YearMonth): StateFlow<Loadable<BudgetMonth>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = ok(b.budgetFor(month)).also { flowFor(month).value = Loadable(it.value) }
    override suspend fun setMonthOverride(month: YearMonth, categoryId: String, amount: Money?): ApiResult<BudgetMonth> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.overrides[month to categoryId] = amount
        b.txnsChanged()
        return ok(b.budgetFor(month))
    }
    override suspend fun clearMonthOverride(month: YearMonth, categoryId: String): ApiResult<BudgetMonth> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.overrides.remove(month to categoryId)
        b.txnsChanged()
        return ok(b.budgetFor(month))
    }
}

private class FakeOverviewRepository(private val b: FakeBackend) : OverviewRepository {
    private val flows = HashMap<YearMonth, MutableStateFlow<Loadable<Overview>>>()

    init {
        b.onTxnsChanged { flows.forEach { (m, f) -> f.value = Loadable(compute(m)) } }
    }

    private fun compute(m: YearMonth): Overview {
        // Like the server: only the month on screen.
        val review = b.overviewTxns().filter { it.needsReview && it.date.yearMonth == m }
        return Overview(
            month = m,
            budget = b.budgetFor(m),
            needsReviewCount = review.size,
            uncategorizedCount = b.spendingTxns().count { it.date.yearMonth == m && it.isUncategorized },
            reviewPreview = review.take(5),
            connections = b.connections.value,
            goalsSummary = GoalsSummary.of(b.goalList.value.sortedBy { it.position }),
        )
    }

    private fun flowFor(m: YearMonth) = flows.getOrPut(m) { MutableStateFlow(Loadable(compute(m))) }

    override fun overview(month: YearMonth): StateFlow<Loadable<Overview>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = ok(compute(month)).also { flowFor(month).value = Loadable(it.value) }
}

private class FakeGoalsRepository(private val b: FakeBackend) : GoalsRepository {
    private val flow = MutableStateFlow(Loadable(b.goalList.value))
    override val goals: StateFlow<Loadable<List<SavingsGoal>>> = flow.asStateFlow()
    private val ledgers = HashMap<String, MutableStateFlow<Loadable<List<SavingsEntry>>>>()
    private val today get() = b.data.today

    private fun publish() {
        flow.value = Loadable(b.goalList.value.sortedBy { it.position })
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

private class FakeRetirementRepository(private val b: FakeBackend) : RetirementRepository {
    override val retirement: StateFlow<Loadable<Retirement>> = b.retirementState.asStateFlow()
    private val current: Retirement get() = b.retirementState.value.value ?: Retirement()

    private fun put(f: (Retirement) -> Retirement) = b.retirementState.update { Loadable(f(it.value ?: Retirement())) }
    private fun find(id: String) = current.person(id)
    private fun replace(p: RetirementPerson) = put { r -> r.copy(people = r.people.map { if (it.id == p.id) p else it }) }

    override suspend fun refresh() = ok(current)

    override suspend fun updateSettings(settings: RetirementSettings): ApiResult<RetirementSettings> {
        RetirementMath.problem(settings)?.let { return ApiResult.Err(AppError.Validation(it)) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        put { it.copy(settings = settings) }
        return ok(settings)
    }

    override suspend fun addPerson(draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(b.clock)?.let { return ApiResult.Err(it) }
        if (!current.canAddPerson) return ApiResult.Err(TWO_PEOPLE_MAX)
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val position = (0 until RetirementMath.MAX_PEOPLE).first { pos -> current.people.none { it.position == pos } }
        val p = RetirementPerson(
            b.newId("person"), position, draft.name.trim(), draft.birthMonth, draft.salary, draft.contributionBp, draft.matchBp,
            draft.matchUpToBp, draft.pensionBp, draft.balance, b.data.now, draft.stopWorkMonth, draft.withdrawalAge, draft.retirementYears,
        )
        put { r -> r.copy(people = (r.people + p).sortedBy { it.position }) }
        return ok(p)
    }

    override suspend fun updatePerson(id: String, draft: RetirementPersonDraft): ApiResult<RetirementPerson> {
        draft.problem(b.clock)?.let { return ApiResult.Err(it) }
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val p = find(id)?.edited(draft, b.data.now) ?: return ApiResult.Err(AppError.NotFound())
        replace(p)
        return ok(p)
    }

    override suspend fun setBalance(id: String, balance: Money): ApiResult<RetirementPerson> {
        if (balance.cents !in 0..RetirementMath.MAX_CENTS) return ApiResult.Err(AppError.Validation("Check the balance."))
        b.takeFailure()?.let { return ApiResult.Err(it) }
        val p = find(id)?.copy(balance = balance, balanceUpdatedAt = b.data.now) ?: return ApiResult.Err(AppError.NotFound())
        replace(p)
        return ok(p)
    }

    override suspend fun deletePerson(id: String): ApiResult<Unit> {
        b.takeFailure()?.let { return ApiResult.Err(it) }
        if (find(id) == null) return ApiResult.Err(AppError.NotFound())
        put { r -> r.copy(people = r.people.filterNot { it.id == id }) }
        return ok(Unit)
    }
}
