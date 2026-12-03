package com.qualityspend.shared

import com.qualityspend.shared.di.restartKoin
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.fakeSharedModule
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertSame

class RestartKoinTest {
    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun callingTwiceDoesNotThrowAndLastCallWins() {
        val first = FakeBackend()
        val second = FakeBackend()
        restartKoin(fakeSharedModule(first))
        restartKoin(fakeSharedModule(second))
        assertSame(second, KoinPlatform.getKoin().get<FakeBackend>())

        // A different graph after the fake one (as the real start after a preview would) also replaces it.
        val marker = Any()
        restartKoin(module { single { marker } })
        restartKoin(module { single { marker } })
        assertSame(marker, KoinPlatform.getKoin().get<Any>())
    }
}
