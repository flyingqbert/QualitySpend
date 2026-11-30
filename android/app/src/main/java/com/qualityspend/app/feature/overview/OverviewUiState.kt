package com.qualityspend.app.feature.overview

import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.display.recentByDay
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.feature.common.toRowModel
import androidx.compose.runtime.Immutable
import com.qualityspend.app.core.plaid.LinkTarget
import com.qualityspend.app.core.plaid.PendingPlaidLink
import com.qualityspend.app.core.plaid.PlaidLinkOutcome
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.ui.designsystem.components.BudgetRowModel
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.connectionSyncDetail
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.hasBudgets
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.topCategories
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minusMonth
import kotlin.time.Instant

/** Month header card (m-home "Spent in November"). */
@Immutable
data class MonthSummaryModel(
    /** "November" */
    val monthName: String,
    /** "2 days left", null for past months. */
    val daysLeft: String?,
    /** "$2,219.36" */
    val totalSpent: String,
    /** "total, incl. $34.99 uncategorized" */
    val totalCaption: String,
    /** "$2,184.37" */
    val budgetSpent: String,
    /** "of $2,800 · 78%" */
    val budgetOf: String,
    /** "$615.63 left" / "Over by $12.00" */
    val left: String,
    val over: Boolean,
    val progress: Float,
    val percent: Int,
    /** False when no category has a budget: the card shows only the total spent (no bar or budget line). */
    val hasBudget: Boolean = true,
)

/** One inline needs-review row on Overview. */
@Immutable
data class ReviewRowModel(
    val id: String,
    val merchant: String,
    val amount: String,
    /** "Fri, Nov 27" */
    val date: String,
    /** Bank/rule suggestion (one-tap confirm), or null: open the row to choose. */
    val suggestedName: String?,
    val pending: Boolean,
)

@Immutable
data class SyncRowModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    val state: ConnectionState,
    /** "synced 2 min ago" (Connected), null for Needs re-auth. */
    val detail: String?,
)

/** One day in the "Recent transactions" sheet. */
@Immutable
data class RecentDayModel(val header: String, val rows: List<TransactionRowModel>)

