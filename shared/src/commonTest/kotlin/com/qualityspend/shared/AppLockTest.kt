package com.qualityspend.shared

import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockMethod
import com.qualityspend.shared.display.AppLockPlace
import com.qualityspend.shared.display.AppLockStep
import com.qualityspend.shared.display.AppLockText
import com.qualityspend.shared.display.AppLockView
import com.qualityspend.shared.prefs.MemoryAppLockStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/app-lock/mobile.md §3, §4, §7 "Shared". */
class AppLockTest {
    private val android = AppLockMethod.Android

    private fun AppLock.auth(signedIn: Boolean, hasScreenLock: Boolean = true) = auth(signedIn, hasScreenLock, android)
    private fun AppLock.answer(answer: AppLockAnswer) = answered(askId, answer).next

    /** A new process with a restored session. */
    private fun started(on: Boolean = true) = AppLock.Start.loaded(on).next.auth(signedIn = true).next
    private val locked = started().active()
    private val open = locked.ask(AppLockAsk.Unlock).answer(AppLockAnswer.Verified)
    private val off = started(on = false).active()

    // ---------- time away (§3.1, §3.2)

    @Test fun `a new process is locked`() {
        assertEquals(AppLockView.Locked, started().view)
        assertEquals(AppLockView.Open, off.view)
    }

    @Test fun `waits until both the setting and auth are known`() {
        assertEquals(AppLockView.Waiting, AppLock.Start.view)
        assertEquals(AppLockView.Waiting, AppLock.Start.loaded(true).next.view)
        assertEquals(AppLockView.Waiting, AppLock.Start.loaded(false).next.view)
        assertEquals(AppLockView.Waiting, AppLock.Start.auth(signedIn = true).next.view)
        assertFalse(AppLock.Start.auth(signedIn = true).next.active().shouldAsk)
    }

    @Test fun `just under a minute stays open, a minute locks, negative time locks`() {
        val away = open.inactive().left(1_000)
        assertEquals(AppLockView.Open, away.returned(1_000).view)
        assertEquals(AppLockView.Open, away.returned(60_999).view)
        assertEquals(AppLockView.Locked, away.returned(61_000).view)
        assertEquals(AppLockView.Locked, away.returned(999).view)
    }

    @Test fun `a locked app stays locked after a short time away`() {
        assertEquals(AppLockView.Locked, locked.left(0).returned(1).view)
    }

    @Test fun `each time away counts on its own`() {
        val back = open.left(0).returned(40_000).active()
        assertEquals(AppLockView.Open, back.left(50_000).returned(90_000).view)
        assertEquals(AppLockView.Locked, open.left(0).left(50_000).returned(60_000).view) // the first left counts
    }

    @Test fun `returned without left changes nothing`() {
        assertEquals(open, open.returned(999_999))
        assertEquals(locked, locked.returned(999_999))
        assertEquals(AppLock.Start, AppLock.Start.returned(5))
    }

    @Test fun `inactive then active never locks`() {
        assertEquals(open, open.inactive().active())
        assertEquals(AppLockView.Open, open.inactive().view)
    }

    @Test fun `covered between left and returned, whatever arrives late`() {
        val away = open.inactive().left(0)
        assertEquals(AppLockView.Covered, away.view)
        assertEquals(away, away.active())
        assertEquals(away, away.inactive())
        assertEquals(AppLockView.Covered, locked.left(0).view)
        assertEquals(AppLockView.Open, off.left(0).view)
    }

    @Test fun `closing the activity locks and asks again in the next one`() {
        val asking = open.ask(AppLockAsk.TurnOff)
        val closed = asking.inactive().left(0).closed()
        assertNull(closed.asking)
        val next = closed.returned(1).active()
        assertEquals(AppLockView.Locked, next.view)
        assertTrue(next.shouldAsk)
        assertEquals(AppLockStep(next), next.answered(asking.askId, AppLockAnswer.Verified))
    }

