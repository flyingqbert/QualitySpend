package com.qualityspend.app.navigation

import androidx.compose.ui.graphics.vector.ImageVector
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

/*
 * Type-safe routes (Navigation Compose 2.8+). Arguments are constructor params; read them in a
 * ViewModel with `savedStateHandle.toRoute<TransactionDetailRoute>()`.
 * Sign-in is not a route: it's a gate in AppRoot, so the back stack never contains it.
 */

// ---- Tabs ----
@Serializable data object OverviewRoute
/**
 * [needsReview] opens the list on the "Needs review" filter (Overview's review card).
 * [categoryId] + [month] ("YYYY-MM") open it filtered to one category's month (no caller today: Budgets rows and Overview's
 * top categories open [CategoryTransactionsRoute]).
 */
@Serializable data class TransactionsRoute(val needsReview: Boolean = false, val categoryId: String? = null, val month: String? = null)
/**
 * [view] (a `BudgetsView` name) opens that side instead of the one shown last: Spending for Overview's "See all budgets",
 * with Overview's [month] ("YYYY-MM"), and Saving for its "All goals". Null (a tab tap): the side shown last, this month.
 */
@Serializable data class BudgetsRoute(val view: String? = null, val month: String? = null)
/**
 * [fixConnectionId]: a re-auth notification's Fix connection; Accounts launches that bank's update flow once (read once in
 * the ViewModel), or says it's connected again. Null (a tab tap, the notification's body): just Accounts.
 * [accountId]: a balance alert's account; Accounts scrolls its row into view and moves TalkBack focus to it, once (no
 * sheet, owner or member), or says it's gone.
 */
@Serializable data class AccountsRoute(val fixConnectionId: String? = null, val accountId: String? = null)

// ---- Pushed screens ----
/** [fromReview] = opened from the review queue: "Mark reviewed" auto-advances. */
@Serializable data class TransactionDetailRoute(val id: String, val fromReview: Boolean = false)
@Serializable data class SplitRoute(val transactionId: String)
/** Every month of [year] with what it spent, from Overview's calendar button; a month opens Overview on it. */
@Serializable data class YearInReviewRoute(val year: Int)
/**
 * One category's purchases and graph for [month] ("YYYY-MM"), from its row on Budgets or, with [fromOverview], from
 * Overview's Top categories (pushed on Overview, so back says "Back to Overview").
 */
@Serializable data class CategoryTransactionsRoute(val categoryId: String, val month: String, val fromOverview: Boolean = false)
/** [month] is "YYYY-MM". */
@Serializable data class BudgetEditRoute(val month: String)
@Serializable data object RulesRoute
@Serializable data object ManageCategoriesRoute
/** [assignToTransactionId]: after creating, assign the new category to this transaction ("+ New category" in the picker). */
@Serializable data class NewCategoryRoute(val assignToTransactionId: String? = null)
/** The retirement calculator: chart, person cards and the docked income + return sliders (the dock replaces the tab bar). */
@Serializable data object RetirementRoute
/** Accounts › Developer options (debug builds, or after 7 taps on Accounts' version line): walkthrough replays, debug tools. */
@Serializable data object DeveloperOptionsRoute
/** Accounts › Family: members, invites, leave. */
@Serializable data object FamilyRoute
/**
 * Upcoming expenses (Overview's Upcoming card "See all"): every recurring series by section; the tab bar stays.
 * [seriesId]: an Upcoming notification's series, whose sheet opens once (or a snackbar says it isn't coming up anymore).
 */
@Serializable data class UpcomingRoute(val seriesId: String? = null)
/** Retirement's Add person wizard (5 steps + review); Save returns to Retirement. */
@Serializable data object AddRetirementPersonRoute

/** The four bottom tabs, in order. */
enum class TopLevelDestination(val label: String, val icon: ImageVector, val routeClass: KClass<*>, val route: Any) {
    Overview("Overview", QsIcons.Overview, OverviewRoute::class, OverviewRoute),
    Transactions("Transactions", QsIcons.Transactions, TransactionsRoute::class, TransactionsRoute()),
    Budgets("Budgets", QsIcons.Budgets, BudgetsRoute::class, BudgetsRoute()),
    Accounts("Accounts", QsIcons.Accounts, AccountsRoute::class, AccountsRoute()),
}

/**
 * Full-screen editors with their own Cancel/Save bar (and Retirement, whose dock is its bottom bar, and its Add person
 * wizard) hide the tab bar.
 */
val routesWithoutBottomBar: Set<KClass<*>> = setOf(BudgetEditRoute::class, NewCategoryRoute::class, RetirementRoute::class, AddRetirementPersonRoute::class)
