package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.repo.BudgetsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.YearMonth

internal class FakeBudgetsRepository(private val b: FakeBackend) : BudgetsRepository {
    private val flows = HashMap<YearMonth, MutableStateFlow<Loadable<BudgetMonth>>>()
    private val dayFlows = HashMap<Pair<YearMonth, String>, MutableStateFlow<Loadable<SpendingDays>>>()

    init {
        // Category edits (budget, rollover, rename, archive, merge) show up on the Budgets tab at once.
        b.onTxnsChanged {
            flows.forEach { (m, f) -> f.value = Loadable(b.budgetFor(m)) }
            dayFlows.forEach { (k, f) -> f.value = Loadable(b.categoryDaysFor(k.first, k.second)) }
        }
    }

    private fun flowFor(m: YearMonth) = flows.getOrPut(m) { MutableStateFlow(Loadable(b.budgetFor(m))) }

    override fun month(month: YearMonth): StateFlow<Loadable<BudgetMonth>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = ok(b.budgetFor(month)).also { flowFor(month).value = Loadable(it.value) }
    private fun daysFlow(m: YearMonth, id: String) = dayFlows.getOrPut(m to id) { MutableStateFlow(Loadable(b.categoryDaysFor(m, id))) }
    override fun categoryDays(month: YearMonth, categoryId: String): StateFlow<Loadable<SpendingDays>> = daysFlow(month, categoryId).asStateFlow()
    override suspend fun refreshCategoryDays(month: YearMonth, categoryId: String) =
        ok(b.categoryDaysFor(month, categoryId)).also { daysFlow(month, categoryId).value = Loadable(it.value) }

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
