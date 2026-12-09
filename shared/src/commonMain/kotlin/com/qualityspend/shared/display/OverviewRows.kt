package com.qualityspend.shared.display

import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant

/** Already-formatted text for one budget line (from [BudgetLine.display]); Android's and iOS's budget rows. */
data class BudgetRowModel(
    val categoryName: String,
    /** "$389.40" */
    val spent: String,
    /** "of $350" */
    val ofBudget: String,
    /** "$157.82 left" or "Over by $39.40" */
    val status: String,
    val over: Boolean,
    /** 0..1, capped. */
    val progress: Float,
    /** Uncapped percent, e.g. 111. */
    val percent: Int,
    val rollsOver: Boolean = false,
    /** Set where the row opens that category's transactions (Budgets, Overview). */
    val categoryId: String? = null,
    /** False for a category with no budget: the row shows only the name and amount spent (no bar). */
    val hasBudget: Boolean = true,
    /** Savings goal reached: the status shows with a check, in accent (never color alone). */
    val done: Boolean = false,
    /** Replaces the budget wording a screen reader reads for the row (savings goals). */
    val accessibilityText: String? = null,
    /** Replaces the bar's screen-reader name and state ("Couch goal", "34% saved"). */
    val barLabel: String? = null,
    val barState: String? = null,
    /** A savings goal paused by the person: "Paused" with a pause icon, the bar muted. */
    val paused: Boolean = false,
    /** Shows a square in its chart color before the name (Budgets, under the spending bar). */
    val swatch: Boolean = false,
    /** The category's chart color slot; null with [swatch] is the gray "Other". */
    val swatchSlot: Int? = null,
)

/** Overview's top-category row. */
fun BudgetLine.toOverviewRow(): BudgetRowModel {
    val d = display()
    return BudgetRowModel(
        categoryName = d.name,
        spent = d.spentText,
        ofBudget = d.ofText.orEmpty(),
        status = d.statusText,
        over = d.status == BudgetStatus.Over,
        progress = d.progress,
        percent = d.percent ?: 0,
        rollsOver = d.rollover,
        categoryId = categoryId,
        hasBudget = budget != null,
    )
}

enum class ConnectionState { Connected, NeedsReauth }

/** Overview's month header card ("Spent in November"). */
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

fun BudgetMonth.monthSummary(month: YearMonth, today: LocalDate): MonthSummaryModel {
    val s = summary(today)
    return MonthSummaryModel(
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
        hasBudget = hasBudgets,
    )
}

/** One bank on Overview's account card. */
data class SyncRowModel(
    val id: String,
    /** "BCU Visa Signature ••4417" */
    val title: String,
    val state: ConnectionState,
    /** "synced 2 min ago" (Connected), null for Needs re-auth. */
    val detail: String?,
    /** The bank's logo tile (null: the generic bank icon). */
    val logo: BankLogoModel? = null,
)

/** Every bank, re-auth first ([AccountsDisplay.sortConnections]). */
fun syncRows(connections: List<Connection>, now: Instant): List<SyncRowModel> =
    AccountsDisplay.sortConnections(connections).map { c ->
        val reauth = c.status == ConnectionStatus.NeedsReauth
        SyncRowModel(
            id = c.id,
            title = connectionTitle(c),
            state = if (reauth) ConnectionState.NeedsReauth else ConnectionState.Connected,
            // The status text already says "Connected".
            detail = if (reauth) null else connectionSyncDetail(c, now),
            logo = AccountsDisplay.bankLogo(c),
        )
    }

/** Overview's "Recent transactions" sheet: the last [RECENT_DAYS] days as row groups. */
fun recentDayRows(items: List<Transaction>, categories: List<Category>, labels: List<Label>, today: LocalDate): List<TransactionDayRows> {
    val categoryName = categories.nameLookup()
    val labelNames = labels.associate { it.id to it.name }
    return recentByDay(items, today).map { g -> TransactionDayRows(g.header, g.items.map { it.toRowModel(categoryName, labelNames::get) }) }
}
