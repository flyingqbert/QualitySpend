package com.qualityspend.app.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.core.settings.AppPreferences
import com.qualityspend.app.core.settings.DevOptionsStore
import com.qualityspend.shared.prefs.PendingGuidesStore
import kotlin.test.assertIs
import kotlin.test.assertSame
import org.junit.After
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app binds the disk-backed PendingGuidesStore (AppPreferences), so sharedModule's SessionRepository doesn't fall
 * back to its in-memory one (a walkthrough left offline would open again after a restart).
 */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = Application::class)
class PendingGuidesBindingTest {
    @After fun tearDown() = stopKoin()

    @Test fun pendingGuidesAndDevOptionsAreOnDisk() {
        val koin = startKoin {
            androidContext(ApplicationProvider.getApplicationContext<Application>())
            modules(appModule)
        }.koin
        val prefs = koin.get<AppPreferences>()
        assertIs<AppPreferences>(koin.getOrNull<PendingGuidesStore>())
        assertSame(prefs, koin.get<PendingGuidesStore>())
        assertSame(prefs, koin.get<DevOptionsStore>())
    }
}
