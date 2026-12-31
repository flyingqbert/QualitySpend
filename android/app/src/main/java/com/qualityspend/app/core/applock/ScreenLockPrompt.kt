package com.qualityspend.app.core.applock

import androidx.fragment.app.FragmentActivity
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The phone's own unlock prompt. Every answer is reported with the number of the ask it was opened for. */
fun interface ScreenLockPrompt {
    fun show(askId: Int, ask: AppLockAsk)
}

/** Makes an Activity's [ScreenLockPrompt]; call it in `onCreate`, where a rotated Activity still gets the answer. */
fun interface ScreenLockPrompts {
    fun create(activity: FragmentActivity, report: (askId: Int, answer: AppLockAnswer) -> Unit): ScreenLockPrompt
}

/** androidx.biometric, API 28+. Its one callback has no number: it goes to [SystemScreenLockPrompt.libraryAnswered]. */
interface PromptLibrary {
    /** False: it can't show now (the Activity's state is saved), and won't call back. */
    fun authenticate(ask: AppLockAsk): Boolean
    fun cancel()
}

/** The phone's own PIN screen (`createConfirmDeviceCredentialIntent`). Ends in [SystemScreenLockPrompt.credentialAnswered]. */
fun interface CredentialScreen {
    /** Null: it opened, or can't open now. Otherwise why it never will. */
    fun open(ask: AppLockAsk): AppLockAnswer?
}

/** The ask the credential screen is open for, as long as the process lives (a result restored after that is dropped). */
class CredentialAsk {
    var askId: Int? = null
}

/**
 * One library prompt at a time (design/app-lock/mobile.md §6.2 [M-5a]). Version 1.1.0 ignores `authenticate` while a
 * prompt shows and cancels asynchronously, so a new ask waits for the old one's callback; if none comes within
 * [AppLock.LATE_ANSWER_MILLIS] the library is stuck, and the credential screen, which bypasses it, is used until the
 * library reports. Lives as long as its Activity, rotation included. [library] null (API 26-27): always the credential screen.
 */
class SystemScreenLockPrompt(
    private val scope: CoroutineScope,
    private val credentialAsk: CredentialAsk,
) : ScreenLockPrompt {
    private data class Ask(val id: Int, val ask: AppLockAsk)

    private var library: PromptLibrary? = null
    private var credential: CredentialScreen? = null
    private var report: (Int, AppLockAnswer) -> Unit = { _, _ -> }

    /** The ask the library is working on. */
    private var liveId: Int? = null
    /** The latest ask waiting for the library to finish [liveId]. */
    private var next: Ask? = null
    /** The library has reported, but is still removing its fragment: it can show again in the next main-loop turn. */
    private var settling = false
    private var stuck = false
    private var cancelTimer: Job? = null

    /** Each new Activity (a rotation too) binds its own. */
    fun bind(library: PromptLibrary?, credential: CredentialScreen, report: (Int, AppLockAnswer) -> Unit) {
        this.library = library
        this.credential = credential
        this.report = report
    }

    override fun show(askId: Int, ask: AppLockAsk) {
        val library = library
        when {
            library == null || stuck -> openCredential(Ask(askId, ask))
            liveId != null -> {
                next = Ask(askId, ask)
                library.cancel()
                if (cancelTimer?.isActive != true) cancelTimer = scope.launch {
                    delay(AppLock.LATE_ANSWER_MILLIS)
                    noCallback()
                }
            }
            settling -> next = Ask(askId, ask)
            else -> authenticate(Ask(askId, ask))
        }
    }

    private fun authenticate(ask: Ask) {
        if (library?.authenticate(ask.ask) == true) liveId = ask.id
    }

    private fun noCallback() {
        stuck = true
        val waiting = next
        next = null
        waiting?.let(::openCredential)
    }

    fun libraryAnswered(answer: AppLockAnswer) {
        val id = liveId ?: return
        liveId = null
        stuck = false
        cancelTimer?.cancel()
        settling = true
        scope.launch(Dispatchers.Main) {
            settling = false
            val waiting = next
            next = null
            waiting?.let(::authenticate)
        }
        report(id, answer)
    }

    private fun openCredential(ask: Ask) {
        credentialAsk.askId = ask.id
        val failed = credential?.open(ask.ask) ?: return
        credentialAnswered(failed)
    }

    fun credentialAnswered(answer: AppLockAnswer) {
        val id = credentialAsk.askId ?: return
        credentialAsk.askId = null
        report(id, answer)
    }
}
