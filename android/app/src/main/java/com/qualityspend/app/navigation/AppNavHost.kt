package com.qualityspend.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.qualityspend.app.feature.accounts.AccountsRoute as AccountsScreenRoute
import com.qualityspend.app.feature.budgets.BudgetEditRoute as BudgetEditScreenRoute
import com.qualityspend.app.feature.budgets.BudgetsRoute as BudgetsScreenRoute
import com.qualityspend.app.feature.budgets.BudgetsView
import com.qualityspend.app.feature.budgets.CategoryTransactionsRoute as CategoryTransactionsScreenRoute
import com.qualityspend.app.feature.categories.ManageCategoriesRoute as ManageCategoriesScreenRoute
import com.qualityspend.app.feature.categories.NewCategoryRoute as NewCategoryScreenRoute
import com.qualityspend.app.feature.common.parseMonthArg
import com.qualityspend.app.feature.common.toArg
import com.qualityspend.app.feature.family.FamilyRoute as FamilyScreenRoute
import com.qualityspend.app.feature.devoptions.DevOptionsRoute as DevOptionsScreenRoute
import com.qualityspend.app.feature.detail.TransactionDetailRoute as TransactionDetailScreenRoute
import com.qualityspend.app.feature.overview.OverviewRoute as OverviewScreenRoute
import com.qualityspend.app.feature.retirement.RetirementRoute as RetirementScreenRoute
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.app.feature.retirement.wizard.AddRetirementPersonRoute as AddRetirementPersonScreenRoute
import com.qualityspend.app.feature.rules.RulesRoute as RulesScreenRoute
import com.qualityspend.app.feature.split.SplitRoute as SplitScreenRoute
import com.qualityspend.app.feature.transactions.TransactionsRoute as TransactionsScreenRoute
import com.qualityspend.app.feature.upcoming.UpcomingRoute as UpcomingScreenRoute
import com.qualityspend.app.feature.yearreview.YearInReviewRoute as YearInReviewScreenRoute
import com.qualityspend.shared.model.NotificationRoute
import kotlinx.datetime.YearMonth

/**
 * Every destination in the signed-in app. To add a screen: declare a route in Routes.kt, add a
 * `composable<YourRoute> { YourRoute(...) }` here, and pass navigation as lambdas (screens never
 * see the NavController).
 */
