package com.qualityspend.app.feature.applock

import com.qualityspend.app.MainActivity
import com.qualityspend.app.QualitySpendApp
import com.qualityspend.app.RobolectricTest
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.shared.display.AppLockPlace
import org.junit.After
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.koin.java.KoinJavaComponent.get
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The real [QualitySpendApp] tells the real controller where the app is (the other tests register their own callbacks). */
@RunWith(RobolectricTestRunner::class)
@Category(RobolectricTest::class)
@Config(sdk = [36], application = QualitySpendApp::class)
class AppLockWiringTest {
    @After fun stop() = stopKoin()

    @Test fun `the app reports resuming, leaving and coming back`() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        val lock = get<AppLockController>(AppLockController::class.java)
        assertEquals(AppLockPlace.Active, lock.state.value.place)
        main.pause()
        assertEquals(AppLockPlace.Inactive, lock.state.value.place)
        main.stop()
        assertEquals(AppLockPlace.Away, lock.state.value.place)
        main.restart().resume()
        assertEquals(AppLockPlace.Active, lock.state.value.place)
        main.pause().stop().destroy()
    }
}