    @Test fun `the old activity closing after the new one resumed still asks`() {
        val late = open.left(0).returned(1).active().closed()
        assertEquals(AppLockView.Locked, late.view)
        assertTrue(late.shouldAsk)
    }

    // ---------- every answer for every ask (§3.2)

    @Test fun `verified unlocks, turns on and turns off`() {
        val unlock = locked.ask(AppLockAsk.Unlock)
        assertEquals(AppLockStep(unlock.answer(AppLockAnswer.Verified)), unlock.answered(unlock.askId, AppLockAnswer.Verified))
        assertEquals(AppLockView.Open, open.view)
        assertNull(open.asking)

        val turnOn = off.ask(AppLockAsk.TurnOn).let { it.answered(it.askId, AppLockAnswer.Verified) }
        assertEquals(true, turnOn.save)
        assertEquals(true, turnOn.next.on)
        assertEquals(AppLockView.Open, turnOn.next.view) // no second prompt
        assertNull(turnOn.snackbar)
        assertEquals(AppLockStep(turnOn.next), turnOn.next.loaded(true)) // the store echoes the write

        val turnOff = open.ask(AppLockAsk.TurnOff).let { it.answered(it.askId, AppLockAnswer.Verified) }
        assertEquals(false, turnOff.save)
        assertEquals(false, turnOff.next.on)
        assertEquals(AppLockView.Open, turnOff.next.view)
        assertNull(turnOff.snackbar)
    }

    @Test fun `any other answer to unlock stays locked, with a note only for a problem`() {
        val notes = mapOf(
            AppLockAnswer.Cancelled to null,
            AppLockAnswer.Interrupted to null,
            AppLockAnswer.LockedOut to AppLockAnswer.LockedOut,
            AppLockAnswer.Failed to AppLockAnswer.Failed,
            AppLockAnswer.NoScreenLock to AppLockAnswer.NoScreenLock,
        )
        for ((answer, note) in notes) {
            val step = locked.ask(AppLockAsk.Unlock).let { it.answered(it.askId, answer) }
            assertEquals(AppLockStep(step.next), step, "$answer") // no save, snackbar or dialog
            assertEquals(AppLockView.Locked, step.next.view, "$answer")
            assertEquals(note, step.next.note, "$answer")
            assertNull(step.next.asking, "$answer")
            assertFalse(step.next.shouldAsk, "$answer")
            assertTrue(step.next.left(0).returned(1).active().shouldAsk, "$answer")
            assertNull(step.next.ask(AppLockAsk.Unlock).note, "$answer") // trying again clears it
        }
    }

    @Test fun `any other answer to turn on or off leaves the switch and the app as they were`() {
        for ((before, ask, word) in listOf(Triple(off, AppLockAsk.TurnOn, "on"), Triple(open, AppLockAsk.TurnOff, "off"))) {
            for (answer in AppLockAnswer.entries - AppLockAnswer.Verified) {
                val step = before.ask(ask).let { it.answered(it.askId, answer) }
                val name = "$ask $answer"
                assertEquals(before.on, step.next.on, name)
                assertEquals(AppLockView.Open, step.next.view, name)
                assertNull(step.next.asking, name)
                assertNull(step.next.note, name)
                assertNull(step.save, name)
                val failed = answer == AppLockAnswer.LockedOut || answer == AppLockAnswer.Failed
                assertEquals("Couldn't turn $word App lock. Try again.".takeIf { failed }, step.snackbar, name)
                assertEquals(answer == AppLockAnswer.NoScreenLock, step.needsScreenLock, name)
            }
        }
    }

    @Test fun `a turn off the lock overtook is explained on the lock screen`() {
        val asking = open.ask(AppLockAsk.TurnOff).left(0).returned(60_000).active()
        for (answer in listOf(AppLockAnswer.LockedOut, AppLockAnswer.Failed, AppLockAnswer.NoScreenLock)) {
            val step = asking.answered(asking.askId, answer)
            assertEquals(AppLockStep(step.next), step, "$answer")
            assertEquals(AppLockView.Locked, step.next.view, "$answer")
            assertEquals(answer, step.next.note, "$answer")
        }
    }

