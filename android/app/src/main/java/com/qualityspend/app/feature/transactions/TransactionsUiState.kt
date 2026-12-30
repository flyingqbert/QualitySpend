package com.qualityspend.app.feature.transactions

import com.qualityspend.app.ui.designsystem.components.PickerOption
import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.categories.CategoryForm
import com.qualityspend.app.feature.categories.CategoryOption
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.shared.display.groupByDay
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.repo.PagedState
import com.qualityspend.shared.repo.TransactionFilter
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.display.withDates
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import com.qualityspend.shared.display.categoryOptions
import com.qualityspend.shared.display.nameLookup
import com.qualityspend.shared.display.toRowModel
import com.qualityspend.shared.display.TxnFilters
import com.qualityspend.shared.display.TxnView
import com.qualityspend.shared.display.MatchingCount
import com.qualityspend.shared.display.SelectionView
import com.qualityspend.shared.display.TransactionSelection
import com.qualityspend.shared.display.view
import com.qualityspend.shared.repo.BulkChange

enum class FilterSheet { Category, Account, Date }

/** What's open over the list while selecting. */
@Immutable
sealed interface BulkSheet {
    data object Category : BulkSheet
    data object Labels : BulkSheet
    data class NewCategory(val form: CategoryForm = CategoryForm(noBudget = true)) : BulkSheet
    data class NewLabel(val text: String = "", val saving: Boolean = false) : BulkSheet
}

typealias DayGroupModel = com.qualityspend.shared.display.TransactionDayRows

/**
 * The total bar. [amount] = purchases minus refunds ("$1,234.56"), null before the first total or after a failure;
 * [count] = expenses (card payments, transfers and income in the list aren't expenses and aren't added).
 */
