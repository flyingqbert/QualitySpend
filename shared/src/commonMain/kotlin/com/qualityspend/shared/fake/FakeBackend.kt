package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.repo.AppClock
import com.qualityspend.shared.repo.BillsRepository
import com.qualityspend.shared.repo.BudgetsRepository
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.CategoriesRepository
import com.qualityspend.shared.repo.ConnectionsRepository
import com.qualityspend.shared.repo.FamilyRepository
import com.qualityspend.shared.repo.GoalsRepository
import com.qualityspend.shared.model.Family
import com.qualityspend.shared.model.FamilyRole
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.repo.LabelsRepository
import com.qualityspend.shared.repo.OverviewRepository
import com.qualityspend.shared.repo.RetirementRepository
import com.qualityspend.shared.repo.RulesRepository
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.repo.SessionRepository
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.repo.TransactionsRepository
import kotlinx.coroutines.flow.MutableStateFlow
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

/** The calls [FakeBackend.hold] can keep in flight. */
enum class FakeCall { Summary, BulkSave, Create }

/**
 * In-memory stand-ins for every repository, seeded with [FakeQualitySpendData]. Edits work (categorize
 * removes the row from the review queue, labels and splits stick), so interactive previews behave.
 * Set [failNext] to make the next write fail, to preview rollback and error UI.
 *
 * Repositories publish with `flow.update { … }`, reading the backend inside: on iOS calls run on several threads, and a
 * refresh that read the list before an edit must not put the old list back after it.
 */
class FakeBackend(val data: FakeQualitySpendData = FakeQualitySpendData()) {
    var failNext: AppError? = null
    /**
     * While set, 529 plan saves wait for it before they "reach the server" (and take [failNext] then), so a test can make
     * a second edit while the first is in flight.
     */
    var planSaveGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    /**
     * While set, account settings saves (alert switch and amount, credit limit) wait for it before they "reach the
     * server" (and take [failNext] then), so a test can queue more saves behind one in flight.
     */
    var settingsSaveGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    /** For Swift tests (Swift can't make a `CompletableDeferred`): sets [settingsSaveGate] to a new, closed gate. */
    fun holdSettingsSaves() {
        settingsSaveGate = kotlinx.coroutines.CompletableDeferred()
    }

    /** Opens [settingsSaveGate]: the saves waiting on it go on to the "server". */
    fun releaseSettingsSaves() {
        settingsSaveGate?.complete(Unit)
    }
    /**
     * Rows a page of a transactions list, like the server's 200; null (the default) = everything on one page. Set it before
     * a list opens.
     */
    var txnPageSize: Int? = null
    private val callGates = MutableStateFlow(emptyMap<FakeCall, kotlinx.coroutines.CompletableDeferred<Unit>>())

    /** For Swift tests: from now on these calls wait for [release] before they "reach the server" (and take [failNext]). */
    fun hold(call: FakeCall) = callGates.update { it + (call to kotlinx.coroutines.CompletableDeferred()) }
    fun release(call: FakeCall) {
        callGates.value[call]?.complete(Unit)
        callGates.update { it - call }
    }
    internal suspend fun arrive(call: FakeCall) { callGates.value[call]?.await() }

    /** The server no longer has this purchase (a pending charge that posted under a new id); every list drops it. */
    fun dropTransaction(id: String) {
        txns.update { l -> l.filterNot { it.id == id } }
        txnsChanged()
    }
    /** Every transactions list reloads on its own, as after a rule run elsewhere: page one, or as deep as it was (`keepDepth`). */
    fun reloadLists() = reloadListeners.toList().forEach { it() }
    private val reloadListeners = mutableListOf<() -> Unit>()
    internal fun onListsReload(l: () -> Unit) { reloadListeners += l }

    /** Every account settings PATCH that reached the "server", in order. */
    val settingsSent = mutableListOf<com.qualityspend.shared.api.AccountUpdate>()
    /**
     * Bills' server: the imported November ([FakeBills.sample]). Replace it before first use: `FakeBillsServer()` is a
     * household's first visit, with suggestions and no cards.
     */
    var billsServer: FakeBillsServer = FakeBills.sample()
    private var nextId = 1

    internal val txns = MutableStateFlow(data.transactions)
    /** The bulk change that can still be undone; closed by the same edits as in the real repositories. */
    internal val bulk = com.qualityspend.shared.repo.BulkUndoTracker()
    internal val cats = MutableStateFlow(data.categories)
    internal val labels = MutableStateFlow(data.labels)
    internal val rules = MutableStateFlow(data.rules)
    internal val connections = MutableStateFlow(data.connections)
    internal val devices = MutableStateFlow(data.devices)
    internal val goalList = MutableStateFlow(data.goals)
    internal val goalLedgers = HashMap(data.goalEntries)
    /** Starts with [FakeQualitySpendData.retirement]; set before first use for the empty or one-person screens. */
    internal val retirementState = MutableStateFlow(Loadable(data.retirement))
    /** Starts with [FakeQualitySpendData.family] (Matt owns it; Kelly joined; one pending invite). */
    internal val familyState = MutableStateFlow(Loadable(data.family))
    /** Upcoming as the fake server plans it: [upcomingBase] with [upcomingHidden] taken out ("Not recurring"). */
    internal var upcomingBase: com.qualityspend.shared.model.UpcomingList? = data.upcoming
    internal var upcomingHidden: Set<String> = emptySet()
    internal val upcomingState = MutableStateFlow(Loadable(data.upcoming))
    /** Who's signed in; its role follows [setFamily]. */
    internal val meState = MutableStateFlow(Loadable(data.me))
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

