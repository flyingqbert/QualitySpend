package com.qualityspend.app.navigation

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.di.appModule
import com.qualityspend.app.di.viewModelsModule
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.fakeSharedModule
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The real nav graph on the sample data: Overview's calendar → Year in review → a month → Overview on that month, and a
 * top category → its month → back to Overview.
 */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class YearInReviewNavigationTest {
    private val compose = createComposeRule()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            startKoin {
                androidContext(app)
                modules(appModule, viewModelsModule, fakeSharedModule(FakeBackend()))
            }
        }
        override fun after() = stopKoin()
    }).around(compose)

    private fun described(text: String) = compose.onNodeWithContentDescription(text, substring = true)

    @Test fun `a month card returns to Overview on that month, and back changes nothing`() {
        lateinit var nav: NavHostController
        compose.setContent {
            QualitySpendTheme {
                nav = rememberNavController()
                AppNavHost(nav)
            }
        }
        described("Month: November 2026").assertExists()
        described("Year in review").performClick()
        compose.onNode(hasContentDescription("December 2026, not started yet")).assertHasNoClickAction()
        described("Back to Overview").performClick()
        described("Month: November 2026").assertExists()

        described("Year in review").performClick()
        described("Previous year, 2025").performClick()
        described("July 2025, ").performScrollTo().assertHasClickAction().performClick()
        described("Month: July 2025").assertExists()
        compose.runOnIdle { assertNull(nav.previousBackStackEntry) }

        // The calendar now opens that year, and the month isn't applied again after another choice.
        described("Year in review").performClick()
        described("August 2025, ").assertExists()
        described("Next year, 2026").performClick()
        described("November 2026, ").performScrollTo().performClick()
        described("Month: November 2026").assertExists()
    }

    @Test fun `a top category opens its month on Overview, and back returns there`() {
        lateinit var nav: NavHostController
        compose.setContent {
            QualitySpendTheme {
                nav = rememberNavController()
                AppNavHost(nav)
            }
        }
        described("Groceries, ").performScrollTo().performClick()
        described("Back to Overview").assertExists()
        compose.runOnIdle {
            val route = nav.currentBackStackEntry!!.toRoute<CategoryTransactionsRoute>()
            assertEquals(CategoryTransactionsRoute(route.categoryId, "2026-11", fromOverview = true), route)
            assertTrue(nav.previousBackStackEntry!!.destination.hasRoute(OverviewRoute::class))
        }
        described("Back to Overview").performClick()
        described("Month: November 2026").assertExists()
        compose.runOnIdle { assertNull(nav.previousBackStackEntry) }
    }
}
