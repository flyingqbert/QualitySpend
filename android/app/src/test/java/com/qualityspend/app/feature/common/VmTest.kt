package com.qualityspend.app.feature.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before

/** Base for ViewModel tests: Main = an unconfined test dispatcher sharing [runVm]'s virtual clock. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class VmTest {
    protected val dispatcher = UnconfinedTestDispatcher()

    @Before fun setMainDispatcher() = Dispatchers.setMain(dispatcher)
    @After fun resetMainDispatcher() = Dispatchers.resetMain()

    protected fun runVm(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    /** Keeps a WhileSubscribed state flow hot for the test. */
    protected fun <T> TestScope.collect(flow: StateFlow<T>) {
        backgroundScope.launch(dispatcher) { flow.collect {} }
    }
}

/** Resolves a [UiText] in tests without a Context, for readable assertions on args. */
val UiText.argList: List<Any>
    get() = when (this) {
        is UiText.Res -> args
        is UiText.Plural -> args
        is UiText.Plain -> listOf(text)
    }

