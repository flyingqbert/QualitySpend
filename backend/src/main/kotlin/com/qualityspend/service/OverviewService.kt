package com.qualityspend.service

import java.time.ZoneId
import com.qualityspend.db.Db
import com.qualityspend.shared.api.OVERVIEW_REVIEW_PREVIEW
import com.qualityspend.shared.api.GoalsSummaryDto
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.model.GoalStatus
import java.time.YearMonth
import java.util.UUID

/**
 * The app's Overview screen in one call: budgets for the month, that month's review queue size and
 * first few rows, connection status, and the Saving card's goals (the ones holding money). Saves a phone five
 * round-trips on every launch.
 */
class OverviewService(
    private val db: Db,
    private val budgets: BudgetService,
    private val transactions: TransactionService,
    private val connections: ConnectionService,
    private val savings: SavingsService,
) {
    suspend fun month(userId: UUID, month: YearMonth, zone: ZoneId): OverviewDto {
        val (counts, elsewhere) = db.tx {
            val review = one(
                "SELECT count(*) FROM $OVERVIEW_TRANSACTIONS t WHERE t.user_id = ? AND t.needs_review AND t.date >= ? AND t.date < ?",
                userId, month.atDay(1), month.plusMonths(1).atDay(1),
            ) { it.getInt(1) }!!
            val uncat = one(
                """SELECT count(*) FROM $SPENDING_TRANSACTIONS t
                   WHERE t.user_id = ? AND $IS_UNCATEGORIZED AND t.date >= ? AND t.date < ?""",
                userId, month.atDay(1), month.plusMonths(1).atDay(1),
            ) { it.getInt(1) }!!
            // Overview's caught-up card: what still waits in Review on visible accounts with Count in Overview off, any month.
            val other = one(
                """SELECT count(*) FROM $VISIBLE_TRANSACTIONS t JOIN accounts oa ON oa.id = t.account_id
                   WHERE t.user_id = ? AND t.needs_review AND NOT oa.in_overview""",
                userId,
            ) { it.getInt(1) }!!
            (review to uncat) to other
        }
        val (needsReview, uncategorized) = counts
        val preview = transactions.list(userId, TransactionFilter(month = month, needsReview = true, overviewOnly = true, limit = OVERVIEW_REVIEW_PREVIEW)).items
        return OverviewDto(
            month = month.toString(),
            budget = budgets.month(userId, month, zone),
            needsReviewCount = needsReview,
            needsReviewElsewhereCount = elsewhere,
            uncategorizedCount = uncategorized,
            reviewPreview = preview,
            connections = connections.list(userId),
            goalsSummary = goalsSummary(savings.list(userId, zone)),
            spendingDays = budgets.spendingDays(userId, month, zone),
        )
    }

    /** The Saving card: the goals that hold money (active or reached), in display order, and their totals. */
    private fun goalsSummary(all: List<SavingsGoalDto>): GoalsSummaryDto {
        val holding = all.filter { GoalStatus.fromWire(it.status).holdsMoney }
        return GoalsSummaryDto(
            goals = holding,
            count = holding.size,
            totalSavedCents = holding.sumOf { it.savedCents },
            totalGoalCents = holding.sumOf { it.goalCents },
        )
    }
}