@Composable
fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    /** Opens the shell's Join a family sheet. */
    onJoinFamily: () -> Unit = {},
    /** After joining or leaving a family: the shell resets navigation and reloads its badges. */
    onDataSwapped: () -> Unit = { navController.resetToOverview() },
) {
    NavHost(navController, startDestination = OverviewRoute, modifier = modifier) {
        // ---- Tabs ----
        composable<OverviewRoute> { entry ->
            // Set by Year in review: the month to show on return.
            val openMonth by entry.savedStateHandle.getStateFlow<String?>(OPEN_MONTH_KEY, null).collectAsState()
            OverviewScreenRoute(
                onOpenYear = { year -> navController.navigate(YearInReviewRoute(year)) },
                openMonth = parseMonthArg(openMonth),
                onMonthOpened = { entry.savedStateHandle[OPEN_MONTH_KEY] = null },
                onOpenTransaction = { id -> navController.navigate(TransactionDetailRoute(id, fromReview = true)) },
                onOpenReviewList = { month -> navController.navigateToTab(TransactionsRoute(needsReview = true, month = month.toArg()), restore = false) },
                // "See all budgets": always Budgets on its Spending side, on the month Overview shows.
                onOpenBudgets = { month ->
                    navController.navigateToTab(BudgetsRoute(view = BudgetsView.Spending.name, month = month.toArg()), restore = false)
                },
                // "All goals": Budgets on its Saving side, even if the tab was left on Spending.
                onOpenSaving = { navController.navigateToTab(BudgetsRoute(view = BudgetsView.Saving.name), restore = false) },
                onOpenAccounts = { navController.navigateToTab(AccountsRoute()) },
                onOpenRetirement = { navController.navigate(RetirementRoute) },
                onOpenUpcoming = { navController.navigate(UpcomingRoute()) },
                // A charge in the Upcoming series sheet: its purchase (not the review queue).
                onOpenCharge = { id -> navController.navigate(TransactionDetailRoute(id)) },
                // Before setup: straight to the wizard (Cancel comes back here; Save lands on Retirement).
                onAddRetirementPerson = { navController.navigate(AddRetirementPersonRoute) },
                // A top category: its month, pushed here (back returns to Overview), as from a Budgets row.
                onOpenCategory = { id, month -> navController.navigate(CategoryTransactionsRoute(id, month.toArg(), fromOverview = true)) },
                onJoinFamily = onJoinFamily,
            )
        }
        composable<TransactionsRoute> {
            TransactionsScreenRoute(
                onOpenTransaction = { id, fromReview -> navController.navigate(TransactionDetailRoute(id, fromReview)) },
            )
        }
        composable<BudgetsRoute> {
            BudgetsScreenRoute(
                onEditBudgets = { month -> navController.navigate(BudgetEditRoute(month.toArg())) },
                onReviewUncategorized = { navController.navigateToTab(TransactionsRoute(needsReview = true), restore = false) },
                onManageCategories = { navController.navigate(ManageCategoriesRoute) },
                onOpenCategory = { id, month -> navController.navigate(CategoryTransactionsRoute(id, month.toArg())) },
            )
        }
        composable<AccountsRoute> {
            AccountsScreenRoute(
                onOpenRules = { navController.navigate(RulesRoute) },
                onOpenCategories = { navController.navigate(ManageCategoriesRoute) },
                onOpenFamily = { navController.navigate(FamilyRoute) },
                onOpenDevOptions = { navController.navigate(DeveloperOptionsRoute) },
            )
        }

        // ---- Pushed screens ----
        composable<YearInReviewRoute> {
            YearInReviewScreenRoute(
                onBack = { navController.popBackStack() },
                onOpenMonth = navController::returnToOverview,
            )
        }
        composable<UpcomingRoute> {
            UpcomingScreenRoute(
                onBack = { navController.popBackStack() },
                onOpenTransaction = { id -> navController.navigate(TransactionDetailRoute(id)) },
            )
        }
        composable<CategoryTransactionsRoute> { entry ->
            CategoryTransactionsScreenRoute(
                fromOverview = entry.toRoute<CategoryTransactionsRoute>().fromOverview,
                onBack = { navController.popBackStack() },
                onOpenTransaction = { id -> navController.navigate(TransactionDetailRoute(id)) },
            )
        }
        composable<TransactionDetailRoute> {
            TransactionDetailScreenRoute(
                onBack = { navController.popBackStack() },
                onOpenSplit = { id -> navController.navigate(SplitRoute(id)) },
            )
        }
        composable<FamilyRoute> {
            FamilyScreenRoute(
                onBack = { navController.popBackStack() },
                onJoin = onJoinFamily,
                onLeft = onDataSwapped,
            )
        }
        composable<DeveloperOptionsRoute> { DevOptionsScreenRoute(onBack = { navController.popBackStack() }) }
        composable<SplitRoute> { SplitScreenRoute(onBack = { navController.popBackStack() }) }
        composable<BudgetEditRoute> { BudgetEditScreenRoute(onBack = { navController.popBackStack() }) }
        composable<RulesRoute> { RulesScreenRoute(onBack = { navController.popBackStack() }) }
        composable<RetirementRoute> { entry ->
            // Set by the Add person wizard: what to say once Retirement shows (a failed link, a move with Undo).
            val noticeText by entry.savedStateHandle.getStateFlow<String?>(NOTICE_TEXT_KEY, null).collectAsState()
            val notice = noticeText?.let { text ->
                val undoPerson = entry.savedStateHandle.get<String>(NOTICE_UNDO_PERSON_KEY)
                val undoAccount = entry.savedStateHandle.get<String>(NOTICE_UNDO_ACCOUNT_KEY)
                RetirementLinkOutcome(text, if (undoPerson != null && undoAccount != null) RetirementUndo(undoPerson, undoAccount) else null)
            }
            RetirementScreenRoute(
                onBack = { navController.popBackStack() },
                onAddPerson = { navController.navigate(AddRetirementPersonRoute) },
                notice = notice,
                onNoticeShown = {
                    entry.savedStateHandle.remove<String>(NOTICE_UNDO_PERSON_KEY)
                    entry.savedStateHandle.remove<String>(NOTICE_UNDO_ACCOUNT_KEY)
                    entry.savedStateHandle[NOTICE_TEXT_KEY] = null
                },
            )
        }
        composable<AddRetirementPersonRoute> {
            AddRetirementPersonScreenRoute(
                onClose = { navController.popBackStack() },
                // Back to Retirement, which shows the new person; from Overview's card, Retirement replaces the wizard.
                onSaved = { notice ->
                    if (!navController.popBackStack(RetirementRoute, inclusive = false)) {
                        navController.navigate(RetirementRoute) { popUpTo<AddRetirementPersonRoute> { inclusive = true } }
                    }
                    if (notice != null) {
                        val handle = navController.getBackStackEntry<RetirementRoute>().savedStateHandle
                        handle[NOTICE_UNDO_PERSON_KEY] = notice.undo?.personId
                        handle[NOTICE_UNDO_ACCOUNT_KEY] = notice.undo?.accountId
                        handle[NOTICE_TEXT_KEY] = notice.text
                    }
                },
            )
        }
        composable<ManageCategoriesRoute> { entry ->
            // Set by New category's "Use Groceries": open that category's editor on return.
            val openCategoryId by entry.savedStateHandle.getStateFlow<String?>(OPEN_CATEGORY_KEY, null).collectAsState()
            ManageCategoriesScreenRoute(
                onBack = { navController.popBackStack() },
                onNewCategory = { navController.navigate(NewCategoryRoute()) },
                openCategoryId = openCategoryId,
                onCategoryOpened = { entry.savedStateHandle[OPEN_CATEGORY_KEY] = null },
            )
        }
        composable<NewCategoryRoute> {
            NewCategoryScreenRoute(
                onBack = { navController.popBackStack() },
                onOpenExisting = { id ->
                    navController.previousBackStackEntry?.savedStateHandle?.set(OPEN_CATEGORY_KEY, id)
                    navController.popBackStack()
                },
            )
        }
    }
}

