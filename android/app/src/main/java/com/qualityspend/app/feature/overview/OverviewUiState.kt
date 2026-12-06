package com.qualityspend.app.feature.overview

import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.display.recentByDay
import com.qualityspend.shared.display.totalText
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
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.Transaction
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.shared.display.RetirementOverview
import com.qualityspend.app.feature.goals.GoalRow
import com.qualityspend.app.feature.goals.rowModel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.display.connectionTitle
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

/** The Retirement card, just above the account card. */
@Immutable
sealed interface RetirementCardModel {
    /** Nobody added yet: "Retirement", one line, "Add a person" (opens the wizard). */
    data object SetUp : RetirementCardModel

    /**
     * "Retirement savings today", the combined balance, "$12,751/mo after tax starting in 2041"; tap opens Retirement.
     * Hide balances: one peek group (its Eye trails the balance line); masked, it was mapped with the mask only.
     */
    data class Summary(val overview: Hideable<RetirementOverview>) : RetirementCardModel
}

/** Pure mapper: the plan → the card; null (no card) until it has loaded, so a failed load never shows a broken card. */
fun retirementCard(r: Retirement?, today: LocalDate, hideBalances: Boolean? = false, peeking: Boolean = false): RetirementCardModel? {
    r ?: return null
    if (r.people.isEmpty()) return RetirementCardModel.SetUp
    val card = Hideable.of(hideBalances, peeking) { RetirementDisplay.overview(r, today, it) }
    return RetirementCardModel.Summary(Hideable(card.value!!, card.hidden, card.peekable))
}

/** Hide balances peek groups on Overview: just the Retirement card. */
enum class OverviewPeek { Retirement }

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
    /** Needs review on accounts not counted in Overview (any month): the caught-up card says so and opens Review. */
    val reviewElsewhereCount: Int = 0,
    val uncategorizedCount: Int = 0,
    val reviewRows: List<ReviewRowModel> = emptyList(),
    val topCategories: List<BudgetRowModel> = emptyList(),
    /** Savings goals that hold money (the Saving card, current month only); empty hides the card. */
    val goals: List<GoalRow> = emptyList(),
    /** The Saving card's total line ("$1,240 saved of $8,000"), from the server's totals (shared recomputes after edits). */
    val savingTotal: String? = null,
    /** The amounts in [savingTotal], for its count-up. */
    val savingSaved: Money = Money.ZERO,
    val savingGoal: Money = Money.ZERO,
    /** Not tied to the month on screen ("today"); null hides the card (still loading, or the load failed). */
    val retirement: RetirementCardModel? = null,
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
    /** Family capabilities (`FamilyCapabilities.of(me)`; all off while `me` loads): Link your bank, Fix. */
    val canManageBanks: Boolean = true,
    /** "Have an invite code?" under Link your bank (a new spouse finds Join a family here). */
    val canJoinFamily: Boolean = false,
    /** A member of someone's family: owner-only parts say who does them. */
    val isMember: Boolean = false,
    /** The family owner's name for a member ("Matt"); null when unknown. */
    val familyOwnerName: String? = null,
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
    /** The Retirement card's Eye: peek for [millis] (accessibility-scaled), or mask it again. */
    data class TogglePeek(val group: OverviewPeek, val millis: Long) : OverviewAction
    /** The screen stopped (background, rotation, navigated on): mask everything. */
    data object MaskAll : OverviewAction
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
    /** Live savings goals from the goals repository (null until something loads it): they win over `/v1/overview`'s. */
    goals: List<SavingsGoal>? = null,
    /** The retirement plan, from the retirement repository (null until loaded). */
    retirement: Retirement? = null,
    /** Hide balances: null = not read yet (the Retirement card is masked). */
    hideBalances: Boolean? = false,
    peeking: OverviewPeek? = null,
): OverviewUiState {
    val o = source.value
    val base = local.copy(
        month = month,
        monthLabel = Formatters.monthShort(month),
        monthTitle = Formatters.monthTitle(month),
        isCurrentMonth = month == today.yearMonth,
        monthOptions = DateFilter.recentMonths(today, count = 12).map { it to Formatters.monthTitle(it) },
        loading = o == null && source.error == null,
        error = if (o == null) source.error?.readMessage else null,
        staleError = if (o != null) source.error?.readMessage else null,
    )
    o ?: return base
    val s = o.budget.summary(today)
    val saving = o.savingSummary(goals)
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
        reviewElsewhereCount = o.needsReviewElsewhereCount,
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
        // Goals aren't tied to a month: the card is about now, so only on the current month.
        goals = if (month != today.yearMonth) emptyList() else saving.goals.let { list ->
            val accounts = o.connections.flatMap { it.accounts }
            list.map { g -> GoalRow(g.id, g.rowModel(today, accounts)) }
        },
        savingTotal = if (month != today.yearMonth) null else saving.totalText(),
        savingSaved = saving.totalSaved,
        savingGoal = saving.totalGoal,
        retirement = retirementCard(retirement, today, hideBalances, peeking == OverviewPeek.Retirement),
        connections = o.connections.map { c ->
            SyncRowModel(
                id = c.id,
                title = connectionTitle(c),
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
