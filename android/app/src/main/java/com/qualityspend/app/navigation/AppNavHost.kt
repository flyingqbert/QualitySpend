package com.qualityspend.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.qualityspend.app.feature.accounts.AccountsRoute as AccountsScreenRoute
import com.qualityspend.app.feature.budgets.BudgetEditRoute as BudgetEditScreenRoute
import com.qualityspend.app.feature.budgets.BudgetsRoute as BudgetsScreenRoute
import com.qualityspend.app.feature.categories.ManageCategoriesRoute as ManageCategoriesScreenRoute
import com.qualityspend.app.feature.categories.NewCategoryRoute as NewCategoryScreenRoute
import com.qualityspend.app.feature.common.toArg
import com.qualityspend.app.feature.detail.TransactionDetailRoute as TransactionDetailScreenRoute
import com.qualityspend.app.feature.overview.OverviewRoute as OverviewScreenRoute
import com.qualityspend.app.feature.rules.RulesRoute as RulesScreenRoute
import com.qualityspend.app.feature.split.SplitRoute as SplitScreenRoute
import com.qualityspend.app.feature.transactions.TransactionsRoute as TransactionsScreenRoute

/**
 * Every destination in the signed-in app. To add a screen: declare a route in Routes.kt, add a
 * `composable<YourRoute> { YourRoute(...) }` here, and pass navigation as lambdas (screens never
 * see the NavController).
 */
@Composable
fun AppNavHost(navController: NavHostController, modifier: Modifier = Modifier) {
    NavHost(navController, startDestination = OverviewRoute, modifier = modifier) {
        // ---- Tabs ----
        composable<OverviewRoute> {
            OverviewScreenRoute(
                onOpenTransaction = { id -> navController.navigate(TransactionDetailRoute(id, fromReview = true)) },
                onOpenReviewList = { navController.navigateToTab(TransactionsRoute(needsReview = true), restore = false) },
                onOpenBudgets = { navController.navigateToTab(BudgetsRoute) },
                onOpenAccounts = { navController.navigateToTab(AccountsRoute) },
            )
        }
        composable<TransactionsRoute> { entry ->
            TransactionsScreenRoute(
                needsReview = entry.toRoute<TransactionsRoute>().needsReview,
                onOpenTransaction = { id, fromReview -> navController.navigate(TransactionDetailRoute(id, fromReview)) },
            )
        }
        composable<BudgetsRoute> {
            BudgetsScreenRoute(
                onEditBudgets = { month -> navController.navigate(BudgetEditRoute(month.toArg())) },
                onReviewUncategorized = { navController.navigateToTab(TransactionsRoute(needsReview = true), restore = false) },
                onManageCategories = { navController.navigate(ManageCategoriesRoute) },
            )
        }
        composable<AccountsRoute> {
            AccountsScreenRoute(
                onOpenRules = { navController.navigate(RulesRoute) },
                onOpenCategories = { navController.navigate(ManageCategoriesRoute) },
            )
        }

        // ---- Pushed screens ----
        composable<TransactionDetailRoute> {
            TransactionDetailScreenRoute(
                onBack = { navController.popBackStack() },
                onOpenSplit = { id -> navController.navigate(SplitRoute(id)) },
            )
        }
        composable<SplitRoute> { SplitScreenRoute(onBack = { navController.popBackStack() }) }
        composable<BudgetEditRoute> { BudgetEditScreenRoute(onBack = { navController.popBackStack() }) }
        composable<RulesRoute> { RulesScreenRoute(onBack = { navController.popBackStack() }) }
        composable<ManageCategoriesRoute> {
            ManageCategoriesScreenRoute(
                onBack = { navController.popBackStack() },
                onNewCategory = { navController.navigate(NewCategoryRoute()) },
            )
        }
        composable<NewCategoryRoute> { NewCategoryScreenRoute(onBack = { navController.popBackStack() }) }
    }
}

/**
 * Switch tabs the standard way: one back stack per tab, saved and restored, and re-selecting a
 * tab doesn't stack copies.
 *
 * Pass [restore] = false when the route carries arguments that must win over the tab's saved
 * state (e.g. `TransactionsRoute(needsReview = true)` from Overview's review card): restoring would
 * bring back the saved entry with its old arguments. The tab then starts fresh with the new ones.
 */
fun NavHostController.navigateToTab(route: Any, restore: Boolean = true) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = restore
    }
}
