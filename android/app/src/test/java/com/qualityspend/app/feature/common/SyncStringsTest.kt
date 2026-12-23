package com.qualityspend.app.feature.common

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.R
import com.qualityspend.app.RobolectricTest
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.OverviewDisplay
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The honest-sync strings in resources say exactly what shared (and so iOS and web) says. */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class SyncStringsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test fun matchShared() {
        assertEquals(OverviewDisplay.SYNC_CHECKING_BANK, context.getString(R.string.common_sync_checking_bank))
        assertEquals(AccountsDisplay.SYNC_ALL, context.getString(R.string.accounts_sync_all))
        assertEquals(AccountsDisplay.SYNC_ALL_LOADING, context.getString(R.string.accounts_sync_all_loading))
    }
}
