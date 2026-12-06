package com.qualityspend.app.feature.common

import com.qualityspend.shared.display.AmountVisibility
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AmountPeekControllerTest {
    private val pref = FakeHideBalances(true)

    private fun TestScope.controller(): AmountPeekController<String> =
        AmountPeekController<String>(backgroundScope, pref.hideBalances).also { runCurrent() }

    @Test fun `one group at a time, and the same group's Eye masks it`() = runTest(StandardTestDispatcher()) {
        val c = controller()
        c.toggle("a", 5_000)
        assertEquals("a", c.peeking.value)
        c.toggle("b", 5_000)
        assertEquals("b", c.peeking.value)
        c.toggle("b", 5_000)
        assertNull(c.peeking.value)
        assertFalse(c.timerRunning)
    }

    @Test fun `a peek ends after its duration (the latest one's)`() = runTest(StandardTestDispatcher()) {
        val c = controller()
        c.toggle("a", 5_000)
        advanceTimeBy(4_000)
        c.toggle("b", 10_000) // replaces "a" and its timer
        advanceTimeBy(2_000)
        assertEquals("b", c.peeking.value)
        advanceTimeBy(8_001)
        assertNull(c.peeking.value)
        assertFalse(c.timerRunning)
    }

    @Test fun `maskAll (ON_STOP) clears the peek and cancels the timer`() = runTest(StandardTestDispatcher()) {
        val c = controller()
        c.toggle("a", 5_000)
        assertTrue(c.timerRunning)
        c.maskAll()
        assertNull(c.peeking.value)
        assertFalse(c.timerRunning)
        // A new peek after the old timer would have fired still lasts its own full duration.
        advanceTimeBy(3_000)
        c.toggle("a", 5_000)
        advanceTimeBy(2_500)
        assertEquals("a", c.peeking.value)
    }

    @Test fun `flipping the pref during a peek masks it`() = runTest(StandardTestDispatcher()) {
        val c = controller()
        c.toggle("a", 5_000)
        pref.value.value = false
        runCurrent()
        assertNull(c.peeking.value)
        assertFalse(c.timerRunning)
        // Off: nothing to peek.
        c.toggle("a", 5_000)
        assertNull(c.peeking.value)
        // Back on: everything masked, no lingering peek.
        pref.value.value = true
        runCurrent()
        assertNull(c.peeking.value)
    }

    @Test fun `pref not read yet - masked and no peek`() = runTest(StandardTestDispatcher()) {
        pref.value.value = null
        val c = controller()
        assertNull(c.hideBalances.value)
        c.toggle("a", 5_000)
        assertNull(c.peeking.value)
    }

    @Test fun `Hideable_of never builds the real model while the pref is unread`() {
        val built = mutableListOf<AmountVisibility>()
        val h = Hideable.of(null, peeking = true) { built += it; "x" }
        assertEquals(listOf(AmountVisibility.Hidden), built)
        assertTrue(h.hidden && h.peekable)
        assertEquals(Hideable("x", hidden = false, peekable = false), Hideable.of(false, peeking = false) { "x" })
        assertEquals(Hideable("x", hidden = false, peekable = true), Hideable.of(true, peeking = true) { "x" })
    }
}