    /** The Spent card's graph, ending at [budgetFor]'s total ([sampleSpendingDays]); null for the other months. */
    internal fun spendingDaysFor(m: YearMonth): SpendingDays? =
        if (m == data.month) sampleSpendingDays(budgetFor(m).totalSpent.cents, data.today.day) else null

    /**
     * Year in review. The month on screen is [budgetFor]'s total, so it follows edits; the months before it are made up
     * ([SAMPLE_MONTH_TOTALS], from March 2025), since the sample purchases are all in November 2026.
     */
    internal fun spendingYearFor(year: Int): SpendingYear {
        val months = (1..12).map { YearMonth(year, it) }.map { m ->
            SpendingMonth(m, if (m == data.month) budgetFor(m).totalSpent else Money(SAMPLE_MONTH_TOTALS[m] ?: 0L))
        }
        return SpendingYear(year, months, Money(months.sumOf { it.total.cents }), firstYear = SAMPLE_MONTH_TOTALS.keys.minOf { it.year })
    }

    /** [spendingDaysFor] for one category: ends at its line's `spent`. Empty for months and categories with none. */
    internal fun categoryDaysFor(m: YearMonth, categoryId: String): SpendingDays {
        val spent = budgetFor(m).lines.firstOrNull { it.categoryId == categoryId }?.spent?.cents ?: 0L
        return if (spent == 0L) SpendingDays(emptyList(), emptyList()) else sampleSpendingDays(spent, data.today.day, previousCents = spent * 9 / 10)
    }

    /** The rows a list with [f]'s account scope starts from. */
    internal fun txnsFor(f: TransactionFilter): List<Transaction> = if (f.overviewOnly || f.spendingOnly) overviewTxns() else visibleTxns()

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
    val bills: BillsRepository by lazy {
        billsServer.otherLabels = { labels.value }
        billsServer.onLabelMade = { l -> labels.update { (it + l).sortedBy { x -> x.name.lowercase() } } }
        FakeBillsRepository(this, CacheCoordinator())
    }
    val goals: GoalsRepository = FakeGoalsRepository(this)
    val retirement: RetirementRepository = FakeRetirementRepository(this)
    val family: FamilyRepository = FakeFamilyRepository(this)
    val upcoming: com.qualityspend.shared.repo.UpcomingRepository = FakeUpcomingRepository(this)
    val notificationSettings: com.qualityspend.shared.repo.NotificationSettingsRepository = FakeNotificationSettingsRepository(this)
    val dateTicker: com.qualityspend.shared.repo.LocalDateTicker = com.qualityspend.shared.repo.FixedDateTicker(clock)

    /**
     * Replaces Upcoming for previews and snapshots: `Loadable(list)` (e.g. a list whose `today` is a day behind for the
     * stale state, or one with no items), `Loadable(loading = true)`, `Loadable(error = AppError.Offline)`.
     */
    fun setUpcoming(state: Loadable<com.qualityspend.shared.model.UpcomingList>) {
        upcomingBase = state.value
        upcomingHidden = emptySet()
        upcomingState.value = state
    }

    /** Replaces the retirement plan (empty state, one person, edge cases) for previews and snapshots. */
    fun setRetirement(r: Retirement) { retirementState.value = Loadable(r) }

    /**
     * Replaces the family (e.g. [FakeQualitySpendData.memberFamily] for Kelly's view, [FakeQualitySpendData.soloFamily]
     * for an owner alone) and sets `me`'s role and family owner to match.
     */
    fun setFamily(f: Family) {
        familyState.value = Loadable(f)
        meState.value = Loadable(meFor(f))
    }

    /**
     * The guides `me` has seen: an empty list opens Bills' walkthrough and Getting started, null (as here at first)
     * never does.
     */
    fun setSeenGuides(guides: List<String>?) { meState.update { l -> l.copy(value = l.value?.copy(seenGuides = guides)) } }

    /**
     * Every `PUT /v1/me/guides/{guide}` that reached the "server", in order (a replay must add none). [failNext] fails
     * one before it gets there (it stays pending, and isn't listed).
     */
    val guidePuts: MutableList<String> = mutableListOf()

    /** This device's pending guides (design/onboarding/plan.md §1.3): written before each PUT, cleared when it lands. */
    val pendingGuides: com.qualityspend.shared.prefs.MemoryPendingGuidesStore = com.qualityspend.shared.prefs.MemoryPendingGuidesStore()

    internal fun meFor(f: Family): Me {
        val you = f.members.firstOrNull { it.isYou }
        return if (f.role == FamilyRole.Member && you != null) {
            Me(you.id, you.email, you.name, data.me.deviceId, FamilyRole.Member, f.owner.displayName)
        } else {
            data.me.copy(role = FamilyRole.Owner, familyOwnerName = null)
        }
    }
}

internal fun <T> ok(v: T) = ApiResult.Ok(v)
