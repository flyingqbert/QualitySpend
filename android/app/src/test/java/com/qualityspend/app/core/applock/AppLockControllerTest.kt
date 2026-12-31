package com.qualityspend.app.core.applock

import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockView
import com.qualityspend.shared.prefs.MemoryAppLockStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The controller carries out what the shared state machine decides (its rules are `AppLockTest` in :shared). */
class AppLockControllerTest : VmTest() {
    private class Host : AppLockHost {
        val asks = mutableListOf<Pair<Int, AppLockAsk>>()
        var view: AppLockView? = null
        override fun render(lock: AppLock) { view = lock.view }
        override fun showPrompt(askId: Int, ask: AppLockAsk) { asks += askId to ask }
    }

    private val store = MemoryAppLockStore(initial = null)
    private val signedIn = MutableStateFlow<Boolean?>(null)
    private val host = Host()
    private var secure = true
    private var time = 0L

    private fun TestScope.lock() = AppLockController(store, signedIn, backgroundScope, { secure }, { time }).also { it.attach(host) }
    private fun AppLockController.start() { returned(); active() }
    private fun AppLockController.trip(millis: Long) { inactive(); left(); time += millis; returned(); active() }
    private fun AppLockController.answer(a: AppLockAnswer) = answered(host.asks.last().first, a)

    @Test fun `waits for the setting and the session, then asks once`() = runVm {
        val lock = lock()
        lock.start()
        assertEquals(AppLockView.Waiting, host.view)
        signedIn.value = true
        assertEquals(AppLockView.Waiting, host.view)
        store.load(true)
        assertEquals(AppLockView.Locked, host.view)
        assertFalse(lock.open.value)
        assertEquals(listOf(1 to AppLockAsk.Unlock), host.asks)
        lock.answer(AppLockAnswer.Verified)
        assertTrue(lock.open.value)
        lock.trip(59_999)
        assertTrue(lock.open.value)
        lock.trip(60_000)
        assertEquals(AppLockView.Locked, host.view)
        assertEquals(2, host.asks.size)
    }

    @Test fun `the switch survives sign-out, and signing in again stays locked`() = runVm {
        store.load(true)
        signedIn.value = true
        val lock = lock()
        lock.start()
        lock.answer(AppLockAnswer.Verified)
        signedIn.value = false
        assertEquals(AppLockView.SignedOut, host.view)
        assertEquals(true, store.appLock.value)
        signedIn.value = true
        assertEquals(AppLockView.Locked, host.view)
        assertEquals(2, host.asks.size)
    }

    @Test fun `signing in on a phone with no screen lock turns it off and says so`() = runVm {
        store.load(true)
        signedIn.value = false
        secure = false
        val lock = lock()
        lock.start()
        signedIn.value = true
        assertTrue(lock.open.value)
        assertEquals(false, store.appLock.value)
        assertEquals("App lock is off because this phone has no screen lock.", (lock.message.value?.text as UiText.Plain).text)
        lock.messageShown()
        assertNull(lock.message.value)
    }

    @Test fun `the switch moves and is saved only after the prompt is verified`() = runVm {
        store.load(false)
        signedIn.value = true
        val lock = lock()
        lock.start()
        lock.setOn(true)
        assertEquals(listOf(1 to AppLockAsk.TurnOn), host.asks)
        lock.answer(AppLockAnswer.Cancelled)
        assertEquals(false, lock.state.value.on)
        lock.setOn(true)
        lock.answer(AppLockAnswer.Failed)
        assertEquals("Couldn't turn on App lock. Try again.", (lock.message.value?.text as UiText.Plain).text)
        assertEquals(false, store.appLock.value)
        lock.setOn(true)
        lock.answer(AppLockAnswer.Verified)
        assertEquals(true, lock.state.value.on)
        assertEquals(true, store.appLock.value)
        assertTrue(lock.open.value)
        lock.setOn(false)
        lock.answer(AppLockAnswer.Verified)
        assertEquals(false, store.appLock.value)
    }

    @Test fun `with no screen lock the switch opens the dialog, not a prompt`() = runVm {
        store.load(false)
        signedIn.value = true
        secure = false
        val lock = lock()
        lock.start()
        lock.setOn(true)
        assertTrue(lock.needsScreenLock.value)
        assertEquals(0, host.asks.size)
        assertEquals(false, lock.state.value.on)
        lock.needsScreenLockDismissed()
        assertFalse(lock.needsScreenLock.value)
    }

    @Test fun `a removed screen lock stays locked, and is checked again on every return`() = runVm {
        store.load(true)
        signedIn.value = true
        secure = false
        val lock = lock()
        lock.start()
        assertEquals(AppLockAnswer.NoScreenLock, lock.state.value.note)
        lock.trip(1_000)
        assertEquals(AppLockAnswer.NoScreenLock, lock.state.value.note)
        assertEquals(0, host.asks.size)
        secure = true
        lock.trip(1_000)
        assertNull(lock.state.value.note)
        assertEquals(1, host.asks.size)
    }

    @Test fun `an ask left over from before the return is dropped after 500 ms, and only while active`() = runVm {
        store.load(true)
        signedIn.value = true
        val lock = lock()
        lock.start()
        lock.trip(1_000)
        advanceTimeBy(400)
        lock.inactive()
        advanceTimeBy(1_000)
        assertEquals(1, host.asks.size)
        lock.active()
        advanceTimeBy(501)
        assertEquals(2, host.asks.size)
        advanceTimeBy(60_000) // the new one is never timed
        assertEquals(2, host.asks.size)
    }

    @Test fun `closing the Activity locks and forgets the credential screen's ask`() = runVm {
        store.load(true)
        signedIn.value = true
        val lock = lock()
        lock.start()
        lock.answer(AppLockAnswer.Verified)
        lock.credentialAsk.askId = 1
        lock.inactive(); lock.left(); lock.closed()
        assertNull(lock.credentialAsk.askId)
        time += 1_000
        lock.returned()
        assertEquals(AppLockView.Locked, host.view)
    }

    @Test fun `an old Activity's detach doesn't take the new one's place`() = runVm {
        val lock = lock()
        val newer = Host()
        lock.attach(newer)
        lock.detach(host)
        store.load(true)
        signedIn.value = true
        lock.start()
        assertEquals(1, newer.asks.size)
    }
}
