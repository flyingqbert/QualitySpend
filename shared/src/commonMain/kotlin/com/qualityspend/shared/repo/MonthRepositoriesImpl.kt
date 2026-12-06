package com.qualityspend.shared.repo

import com.qualityspend.shared.api.OVERVIEW_REVIEW_PREVIEW
import com.qualityspend.shared.api.QualitySpendApi
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.core.map
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.toDomain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

/** Keeps one StateFlow per month and refreshes the loaded months in the background after any write. */
internal abstract class MonthCache<T>(
    private val coordinator: CacheCoordinator,
    private val scope: CoroutineScope,
) {
    protected val months = HashMap<YearMonth, MutableStateFlow<Loadable<T>>>()
    private var pending: Job? = null

    init {
        coordinator.onDataChanged {
            // Coalesce bursts (categorize + mark reviewed + labels) into one refresh.
            pending?.cancel()
            pending = scope.launch { months.filterValues { it.value.value != null }.keys.toList().forEach { fetch(it) } }
        }
        coordinator.onClear { months.values.forEach { it.value = Loadable() } }
    }

    protected fun flowFor(m: YearMonth) = months.getOrPut(m) { MutableStateFlow(Loadable()) }

    protected abstract suspend fun load(m: YearMonth): ApiResult<T>

    protected suspend fun fetch(m: YearMonth): ApiResult<T> = flowFor(m).loadFrom(coordinator) { load(m) }
}

internal class BudgetsRepositoryImpl(
    private val api: QualitySpendApi,
    coordinator: CacheCoordinator,
    scope: CoroutineScope,
) : MonthCache<BudgetMonth>(coordinator, scope), BudgetsRepository {

    override fun month(month: YearMonth): StateFlow<Loadable<BudgetMonth>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = fetch(month)
    override suspend fun load(m: YearMonth) = api.budget(m.toString()).map { it.toDomain() }

    override suspend fun setMonthOverride(month: YearMonth, categoryId: String, amount: Money?): ApiResult<BudgetMonth> =
        api.setMonthBudget(month.toString(), categoryId, amount?.cents).map { it.toDomain() }
            .also { r -> if (r is ApiResult.Ok) flowFor(month).loaded(r.value) }

    override suspend fun clearMonthOverride(month: YearMonth, categoryId: String): ApiResult<BudgetMonth> =
        api.clearMonthBudget(month.toString(), categoryId).map { it.toDomain() }
            .also { r -> if (r is ApiResult.Ok) flowFor(month).loaded(r.value) }
}

internal class OverviewRepositoryImpl(
    private val api: QualitySpendApi,
    store: TransactionStore,
    coordinator: CacheCoordinator,
    scope: CoroutineScope,
) : MonthCache<Overview>(coordinator, scope), OverviewRepository {

    init {
        // Optimistic: the review card's count and rows follow edits the moment they happen.
        store.onChange { change -> months.values.forEach { f -> f.update { l -> l.copy(value = l.value?.let { patch(it, change) }) } } }
    }

    override fun overview(month: YearMonth): StateFlow<Loadable<Overview>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = fetch(month)
    override suspend fun load(m: YearMonth) = api.overview(m.toString()).map { it.toDomain() }

    private fun patch(o: Overview, c: TxnChange): Overview {
        // Only a known before → after edit moves the counts; a first sighting is already counted by the server.
        val b = c.before ?: return o
        val a = c.after ?: return o
        // Same scope as the server's counts: this month, and only accounts that count in Overview.
        val overviewAccounts = o.connections.flatMap { it.accounts }.filter { it.shown && it.inOverview }.map { it.id }.toSet()
        fun inScope(t: Transaction) = t.date.yearMonth == o.month && t.accountId in overviewAccounts
        fun needsReviewHere(t: Transaction) = inScope(t) && t.needsReview
        fun uncategorized(t: Transaction) = inScope(t) && t.countsInSpending && t.isUncategorized
        // The caught-up card's other count: any month, on shown accounts with Count in Overview off.
        val elsewhereAccounts = o.connections.flatMap { it.accounts }.filter { it.shown && !it.inOverview }.map { it.id }.toSet()
        fun needsReviewElsewhere(t: Transaction) = t.needsReview && t.accountId in elsewhereAccounts
        fun delta(test: (Transaction) -> Boolean) = (if (test(a)) 1 else 0) - (if (test(b)) 1 else 0)
        val reviewDelta = delta(::needsReviewHere)
        val uncatDelta = delta(::uncategorized)
        var preview = o.reviewPreview.filterNot { it.id == a.id }
        if (needsReviewHere(a)) preview = (preview + a).sortedWith(transactionOrder).take(OVERVIEW_REVIEW_PREVIEW)
        return o.copy(
            needsReviewCount = (o.needsReviewCount + reviewDelta).coerceAtLeast(0),
            needsReviewElsewhereCount = (o.needsReviewElsewhereCount + delta(::needsReviewElsewhere)).coerceAtLeast(0),
            uncategorizedCount = (o.uncategorizedCount + uncatDelta).coerceAtLeast(0),
            reviewPreview = preview,
        )
    }
}

internal class BillsRepositoryImpl(
    private val api: QualitySpendApi,
    private val coordinator: CacheCoordinator,
    scope: CoroutineScope,
) : MonthCache<com.qualityspend.shared.model.BillMonth>(coordinator, scope), BillsRepository {
    override fun month(month: YearMonth): StateFlow<Loadable<com.qualityspend.shared.model.BillMonth>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = fetch(month)
    override suspend fun load(m: YearMonth) = api.bills(m.toString()).map { it.toDomain() }

    override suspend fun history(typeId: String, month: YearMonth) =
        api.billChart(typeId, month.toString()).map { it.toDomain() }

    override suspend fun setLabel(typeId: String, labelId: String?): ApiResult<Unit> =
        api.updateBillType(typeId, com.qualityspend.shared.api.BillTypeUpdate(labelId = labelId, clearLabel = labelId == null))
            .map { }
            // Every loaded month may change (label sums): reload them.
            .also { if (it is ApiResult.Ok) coordinator.dataChanged() }

    override suspend fun setAmount(typeId: String, month: YearMonth, amount: com.qualityspend.shared.model.Money) =
        api.setBillAmount(month.toString(), typeId, amount.cents).map { it.toDomain() }.also { r ->
            if (r is ApiResult.Ok) {
                flowFor(month).loaded(r.value)
                // Later months carry this month's withholding: reload the ones already shown.
                months.keys.filter { it > month }.forEach { m -> if (months[m]?.value?.value != null) fetch(m) }
            }
        }

    override suspend fun removeAmount(typeId: String, month: YearMonth) =
        api.removeBillAmount(month.toString(), typeId).map { it.toDomain() }.also { r -> if (r is ApiResult.Ok) flowFor(month).loaded(r.value) }

    override suspend fun setBalanceBefore(month: YearMonth, balance: com.qualityspend.shared.model.Money?) =
        api.setBillBalance(month.toString(), balance?.cents).map { it.toDomain() }.also { r -> if (r is ApiResult.Ok) flowFor(month).loaded(r.value) }
}