/** The "Recent transactions" sheet (last [com.qualityspend.shared.display.RECENT_DAYS] days); null = closed. */
@Immutable
data class RecentSheetState(
    val days: List<RecentDayModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/** Pure mapper: newest-first transactions → the recent sheet. */
fun recentSheetState(
    page: PagedState,
    today: LocalDate,
    categoryName: (String?) -> String,
    labelName: (String) -> String?,
): RecentSheetState = RecentSheetState(
    days = recentByDay(page.items, today).map { g -> RecentDayModel(g.header, g.items.map { it.toRowModel(categoryName, labelName) }) },
    loading = !page.loaded && page.error == null,
    error = if (!page.loaded) page.error?.readMessage else null,
)

@Immutable
data class OverviewUiState(
    val month: YearMonth? = null,
    /** "Nov 2026" */
    val monthLabel: String = "",
    /** "November 2026" (TalkBack) */
    val monthTitle: String = "",
    /** Viewing the current month: the Spent card offers "Recent transactions". */
    val isCurrentMonth: Boolean = false,
    val recentOpen: Boolean = false,
    val summary: MonthSummaryModel? = null,
    val reviewCount: Int = 0,
    val uncategorizedCount: Int = 0,
    val reviewRows: List<ReviewRowModel> = emptyList(),
    val topCategories: List<BudgetRowModel> = emptyList(),
    val connections: List<SyncRowModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val monthPickerOpen: Boolean = false,
    /** Newest first: (month, "November 2026"). */
    val monthOptions: List<Pair<YearMonth, String>> = emptyList(),
    /** Ids confirmed in this session but not yet gone from the server's preview (hidden at once). */
    val hiddenIds: Set<String> = emptySet(),
    /** Creating a Plaid link token for this target (button shows "Opening Plaid…"). */
    val linkPreparing: LinkTarget? = null,
    val pendingPlaidLink: PendingPlaidLink? = null,
    val message: UiMessage? = null,
) {
    val noConnections: Boolean get() = summary != null && connections.isEmpty()
}

sealed interface OverviewAction {
    data object Sync : OverviewAction
    data object Retry : OverviewAction
    data class Confirm(val id: String) : OverviewAction
    data object OpenMonthPicker : OverviewAction
    data object CloseMonthPicker : OverviewAction
    data class PickMonth(val month: YearMonth) : OverviewAction
    /** Open Plaid Link directly for a first bank (no hop through Accounts). */
    data object LinkBank : OverviewAction
    /** Open Plaid Link in update mode for a connection that needs re-auth. */
    data class FixConnection(val id: String) : OverviewAction
    data object PlaidLaunched : OverviewAction
    data class PlaidFinished(val outcome: PlaidLinkOutcome) : OverviewAction
    data object MessageShown : OverviewAction
    data class Undo(val token: Any) : OverviewAction
    data object OpenRecent : OverviewAction
    data object CloseRecent : OverviewAction
}

/** How many review rows Overview shows inline. */
const val OVERVIEW_REVIEW_ROWS = 3

/** Pure mapper: the `/v1/overview` payload → screen state. */
fun overviewUiState(
    source: Loadable<Overview>,
    month: YearMonth,
    today: LocalDate,
    now: Instant,
    categoryName: (String?) -> String,
    local: OverviewUiState = OverviewUiState(),
): OverviewUiState {
    val o = source.value
    val base = local.copy(
        month = month,
        monthLabel = Formatters.monthShort(month),
        monthTitle = Formatters.monthTitle(month),
        isCurrentMonth = month == YearMonth(today.year, today.month),
        monthOptions = (0 until 12).runningFold(YearMonth(today.year, today.month)) { m, _ -> m.minusMonth() }
            .take(12).map { it to Formatters.monthTitle(it) },
        loading = o == null && source.error == null,
        error = if (o == null) source.error?.readMessage else null,
        staleError = if (o != null) source.error?.readMessage else null,
    )
    o ?: return base
    val s = o.budget.summary(today)
    return base.copy(
        summary = MonthSummaryModel(
            monthName = Formatters.monthName(month.month),
            daysLeft = s.daysLeftText,
            totalSpent = s.totalSpentText,
            totalCaption = s.totalCaption,
            budgetSpent = s.spentText,
            budgetOf = s.ofText,
            left = s.leftText,
            over = s.over,
            progress = s.progress,
            percent = s.percent,
            hasBudget = o.budget.hasBudgets,
        ),
        reviewCount = (o.needsReviewCount - local.hiddenIds.count { id -> o.reviewPreview.any { it.id == id } }).coerceAtLeast(0),
        uncategorizedCount = o.uncategorizedCount,
        reviewRows = o.reviewPreview.filterNot { it.id in local.hiddenIds }.take(OVERVIEW_REVIEW_ROWS).map { it.toReviewRow(categoryName) },
        topCategories = o.budget.topCategories(4).map { line ->
            val d = line.display()
            BudgetRowModel(
                categoryName = d.name,
                spent = d.spentText,
                ofBudget = d.ofText.orEmpty(),
                status = d.statusText,
                over = d.status == BudgetStatus.Over,
                progress = d.progress,
                percent = d.percent ?: 0,
                rollsOver = d.rollover,
                categoryId = line.categoryId,
                hasBudget = line.budget != null,
            )
        },
        connections = o.connections.map { c ->
            SyncRowModel(
                id = c.id,
                title = c.accounts.firstOrNull()?.displayName ?: c.institutionName.orEmpty(),
                state = if (c.status == ConnectionStatus.NeedsReauth) ConnectionState.NeedsReauth else ConnectionState.Connected,
                // Shared text ("synced 2 min ago"); the status chip already says "Connected".
                detail = if (c.status == ConnectionStatus.NeedsReauth) null else connectionSyncDetail(c, now),
            )
        },
    )
}

fun Transaction.toReviewRow(categoryName: (String?) -> String) = ReviewRowModel(
    id = id,
    merchant = merchant,
    amount = amount.format(),
    date = Formatters.weekdayDate(date),
    suggestedName = suggestedCategoryId?.let(categoryName),
    pending = pending,
)