    @Test fun `an ask is answered once, and an old number is ignored`() {
        val first = locked.ask(AppLockAsk.Unlock)
        val second = first.ask(AppLockAsk.Unlock)
        assertEquals(first.askId + 1, second.askId)
        assertEquals(AppLockStep(second), second.answered(first.askId, AppLockAnswer.Verified))

        val cancelled = second.answer(AppLockAnswer.Cancelled)
        assertEquals(AppLockStep(cancelled), cancelled.answered(second.askId, AppLockAnswer.Verified))
        assertEquals(AppLockStep(AppLock.Start), AppLock.Start.answered(0, AppLockAnswer.Verified)) // never asked
    }

    // ---------- when the prompt opens by itself (§3.2)

    @Test fun `asks only once active, and not while asking`() {
        assertFalse(started().shouldAsk)
        assertTrue(locked.shouldAsk)
        assertFalse(locked.inactive().shouldAsk)
        assertFalse(locked.ask(AppLockAsk.Unlock).shouldAsk)
        assertFalse(open.shouldAsk)
        assertFalse(off.shouldAsk)
    }

    @Test fun `interrupted before or after the return asks again once`() {
        val left = locked.ask(AppLockAsk.Unlock).inactive().left(0)
        val before = left.answer(AppLockAnswer.Interrupted).returned(1).active()
        val after = left.returned(1).active().answer(AppLockAnswer.Interrupted)
        for (lock in listOf(before, after)) {
            assertTrue(lock.shouldAsk)
            assertFalse(lock.ask(AppLockAsk.Unlock).answer(AppLockAnswer.Interrupted).shouldAsk)
        }
    }

    @Test fun `interrupted without leaving doesn't ask again`() {
        val interrupted = locked.ask(AppLockAsk.Unlock).inactive().answer(AppLockAnswer.Interrupted).active()
        assertEquals(AppLockView.Locked, interrupted.view)
        assertFalse(interrupted.shouldAsk)
    }

    @Test fun `no answer recovers a leftover ask`() {
        val back = locked.ask(AppLockAsk.Unlock).left(0).returned(1).active()
        assertEquals(back.askId, assertNotNull(back.staleAskId))
        assertFalse(back.shouldAsk)
        val recovered = back.noAnswer(back.askId)
        assertTrue(recovered.shouldAsk)
        assertNull(recovered.staleAskId)
        assertEquals(AppLockStep(recovered), recovered.answered(back.askId, AppLockAnswer.Verified)) // too late
    }

    @Test fun `no answer drops a leftover turn on or off`() {
        val turnOn = off.ask(AppLockAsk.TurnOn).left(0).returned(1).active()
        assertEquals(false, turnOn.noAnswer(turnOn.askId).on)
        assertNull(turnOn.noAnswer(turnOn.askId).asking)
        val turnOff = open.ask(AppLockAsk.TurnOff).left(0).returned(60_000).active()
        assertEquals(true, turnOff.noAnswer(turnOff.askId).on)
        assertTrue(turnOff.noAnswer(turnOff.askId).shouldAsk)
    }

    @Test fun `an ask made after the return is never timed`() {
        val back = locked.ask(AppLockAsk.Unlock).left(0).returned(1).active()
        val asked = back.ask(AppLockAsk.Unlock)
        assertNull(asked.staleAskId)
        assertEquals(asked, asked.noAnswer(asked.askId))
        assertEquals(asked, asked.noAnswer(back.askId))
        val rotated = locked.ask(AppLockAsk.Unlock).inactive().active()
        assertNull(rotated.staleAskId)
        assertEquals(rotated, rotated.noAnswer(rotated.askId))
    }

