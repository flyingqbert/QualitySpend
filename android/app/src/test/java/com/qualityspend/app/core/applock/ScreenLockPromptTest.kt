package com.qualityspend.app.core.applock

import androidx.biometric.BiometricPrompt
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Test
import java.lang.reflect.Modifier
import kotlin.test.assertEquals

/** One library prompt at a time, over a fake that behaves like androidx.biometric 1.1.0 (mobile.md §6.2 [M-5a]). */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenLockPromptTest {
    /** Ignores `authenticate` while a prompt shows; cancelling only asks: the callback comes when the test says so. */
    private class FakeLibrary : PromptLibrary {
        val opened = mutableListOf<AppLockAsk>()
        var showing = false
        var cancels = 0
        var stateSaved = false
        override fun authenticate(ask: AppLockAsk): Boolean {
            if (stateSaved) return false
            if (!showing) opened += ask
            showing = true
            return true
        }
        override fun cancel() { cancels++ }
    }

    private val library = FakeLibrary()
    private val credentials = mutableListOf<AppLockAsk>()
    private var credentialFails: AppLockAnswer? = null
    private val answers = mutableListOf<Pair<Int, AppLockAnswer>>()
    private val credentialAsk = CredentialAsk()

    @After fun resetMain() = Dispatchers.resetMain()

    private fun run(library: PromptLibrary? = this.library, block: TestScope.(SystemScreenLockPrompt) -> Unit) {
        val main = StandardTestDispatcher()
        Dispatchers.setMain(main)
        runTest(main) { block(SystemScreenLockPrompt(backgroundScope, credentialAsk).also { bind(it, library) }) }
    }

    private fun bind(prompt: SystemScreenLockPrompt, library: PromptLibrary?) =
        prompt.bind(library, { credentials += it; credentialFails }, { id, a -> answers += id to a })

    private fun SystemScreenLockPrompt.calls(answer: AppLockAnswer) {
        library.showing = false
        libraryAnswered(answer)
    }

    @Test fun `the answer carries its ask's number`() = run { p ->
        p.show(1, AppLockAsk.Unlock)
        p.calls(AppLockAnswer.Verified)
        assertEquals(listOf(1 to AppLockAnswer.Verified), answers)
        p.calls(AppLockAnswer.Cancelled) // a second callback for the same prompt
        assertEquals(1, answers.size)
    }

    @Test fun `asking during a live prompt shows the new one only after the old callback, in a new turn`() = run { p ->
        p.show(1, AppLockAsk.TurnOn)
        p.show(2, AppLockAsk.TurnOff)
        p.show(3, AppLockAsk.Unlock) // the latest wins
        runCurrent()
        assertEquals(listOf(AppLockAsk.TurnOn), library.opened)
        assertEquals(2, library.cancels)

        p.calls(AppLockAnswer.Interrupted)
        assertEquals(listOf(1 to AppLockAnswer.Interrupted), answers) // the old number: the model ignores it
        assertEquals(1, library.opened.size)
        runCurrent()
        assertEquals(listOf(AppLockAsk.TurnOn, AppLockAsk.Unlock), library.opened)

        advanceTimeBy(5_000) // the cancelled prompt's timer is gone
        assertEquals(emptyList(), credentials)
        p.calls(AppLockAnswer.Verified)
        assertEquals(3 to AppLockAnswer.Verified, answers.last())
    }

    @Test fun `an ask made by the callback itself waits for the next turn too`() = run { p ->
        p.bind(library, { null }, { id, a -> answers += id to a; if (id == 1) p.show(2, AppLockAsk.Unlock) })
        p.show(1, AppLockAsk.Unlock)
        p.calls(AppLockAnswer.Interrupted)
        assertEquals(1, library.opened.size)
        runCurrent()
        assertEquals(2, library.opened.size)
    }

    @Test fun `no callback within 500 ms opens the credential screen, and a late one doesn't clear its ask`() = run { p ->
        p.show(1, AppLockAsk.Unlock)
        p.show(2, AppLockAsk.Unlock)
        advanceTimeBy(499)
        assertEquals(0, credentials.size)
        advanceTimeBy(2)
        assertEquals(1, credentials.size)

        p.calls(AppLockAnswer.Interrupted) // the late ERROR_CANCELED
        runCurrent()
        assertEquals(listOf(1 to AppLockAnswer.Interrupted), answers)
        assertEquals(1, library.opened.size) // the credential screen took ask 2: it isn't shown twice
        p.credentialAnswered(AppLockAnswer.Verified)
        assertEquals(2 to AppLockAnswer.Verified, answers.last())
    }

    @Test fun `a stuck library is bypassed until it reports`() = run { p ->
        p.show(1, AppLockAsk.Unlock)
        p.show(2, AppLockAsk.Unlock)
        advanceTimeBy(501)
        p.credentialAnswered(AppLockAnswer.Cancelled)
        p.show(3, AppLockAsk.Unlock)
        assertEquals(2, credentials.size)
        p.credentialAnswered(AppLockAnswer.Cancelled)
        p.calls(AppLockAnswer.Interrupted)
        runCurrent()
        p.show(4, AppLockAsk.Unlock)
        assertEquals(2, credentials.size)
        assertEquals(2, library.opened.size)
    }

    @Test fun `a prompt that couldn't open isn't waited for`() = run { p ->
        library.stateSaved = true
        p.show(1, AppLockAsk.Unlock)
        library.stateSaved = false
        p.show(2, AppLockAsk.Unlock)
        assertEquals(0, library.cancels)
        assertEquals(1, library.opened.size)
        p.calls(AppLockAnswer.Verified)
        assertEquals(listOf(2 to AppLockAnswer.Verified), answers)
    }

    @Test fun `a rotated Activity gets the answer`() = run { p ->
        p.show(1, AppLockAsk.Unlock)
        bind(p, library)
        p.calls(AppLockAnswer.Verified)
        assertEquals(listOf(1 to AppLockAnswer.Verified), answers)
    }

    @Test fun `API 26 and 27 always use the credential screen`() = run(library = null) { p ->
        p.show(1, AppLockAsk.TurnOn)
        assertEquals(listOf(AppLockAsk.TurnOn), credentials)
        p.credentialAnswered(AppLockAnswer.Verified)
        assertEquals(listOf(1 to AppLockAnswer.Verified), answers)
        credentialFails = AppLockAnswer.NoScreenLock
        p.show(2, AppLockAsk.TurnOn)
        assertEquals(2 to AppLockAnswer.NoScreenLock, answers.last())
    }

    @Test fun `a credential result is matched in the same process and dropped after process death`() = run(library = null) { p ->
        p.show(1, AppLockAsk.Unlock)
        // The Activity alone was destroyed: a new prompt, the same process.
        val again = SystemScreenLockPrompt(backgroundScope, credentialAsk).also { bind(it, null) }
        again.credentialAnswered(AppLockAnswer.Verified)
        assertEquals(listOf(1 to AppLockAnswer.Verified), answers)
        // A new process: nothing was asked, so nothing is answered.
        SystemScreenLockPrompt(backgroundScope, CredentialAsk()).also { bind(it, null) }.credentialAnswered(AppLockAnswer.Verified)
        assertEquals(1, answers.size)
    }

    @Test fun `every library error has an answer`() {
        val expected = mapOf(
            "ERROR_HW_UNAVAILABLE" to AppLockAnswer.Failed,
            "ERROR_UNABLE_TO_PROCESS" to AppLockAnswer.Failed,
            "ERROR_TIMEOUT" to AppLockAnswer.Cancelled,
            "ERROR_NO_SPACE" to AppLockAnswer.Failed,
            "ERROR_CANCELED" to AppLockAnswer.Interrupted,
            "ERROR_LOCKOUT" to AppLockAnswer.LockedOut,
            "ERROR_VENDOR" to AppLockAnswer.Failed,
            "ERROR_LOCKOUT_PERMANENT" to AppLockAnswer.LockedOut,
            "ERROR_USER_CANCELED" to AppLockAnswer.Cancelled,
            "ERROR_NO_BIOMETRICS" to AppLockAnswer.Failed,
            "ERROR_HW_NOT_PRESENT" to AppLockAnswer.Failed,
            "ERROR_NEGATIVE_BUTTON" to AppLockAnswer.Cancelled,
            "ERROR_NO_DEVICE_CREDENTIAL" to AppLockAnswer.NoScreenLock,
            "ERROR_SECURITY_UPDATE_REQUIRED" to AppLockAnswer.Failed,
        )
        // Read from the class, so a library update that adds a code fails here.
        val codes = BiometricPrompt::class.java.declaredFields
            .filter { it.name.startsWith("ERROR_") && Modifier.isStatic(it.modifiers) }
            .associate { it.isAccessible = true; it.name to it.getInt(null) }
        assertEquals(expected, codes.mapValues { appLockAnswer(it.value) })
    }
}
