package com.qualityspend.app.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.qualityspend.app.feature.accounts.AccountsRoute as AccountsScreenRoute
import com.qualityspend.app.ui.designsystem.components.EmptyState
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.icons.QsIcons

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
            // TODO(mid): OverviewRoute(onOpenReview = { navController.navigateToTab(TransactionsRoute(needsReview = true)) }, ...)
            Placeholder("Overview")
        }
        composable<TransactionsRoute> {
            // TODO(mid): TransactionsScreen; it.toRoute<TransactionsRoute>().needsReview selects the filter.
            Placeholder("Transactions")
        }
        composable<BudgetsRoute> {
            // TODO(mid)
            Placeholder("Budgets")
        }
        composable<AccountsRoute> {
            AccountsScreenRoute(
                onOpenRules = { navController.navigate(RulesRoute) },
                onOpenCategories = { navController.navigate(ManageCategoriesRoute) },
            )
        }

        // ---- Pushed screens (TODO(mid): replace placeholders) ----
        composable<TransactionDetailRoute> { Placeholder("Transaction", onBack = { navController.popBackStack() }) }
        composable<SplitRoute> { Placeholder("Split", onBack = { navController.popBackStack() }) }
        composable<BudgetEditRoute> { entry ->
            Placeholder("Edit budgets · ${entry.toRoute<BudgetEditRoute>().month}", onBack = { navController.popBackStack() })
        }
        composable<RulesRoute> { Placeholder("Rules", onBack = { navController.popBackStack() }) }
        composable<RuleEditRoute> { Placeholder("Rule", onBack = { navController.popBackStack() }) }
        composable<ManageCategoriesRoute> { Placeholder("Categories", onBack = { navController.popBackStack() }) }
        composable<NewCategoryRoute> { Placeholder("New category", onBack = { navController.popBackStack() }) }
    }
}

/**
 * Switch tabs the standard way: one back stack per tab, saved and restored, and re-selecting a
 * tab doesn't stack copies.
 */
fun NavHostController.navigateToTab(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun Placeholder(title: String, onBack: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize()) {
        QsTopBar(title, onBack = onBack)
        EmptyState(
            title = "Not built yet",
            body = "This screen is part of iteration 1.",
            icon = QsIcons.Edit,
            modifier = Modifier.padding(16.dp),
        )
    }
}
