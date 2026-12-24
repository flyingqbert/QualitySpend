package com.qualityspend.app.feature.welcome

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.R
import com.qualityspend.app.RobolectricTest
import com.qualityspend.shared.display.DevOptionsText
import com.qualityspend.shared.display.WelcomeText
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Getting started's and Developer options' strings in resources say exactly what shared (iOS, web) says. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class WelcomeStringsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private fun s(id: Int) = context.getString(id)

    @Test fun welcomeMatchesShared() {
        assertEquals(WelcomeText.TITLE, s(R.string.welcome_title))
        assertEquals(WelcomeText.CLOSE_SPOKEN, s(R.string.welcome_close_spoken))
        assertEquals(WelcomeText.NOTIFICATIONS_ON, s(R.string.welcome_notifications_on))
        assertEquals(WelcomeText.NOTIFICATIONS_OFF, s(R.string.welcome_notifications_off))
        assertEquals(WelcomeText.ACCOUNTS_ROW, s(R.string.accounts_getting_started))
        // The walkthrough sheet's own buttons.
        assertEquals(WelcomeText.BACK, s(R.string.common_back))
        assertEquals(WelcomeText.NEXT, s(R.string.guide_next))
        assertEquals(WelcomeText.GOT_IT, s(R.string.guide_got_it))
    }

    @Test fun devOptionsMatchShared() {
        assertEquals(DevOptionsText.TITLE, s(R.string.dev_options_title))
        assertEquals(DevOptionsText.WALKTHROUGHS, s(R.string.dev_options_walkthroughs))
        assertEquals(DevOptionsText.SHOW_WELCOME, s(R.string.dev_options_show_welcome))
        assertEquals(DevOptionsText.SHOW_BILLS_GUIDE, s(R.string.dev_options_show_bills))
        assertEquals(DevOptionsText.WALKTHROUGHS_HELPER, s(R.string.dev_options_walkthroughs_helper))
        assertEquals(DevOptionsText.SHOW_SWITCH, s(R.string.dev_options_show_switch))
        assertEquals(DevOptionsText.DEBUG_BUILD, s(R.string.accounts_debug_build))
    }
}
