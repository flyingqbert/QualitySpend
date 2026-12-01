package com.qualityspend.service

import java.time.ZoneId
import com.qualityspend.db.Db
import com.qualityspend.shared.api.OVERVIEW_REVIEW_PREVIEW
import com.qualityspend.shared.api.OverviewDto
import java.time.YearMonth
import java.util.UUID

/**
 * The app's Overview screen in one call: budgets for the month, that month's review queue size and
 * first few rows, and connection status. (Savings goals come from `/v1/goals`: one source for the apps.) Saves a phone four round-trips on every launch.
 */
class OverviewService(
    private val db: Db,
    private val budgets: BudgetService,
    private val transactions: TransactionService,
    private val connections: ConnectionService,
) {
    suspend fun month(userId: UUID, month: YearMonth, zone: ZoneId): OverviewDto {
        val (needsReview, uncategorized) = db.tx {
            val review = one(
                "SELECT count(*) FROM $OVERVIEW_TRANSACTIONS t WHERE t.user_id = ? AND t.needs_review AND t.date >= ? AND t.date < ?",
                userId, month.atDay(1), month.plusMonths(1).atDay(1),
            ) { it.getInt(1) }!!
            val uncat = one(
                """SELECT count(*) FROM $OVERVIEW_TRANSACTIONS t
                   WHERE t.user_id = ? AND $IS_UNCATEGORIZED AND t.date >= ? AND t.date < ?""",
                userId, month.atDay(1), month.plusMonths(1).atDay(1),
            ) { it.getInt(1) }!!
            review to uncat
        }
        val preview = transactions.list(userId, TransactionFilter(month = month, needsReview = true, overviewOnly = true, limit = OVERVIEW_REVIEW_PREVIEW)).items
        return OverviewDto(
            month = month.toString(),
            budget = budgets.month(userId, month, zone),
            needsReviewCount = needsReview,
            uncategorizedCount = uncategorized,
            reviewPreview = preview,
            connections = connections.list(userId),
        )
    }
}