    @Test fun `cancelled after a credential screen doesn't loop`() {
        // The credential screen is another app: showing it leaves, closing it returns.
        val back = locked.ask(AppLockAsk.Unlock).inactive().left(0).returned(5_000)
        assertFalse(back.answer(AppLockAnswer.Cancelled).active().shouldAsk)
        assertFalse(back.active().answer(AppLockAnswer.Cancelled).shouldAsk)
    }

    @Test fun `an answer while away doesn't ask on that return, but does on the next`() {
        val away = locked.ask(AppLockAsk.Unlock).inactive().left(0)
        val answers = listOf(AppLockAnswer.Cancelled, AppLockAnswer.LockedOut, AppLockAnswer.Failed, AppLockAnswer.NoScreenLock)
        for (answer in answers) {
            val back = away.answer(answer).returned(5_000).active()
            assertEquals(AppLockView.Locked, back.view, "$answer")
            assertFalse(back.shouldAsk, "$answer")
            assertTrue(back.inactive().left(6_000).returned(7_000).active().shouldAsk, "$answer")
        }
        assertTrue(away.answer(AppLockAnswer.Interrupted).returned(5_000).active().shouldAsk)
        assertTrue(away.answer(AppLockAnswer.Cancelled).closed().returned(5_000).active().shouldAsk) // a new activity
    }

    @Test fun `a late timer can't drop an ask unless active`() {
        val back = locked.ask(AppLockAsk.Unlock).left(0).returned(1).active()
        val inactive = back.inactive()
        assertEquals(inactive, inactive.noAnswer(back.askId))
        val away = inactive.left(2)
        assertEquals(away, away.noAnswer(back.askId))
        assertTrue(inactive.active().noAnswer(back.askId).shouldAsk) // the timer started again
    }

    @Test fun `verified after a long PIN entry unlocks`() {
        val back = locked.ask(AppLockAsk.Unlock).inactive().left(0).returned(90_000)
        val unlocked = back.answer(AppLockAnswer.Verified).active()
        assertEquals(AppLockView.Open, unlocked.view)
        assertFalse(unlocked.shouldAsk)
    }

    @Test fun `verified while still away counts from when the app was left`() {
        val verified = locked.ask(AppLockAsk.Unlock).left(0).answer(AppLockAnswer.Verified)
        assertEquals(AppLockView.Covered, verified.view)
        assertEquals(AppLockView.Open, verified.returned(59_999).view)
        assertEquals(AppLockView.Locked, verified.returned(60_000).view)
    }

    // ---------- sign-out and sign-in (§3.3)

    @Test fun `a signed-out cold start with the switch on is signed out`() {
        val lock = AppLock.Start.auth(signedIn = false).next
        assertEquals(AppLockView.SignedOut, lock.view)
        assertEquals(AppLockView.SignedOut, lock.loaded(true).next.active().view)
        assertFalse(lock.loaded(true).next.active().shouldAsk)
        assertEquals(AppLockView.SignedOut, lock.loaded(true).next.left(0).view)
    }

    @Test fun `a restored session with no screen lock stays locked and on`() {
        val step = AppLock.Start.loaded(true).next.auth(signedIn = true, hasScreenLock = false)
        assertEquals(AppLockStep(step.next), step)
        assertEquals(true, step.next.on)
        assertEquals(AppLockView.Locked, step.next.view)
        assertEquals(AppLockStep(step.next), step.next.auth(signedIn = true, hasScreenLock = false)) // repeated
    }

    @Test fun `a sign-in with no screen lock turns it off and says so`() {
        val signedOut = locked.auth(signedIn = false).next
        val step = signedOut.auth(signedIn = true, hasScreenLock = false)
        assertEquals(false, step.save)
        assertEquals("App lock is off because this phone has no screen lock.", step.snackbar)
        assertEquals(false, step.next.on)
        assertEquals(AppLockView.Open, step.next.view)
        assertEquals(
            "App lock is off because this phone has no passcode.",
            signedOut.auth(signedIn = true, hasScreenLock = false, method = AppLockMethod.FaceId).snackbar,
        )

        val wasOff = off.auth(signedIn = false).next.auth(signedIn = true, hasScreenLock = false)
        assertEquals(AppLockStep(wasOff.next), wasOff) // nothing to say
    }