private const val OPEN_CATEGORY_KEY = "openCategoryId"
private const val OPEN_MONTH_KEY = "openMonth"
private const val NOTICE_TEXT_KEY = "retirementNotice"
private const val NOTICE_UNDO_PERSON_KEY = "retirementNoticeUndoPerson"
private const val NOTICE_UNDO_ACCOUNT_KEY = "retirementNoticeUndoAccount"

/** Back to Overview (always under the pushed screen: it's the start destination), now showing [month]. */
private fun NavHostController.returnToOverview(month: YearMonth) {
    getBackStackEntry<OverviewRoute>().savedStateHandle[OPEN_MONTH_KEY] = month.toArg()
    popBackStack<OverviewRoute>(inclusive = false)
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

/**
 * A notification tap (events.md §2): the tab root, then the pushed screen, built once. Every destination is a new back
 * stack entry, even when it's already showing (no `launchSingleTop`), so its ViewModel starts with the route's
 * arguments (Fix connection while on Accounts launches Link; a second Upcoming series opens its sheet).
 */
fun NavHostController.openNotification(route: NotificationRoute) {
    when (route) {
        is NotificationRoute.CategoryMonth -> {
            navigateToTabFresh(BudgetsRoute(view = BudgetsView.Spending.name, month = route.month))
            navigate(CategoryTransactionsRoute(route.categoryId, route.month))
        }
        is NotificationRoute.Budgets -> navigateToTabFresh(BudgetsRoute(view = BudgetsView.Spending.name, month = route.month))
        is NotificationRoute.Accounts -> navigateToTabFresh(AccountsRoute(route.fixConnectionId, route.accountId))
        is NotificationRoute.Upcoming -> {
            // Overview is the start destination: popping to it keeps the one Overview entry; Upcoming is pushed fresh.
            navigateToTab(OverviewRoute, restore = false)
            navigate(UpcomingRoute(route.seriesId))
        }
        is NotificationRoute.Review -> {
            navigateToTabFresh(TransactionsRoute(needsReview = true))
            route.transactionId?.let { navigate(TransactionDetailRoute(it, fromReview = true)) }
        }
    }
}

/** [navigateToTab] with restore = false and a new entry even when that tab is on top (not for the start destination). */
private fun NavHostController.navigateToTabFresh(route: Any) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        restoreState = false
    }
}

/**
 * After joining or leaving a family the whole data set changed (every repository cache was dropped): start over on
 * Overview, which reloads, and forget every tab's saved back stack so no screen shows the old data.
 */
fun NavHostController.resetToOverview() {
    navigate(OverviewRoute) { popUpTo(graph.id) { inclusive = true } }
    clearBackStack<TransactionsRoute>()
    clearBackStack<BudgetsRoute>()
    clearBackStack<AccountsRoute>()
}