@Immutable
data class FilterTotal(
    val amount: String? = null,
    val count: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

@Immutable
data class TransactionsUiState(
    val filters: TxnFilters = TxnFilters(),
    /** With a Date filter set: the total of every matching transaction (not just loaded pages); null = no row. */
    val total: FilterTotal? = null,
    /** Text in the search box (filters apply it after a short pause). */
    val searchText: String = "",
    val reviewCount: Int = 0,
    /** Chip text when a category / account filter is set ("Dining out"), else null. */
    val categoryFilterName: String? = null,
    val accountFilterName: String? = null,
    /** Chip text when a date filter is set ("November 2026", "2026", "Nov 3 – Nov 18, 2026"), else null. */
    val dateFilterName: String? = null,
    /** Date sheet: year chips and month rows, newest first. */
    val yearOptions: List<Int> = emptyList(),
    val monthOptions: List<YearMonth> = emptyList(),
    /** Where the custom-range picker opens (this month when no range is set). */
    val today: LocalDate? = null,
    val groups: List<DayGroupModel> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = true,
    val error: String? = null,
    val staleError: String? = null,
    val syncing: Boolean = false,
    val sheet: FilterSheet? = null,
    val categoryOptions: List<CategoryOption> = emptyList(),
    /** (account id or null for "Any", name, selected) */
    val accountOptions: List<PickerOption<String?>> = emptyList(),
    val message: UiMessage? = null,
    /** Selecting several (design/multi-select/plan.md); null = not. The screen draws [selecting]. */
    val selection: TransactionSelection? = null,
    /** How many the server says match, for "Select all 214 matching". */
    val matching: MatchingCount? = null,
    val selecting: SelectionView? = null,
    val bulkSheet: BulkSheet? = null,
    /** Set category's list: active categories in display order, none checked. */
    val bulkCategories: List<CategoryOption> = emptyList(),
) {
    val isEmpty: Boolean get() = !loading && error == null && groups.isEmpty()
    /** Select shows only over rows. */
    val canSelect: Boolean get() = !loading && error == null && groups.isNotEmpty()
}

sealed interface TransactionsAction {
    data class Search(val text: String) : TransactionsAction
    data class SetView(val view: TxnView) : TransactionsAction
    data object TogglePending : TransactionsAction
    data class OpenSheet(val sheet: FilterSheet) : TransactionsAction
    data object CloseSheet : TransactionsAction
    data class PickCategory(val categoryId: String?) : TransactionsAction
    data class PickAccount(val accountId: String?) : TransactionsAction
    data object ClearFilters : TransactionsAction
    /** Sets the date filter (null = any time) and closes the sheet. */
    data class PickDates(val dates: DateFilter?) : TransactionsAction
    data class MarkReviewed(val id: String) : TransactionsAction
    data object LoadMore : TransactionsAction
    data object Sync : TransactionsAction
    data object Retry : TransactionsAction
    data object MessageShown : TransactionsAction
    data class Undo(val token: Any) : TransactionsAction

    // ---- Selecting several ----
    /** Select (no [id]), or a long press on a row, which ticks it. */
    data class StartSelecting(val id: String? = null) : TransactionsAction
    data class ToggleRow(val id: String) : TransactionsAction
    /** The select-all button, whatever it offers now (all shown, all matching, clear). */
    data object SelectAll : TransactionsAction
    data object CancelSelecting : TransactionsAction
    data class OpenBulkSheet(val sheet: BulkSheet) : TransactionsAction
    data object CloseBulkSheet : TransactionsAction
    /** A tap on a category or label: applies at once and ends selecting. */
    data class ApplyBulk(val change: BulkChange) : TransactionsAction
    data class EditNewCategory(val form: CategoryForm) : TransactionsAction
    /** Creates it, then files the selected ones under it. */
    data object SaveNewCategory : TransactionsAction
    data class NewLabelText(val text: String) : TransactionsAction
    /** Creates it, then adds it to the selected ones. */
    data object SaveNewLabel : TransactionsAction
}

data class UndoMarkReviewed(val id: String)

/** Pure mapper. [listFilters]: the filters [paged] is the list of (ticks belong to a list's own filters). */
fun transactionsUiState(
    paged: PagedState,
    categories: List<Category>,
    labels: List<Label>,
    accounts: List<Account>,
    reviewCount: Int,
    today: LocalDate,
    local: TransactionsUiState = TransactionsUiState(),
    listFilters: TxnFilters = local.filters,
): TransactionsUiState {
    val f = local.filters
    val names = categories.nameLookup()
    val labelNames = labels.associate { it.id to it.name }
    val anyCategory = CategoryOption(null, "", selected = f.categoryId == null)
    return local.copy(
        selecting = local.selection?.view(listFilters, paged, local.matching, labels),
        bulkCategories = if (local.selection == null) emptyList() else categoryOptions(categories, selectedId = null),
        reviewCount = reviewCount,
        categoryFilterName = f.categoryId?.let { names(it.takeUnless { id -> id == Category.UNCATEGORIZED_ID }) },
        accountFilterName = f.accountId?.let { id -> accounts.firstOrNull { it.id == id }?.displayName },
        dateFilterName = f.dates?.label,
        yearOptions = DateFilter.recentYears(today),
        monthOptions = DateFilter.recentMonths(today),
        today = today,
        groups = groupByDay(paged.items, today).map { g ->
            DayGroupModel(g.header, g.items.map { it.toRowModel(names, labelNames::get) })
        },
        loading = !paged.loaded && paged.error == null,
        loadingMore = paged.loadingMore,
        endReached = paged.endReached,
        error = if (!paged.loaded && paged.items.isEmpty()) paged.error?.readMessage else null,
        staleError = if (paged.loaded || paged.items.isNotEmpty()) paged.error?.readMessage else null,
        // "Any category" first (its name is filled in by the screen), then categories, then Uncategorized.
        categoryOptions = listOf(anyCategory) + categoryOptions(categories, selectedId = f.categoryId)
            .map { it.copy(selected = it.id == f.categoryId) } +
            CategoryOption(Category.UNCATEGORIZED_ID, Category.UNCATEGORIZED_NAME, selected = f.categoryId == Category.UNCATEGORIZED_ID),
        accountOptions = listOf(PickerOption(null, "", selected = f.accountId == null)) +
            // Hidden accounts ("Show in QualitySpend" off) have no transactions to filter to.
            accounts.filter { it.shown }.map { PickerOption<String?>(it.id, it.displayName, selected = it.id == f.accountId) },
    )
}