    @Test fun `the setting read last asks for a restored session`() {
        for (hasScreenLock in listOf(true, false)) {
            val step = AppLock.Start.auth(signedIn = true, hasScreenLock).next.active().loaded(true)
            assertEquals(AppLockStep(step.next), step)
            assertTrue(step.next.shouldAsk)
        }
    }

    @Test fun `the setting read after a sign-in with no screen lock turns it off`() {
        val signedOut = AppLock.Start.auth(signedIn = false).next
        val signedIn = signedOut.auth(signedIn = true, hasScreenLock = false)
        assertEquals(AppLockStep(signedIn.next), signedIn)
        assertEquals(AppLockView.Waiting, signedIn.next.view)

        val step = signedIn.next.loaded(true)
        assertEquals(false, step.save)
        assertEquals("App lock is off because this phone has no screen lock.", step.snackbar)
        assertEquals(AppLockView.Open, step.next.view)
        assertNull(step.next.loaded(true).save) // only once

        val wasOff = signedIn.next.loaded(false)
        assertEquals(AppLockStep(wasOff.next), wasOff)
        assertNull(wasOff.next.loaded(true).save)

        assertEquals(AppLockView.Locked, signedOut.auth(signedIn = true).next.loaded(true).next.view)
        val outAgain = signedIn.next.auth(signedIn = false).next.auth(signedIn = true).next.loaded(true)
        assertEquals(AppLockView.Locked, outAgain.next.view)
    }

    @Test fun `signing out then in stays locked and asks once`() {
        for (before in listOf(locked, locked.ask(AppLockAsk.Unlock).answer(AppLockAnswer.Cancelled), open)) {
            val out = before.auth(signedIn = false)
            assertEquals(AppLockStep(out.next), out)
            val step = out.next.auth(signedIn = true)
            assertEquals(AppLockStep(step.next), step)
            assertEquals(true, step.next.on)
            assertEquals(AppLockView.Locked, step.next.view)
            assertTrue(step.next.shouldAsk)
            assertFalse(step.next.ask(AppLockAsk.Unlock).answer(AppLockAnswer.Cancelled).shouldAsk)
        }
    }

    @Test fun `signing out while asking drops the ask`() {
        val asking = locked.ask(AppLockAsk.Unlock)
        val signedIn = asking.auth(signedIn = false).next.auth(signedIn = true).next
        assertEquals(AppLockStep(signedIn), signedIn.answered(asking.askId, AppLockAnswer.Verified))
    }

    // ---------- iOS cover (§6.3)

    @Test fun `covers when inactive, except for our own switch prompt`() {
        assertTrue(open.inactive().coversWhenInactive)
        assertTrue(locked.ask(AppLockAsk.Unlock).inactive().coversWhenInactive)
        assertFalse(open.ask(AppLockAsk.TurnOff).inactive().coversWhenInactive)
        assertFalse(off.ask(AppLockAsk.TurnOn).inactive().coversWhenInactive)
        assertFalse(open.coversWhenInactive) // active
        assertFalse(open.left(0).coversWhenInactive) // Covered has it
        assertFalse(off.inactive().coversWhenInactive)
        assertFalse(open.auth(signedIn = false).next.inactive().coversWhenInactive)
        assertEquals(AppLockPlace.Inactive, open.inactive().place)
    }

