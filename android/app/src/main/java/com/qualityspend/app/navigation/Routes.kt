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
/** [needsReview] opens the list on the "Needs review" filter (Overview's review card). */
@Serializable data class TransactionsRoute(val needsReview: Boolean = false)
@Serializable data object BudgetsRoute
@Serializable data object AccountsRoute

// ---- Pushed screens ----
/** [fromReview] = opened from the review queue: "Mark reviewed" / categorize auto-advances. */
@Serializable data class TransactionDetailRoute(val id: String, val fromReview: Boolean = false)
@Serializable data class SplitRoute(val transactionId: String)
/** [month] is "YYYY-MM". */
@Serializable data class BudgetEditRoute(val month: String)
@Serializable data object RulesRoute
/** Null [ruleId] = new rule. */
@Serializable data class RuleEditRoute(val ruleId: String? = null)
@Serializable data object ManageCategoriesRoute
/** [assignToTransactionId]: after creating, assign the new category to this transaction ("+ New category" in the picker). */
@Serializable data class NewCategoryRoute(val assignToTransactionId: String? = null)

/** The four bottom tabs, in order. */
enum class TopLevelDestination(val label: String, val icon: ImageVector, val routeClass: KClass<*>, val route: Any) {
    Overview("Overview", QsIcons.Overview, OverviewRoute::class, OverviewRoute),
    Transactions("Transactions", QsIcons.Transactions, TransactionsRoute::class, TransactionsRoute()),
    Budgets("Budgets", QsIcons.Budgets, BudgetsRoute::class, BudgetsRoute),
    Accounts("Accounts", QsIcons.Accounts, AccountsRoute::class, AccountsRoute),
}

/** Full-screen editors with their own Cancel/Save bar hide the tab bar. */
val routesWithoutBottomBar: Set<KClass<*>> = setOf(BudgetEditRoute::class, RuleEditRoute::class, NewCategoryRoute::class)
