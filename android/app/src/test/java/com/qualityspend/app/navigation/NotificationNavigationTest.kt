package com.qualityspend.app.navigation

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.di.appModule
import com.qualityspend.app.di.viewModelsModule
import com.qualityspend.app.feature.budgets.BudgetsView
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeUpcoming
import com.qualityspend.shared.fake.fakeSharedModule
import com.qualityspend.shared.model.NotificationRoute
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import com.qualityspend.app.core.auth.DeleteAccount
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.shared.core.ApiResult
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.reflect.KClass
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A notification tap builds the back stack once: the tab root, then the pushed screen (events.md §2, §9). */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class NotificationNavigationTest {
    private val compose = createComposeRule()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            startKoin {
                androidContext(app)
                // Accounts' sign-out plumbing reaches the real API client, which the fake module doesn't have.
                modules(appModule, viewModelsModule, fakeSharedModule(FakeBackend()), module {
                    single<SignOutThisDevice> { SignOutThisDevice {} }
                    single<DeleteAccount> { DeleteAccount { ApiResult.Ok(Unit) } }
                })
            }
        }
        override fun after() = stopKoin()
    }).around(compose)

    private lateinit var nav: NavHostController

    private fun start() {
        compose.setContent {
            QualitySpendTheme {
                nav = rememberNavController()
                AppNavHost(nav)
            }
        }
        compose.waitForIdle()
    }

    private fun open(route: NotificationRoute) {
        compose.runOnIdle { nav.openNotification(route) }
        compose.waitForIdle()
    }

    /** The back stack's route classes, bottom first. */
    private fun stack(): List<KClass<*>> = compose.runOnIdle {
        nav.currentBackStack.value.mapNotNull { e ->
            listOf(OverviewRoute::class, TransactionsRoute::class, BudgetsRoute::class, AccountsRoute::class, CategoryTransactionsRoute::class,
                UpcomingRoute::class, TransactionDetailRoute::class).firstOrNull { e.destination.hasRoute(it) }
        }
    }

    @Test fun `over budget opens the category's month over Budgets Spending`() {
        start()
        open(NotificationRoute.CategoryMonth("cat-groceries", "2026-11"))
        assertEquals(listOf(OverviewRoute::class, BudgetsRoute::class, CategoryTransactionsRoute::class), stack())
        compose.runOnIdle {
            assertEquals(CategoryTransactionsRoute("cat-groceries", "2026-11"), nav.currentBackStackEntry!!.toRoute<CategoryTransactionsRoute>())
            assertEquals(BudgetsRoute(BudgetsView.Spending.name, "2026-11"), nav.previousBackStackEntry!!.toRoute<BudgetsRoute>())
        }
    }

    @Test fun `fix connection while already on Accounts makes a new entry, so the ViewModel reads the item`() {
        start()
        open(NotificationRoute.Accounts())
        val before = compose.runOnIdle { nav.currentBackStackEntry!!.id }
        open(NotificationRoute.Accounts(FakeQualitySpendData.ITEM_SAMPLE))
        assertEquals(listOf(OverviewRoute::class, AccountsRoute::class), stack())
        compose.runOnIdle {
            val entry = nav.currentBackStackEntry!!
            assertNotEquals(before, entry.id)
            assertEquals(AccountsRoute(FakeQualitySpendData.ITEM_SAMPLE), entry.toRoute<AccountsRoute>())
        }
    }

    @Test fun `a second Upcoming series while on Upcoming makes a new entry too`() {
        start()
        open(NotificationRoute.Upcoming(FakeUpcoming.XCEL))
        val before = compose.runOnIdle { nav.currentBackStackEntry!!.id }
        open(NotificationRoute.Upcoming(FakeUpcoming.NETFLIX))
        assertEquals(listOf(OverviewRoute::class, UpcomingRoute::class), stack())
        compose.runOnIdle {
            assertNotEquals(before, nav.currentBackStackEntry!!.id)
            assertEquals(UpcomingRoute(FakeUpcoming.NETFLIX), nav.currentBackStackEntry!!.toRoute<UpcomingRoute>())
        }
    }

    @Test fun `upcoming opens the series over Overview, from another tab`() {
        start()
        open(NotificationRoute.Budgets("2026-11"))
        open(NotificationRoute.Upcoming(FakeUpcoming.XCEL))
        assertEquals(listOf(OverviewRoute::class, UpcomingRoute::class), stack())
        compose.runOnIdle { assertEquals(UpcomingRoute(FakeUpcoming.XCEL), nav.currentBackStackEntry!!.toRoute<UpcomingRoute>()) }
    }

    @Test fun `the review digest opens the purchase in review mode over Needs review`() {
        start()
        open(NotificationRoute.Review("t1"))
        assertEquals(listOf(OverviewRoute::class, TransactionsRoute::class, TransactionDetailRoute::class), stack())
        compose.runOnIdle {
            assertEquals(TransactionDetailRoute("t1", fromReview = true), nav.currentBackStackEntry!!.toRoute<TransactionDetailRoute>())
            assertEquals(TransactionsRoute(needsReview = true), nav.previousBackStackEntry!!.toRoute<TransactionsRoute>())
        }
    }
}