    @Test fun `no cover flash when the switch prompt is answered before or after active`() {
        for ((before, ask) in listOf(off to AppLockAsk.TurnOn, open to AppLockAsk.TurnOff)) {
            for (answer in AppLockAnswer.entries) {
                val prompt = before.ask(ask).inactive()
                val answeredFirst = prompt.answer(answer)
                assertFalse(answeredFirst.coversWhenInactive, "$ask $answer")
                val activeFirst = prompt.active().answer(answer)
                val neverInactive = before.ask(ask).answer(answer) // no system prompt was shown
                for (lock in listOf(answeredFirst.active(), activeFirst, neverInactive)) {
                    assertEquals(lock.on == true, lock.inactive().coversWhenInactive, "$ask $answer") // the next real one
                }
            }
        }
        val left = open.ask(AppLockAsk.TurnOff).inactive().answer(AppLockAnswer.Cancelled).left(0)
        assertTrue(left.returned(1).coversWhenInactive)
    }

    // ---------- words (§4)

    @Test fun `words for every method`() {
        assertEquals(
            listOf("your fingerprint, face or screen lock", "Face ID or your passcode", "Touch ID or your passcode", "your passcode")
                .map { "Asks for $it when you open QualitySpend or come back after a minute." },
            AppLockMethod.entries.map(AppLockText::switchDescription),
        )
        val ios = AppLockMethod.entries - android
        assertEquals("Too many tries. Tap Unlock and use your screen lock.", AppLockText.note(AppLockAnswer.LockedOut, android))
        assertEquals(
            "This phone has no screen lock. Set one in Settings to unlock QualitySpend, or sign out.",
            AppLockText.note(AppLockAnswer.NoScreenLock, android),
        )
        assertEquals("Set a screen lock first", AppLockText.needsTitle(android))
        assertEquals("App lock uses this phone's own screen lock, and none is set yet.", AppLockText.needsBody(android))
        for (method in ios) {
            assertEquals("Too many tries. Tap Unlock and use your passcode.", AppLockText.note(AppLockAnswer.LockedOut, method))
            assertEquals(
                "This phone has no passcode. Set one in Settings to unlock QualitySpend, or sign out.",
                AppLockText.note(AppLockAnswer.NoScreenLock, method),
            )
            assertEquals("Set a passcode first", AppLockText.needsTitle(method))
            assertEquals(
                "App lock uses this phone's own passcode, and none is set yet. Add one in Settings, then turn on App lock.",
                AppLockText.needsBody(method),
            )
        }
        for (method in AppLockMethod.entries) {
            assertEquals("That didn't work. Tap Unlock to try again.", AppLockText.note(AppLockAnswer.Failed, method))
            for (none in listOf(AppLockAnswer.Verified, AppLockAnswer.Cancelled, AppLockAnswer.Interrupted, null)) {
                assertNull(AppLockText.note(none, method))
            }
        }
        assertEquals(
            listOf("Unlock QualitySpend", "Turn on App lock", "Turn off App lock"),
            AppLockAsk.entries.map(AppLockText::prompt),
        )
    }

    @Test fun `no words from the other platform`() {
        fun words(method: AppLockMethod) = AppLockAnswer.entries.mapNotNull { AppLockText.note(it, method) } + listOf(
            AppLockText.switchDescription(method), AppLockText.needsTitle(method),
            AppLockText.needsBody(method), AppLockText.offWithoutScreenLock(method),
        )
        for (method in AppLockMethod.entries) {
            val others = if (method == android) listOf("passcode", "Face ID", "Touch ID") else listOf("screen lock", "fingerprint", "PIN", "Android")
            for (text in words(method)) for (other in others) assertFalse(other in text, "$method: $text")
        }
    }

    // ---------- store

    @Test fun `the store is null until read, then keeps the last write`() = runTest {
        val store = MemoryAppLockStore(initial = null)
        assertNull(store.appLock.first())
        store.load(false)
        assertEquals(false, store.appLock.first())
        store.setAppLock(true)
        store.load(false)
        assertEquals(true, store.appLock.first())
        assertEquals(false, MemoryAppLockStore().appLock.first())
    }
}
