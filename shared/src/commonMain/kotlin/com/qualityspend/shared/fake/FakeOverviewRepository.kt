package com.qualityspend.shared.fake

import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.GoalsSummary
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.repo.OverviewRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth

internal class FakeOverviewRepository(private val b: FakeBackend) : OverviewRepository {
    private val flows = HashMap<YearMonth, MutableStateFlow<Loadable<Overview>>>()
    private val yearFlows = HashMap<Int, MutableStateFlow<Loadable<SpendingYear>>>()

    init {
        b.onTxnsChanged {
            flows.forEach { (m, f) -> f.value = Loadable(compute(m)) }
            yearFlows.forEach { (y, f) -> f.value = Loadable(b.spendingYearFor(y)) }
        }
    }

    private fun compute(m: YearMonth): Overview {
        // Like the server: only the month on screen.
        val review = b.overviewTxns().filter { it.needsReview && it.date.yearMonth == m }
        return Overview(
            month = m,
            budget = b.budgetFor(m),
            needsReviewCount = review.size,
            needsReviewElsewhereCount = b.visibleTxns().count { it.needsReview } - b.overviewTxns().count { it.needsReview },
            uncategorizedCount = b.spendingTxns().count { it.date.yearMonth == m && it.isUncategorized },
            reviewPreview = review.take(5),
            connections = b.connections.value,
            goalsSummary = GoalsSummary.of(b.goalList.value.sortedBy { it.position }),
            spendingDays = b.spendingDaysFor(m),
        )
    }

    private fun flowFor(m: YearMonth) = flows.getOrPut(m) { MutableStateFlow(Loadable(compute(m))) }

    override fun overview(month: YearMonth): StateFlow<Loadable<Overview>> = flowFor(month).asStateFlow()
    override suspend fun refresh(month: YearMonth) = ok(compute(month)).also { flowFor(month).value = Loadable(it.value) }

    private fun yearFlow(y: Int) = yearFlows.getOrPut(y) { MutableStateFlow(Loadable(b.spendingYearFor(y))) }
    override fun spendingYear(year: Int): StateFlow<Loadable<SpendingYear>> = yearFlow(year).asStateFlow()
    override suspend fun refreshSpendingYear(year: Int) = ok(b.spendingYearFor(year)).also { yearFlow(year).value = Loadable(it.value) }
}
