package com.qualityspend.shared.display

/** What the window shows. [Waiting]: plain ground. [Covered]: the lock screen without its words or button. */
enum class AppLockView { Waiting, SignedOut, Open, Covered, Locked }

/** Where the app is. [Inactive]: visible, but the system prompt can't be shown (or another activity is in front). */
enum class AppLockPlace { Active, Inactive, Away }

/** What the system prompt is for. */
enum class AppLockAsk { Unlock, TurnOn, TurnOff }

/** How the system prompt ended. [Interrupted]: the system closed it, not the person. */
enum class AppLockAnswer { Verified, Cancelled, Interrupted, LockedOut, Failed, NoScreenLock }

/** What this phone unlocks with; it picks the words ([AppLockText]). The last three are iOS. */
enum class AppLockMethod { Android, FaceId, TouchId, Passcode }

/**
 * App lock (design/app-lock/mobile.md §3): when the app is locked and when the system prompt opens by itself.
 * Pure and immutable: keep the latest value for the whole process. The app passes in the time, from a clock that ignores
 * date changes and counts while the phone sleeps (Android `SystemClock.elapsedRealtime()`, iOS `ContinuousClock`).
 * Swift has no default arguments: start from [Start].
 */
data class AppLock(
    /** The setting; null until read. */
    val on: Boolean? = null,
    /** Null until auth is known. */
    val signedIn: Boolean? = null,
    /** In memory only, so a new process starts locked. Means nothing while [on] is false. */
    val unlocked: Boolean = false,
    val place: AppLockPlace = AppLockPlace.Inactive,
    /** When the app was left; null while it's here. */
    val leftAtMillis: Long? = null,
    val asking: AppLockAsk? = null,
    /** The latest ask's number. Pass it back with the answer. */
    val askId: Int = 0,
    val leftWhileAsking: Boolean = false,
    /** An ask left over from before the last return: give it [LATE_ANSWER_MILLIS] once active, then [noAnswer]. */
    val staleAskId: Int? = null,
    /** Whether the prompt may open by itself. */
    val askWhenActive: Boolean = true,
    /** The problem the lock screen explains ([AppLockText.note]). */
    val note: AppLockAnswer? = null,
    /** Our own Turn on or Turn off prompt made the scene inactive; until [active] or [left], even once answered. */
    val switchPrompt: Boolean = false,
    /** The ask ended while away, and not by the system: the next [returned] doesn't ask again. */
    val endedAway: Boolean = false,
    /** A sign-in on a phone with no screen lock came before the setting was read: [loaded] turns App lock off. */
    val signInWithoutScreenLock: AppLockMethod? = null,
) {
    private val locked: Boolean get() = on == true && !unlocked

    val view: AppLockView
        get() = when {
            signedIn == null -> AppLockView.Waiting
            signedIn == false -> AppLockView.SignedOut
            on == null -> AppLockView.Waiting
            on == false -> AppLockView.Open
            place == AppLockPlace.Away -> AppLockView.Covered
            unlocked -> AppLockView.Open
            else -> AppLockView.Locked
        }

    /** Open the prompt now, without a tap: call [ask] with [AppLockAsk.Unlock]. */
    val shouldAsk: Boolean
        get() = view == AppLockView.Locked && place == AppLockPlace.Active && asking == null && askWhenActive

    /** iOS: cover the window while the scene is inactive. Not for our own Turn on or Turn off prompt. */
    val coversWhenInactive: Boolean
        get() = on == true && signedIn == true && place == AppLockPlace.Inactive &&
            !switchPrompt && asking != AppLockAsk.TurnOn && asking != AppLockAsk.TurnOff

    /** The setting was read, or written. Settles a sign-in that came first ([auth]). */
    fun loaded(on: Boolean): AppLockStep {
        val method = signInWithoutScreenLock
        val next = copy(on = on, signInWithoutScreenLock = null)
        return if (on && method != null) next.turnedOff(method) else AppLockStep(next)
    }

    /**
     * Auth is known, or changed; repeating the same value does nothing. The first known state is a restored session.
     * Signed out to signed in is a sign-in the person just did: it stays locked, except on a phone with no screen lock,
     * where it turns App lock off (the way out of that state).
     */
    fun auth(signedIn: Boolean, hasScreenLock: Boolean, method: AppLockMethod): AppLockStep {
        if (signedIn == this.signedIn) return AppLockStep(this)
        val next = endAsk(askAgain = true).copy(
            signedIn = signedIn, unlocked = false, note = null, switchPrompt = false, signInWithoutScreenLock = null,
        )
        val justSignedIn = signedIn && this.signedIn == false
        if (!justSignedIn || hasScreenLock) return AppLockStep(next)
        return when (on) {
            true -> next.turnedOff(method)
            false -> AppLockStep(next)
            null -> AppLockStep(next.copy(signInWithoutScreenLock = method))
        }
    }

    private fun turnedOff(method: AppLockMethod) =
        AppLockStep(copy(on = false), save = false, snackbar = AppLockText.offWithoutScreenLock(method))

    /** The app isn't visible any more (not a rotation). */
    fun left(nowMillis: Long): AppLock = copy(
        place = AppLockPlace.Away,
        leftAtMillis = leftAtMillis ?: nowMillis,
        leftWhileAsking = asking != null,
        switchPrompt = false,
    )

    /** The app is visible again. Does nothing without a [left] before it (a cold start). */
    fun returned(nowMillis: Long): AppLock {
        val leftAt = leftAtMillis ?: return this
        return copy(
            unlocked = unlocked && nowMillis - leftAt in 0 until AWAY_MILLIS,
            place = AppLockPlace.Inactive,
            leftAtMillis = null,
            staleAskId = askId.takeIf { asking != null },
            askWhenActive = !endedAway,
            endedAway = false,
        )
    }

    /** The prompt can be shown. Ignored while away: only [returned] ends that. */
    fun active(): AppLock = if (place == AppLockPlace.Away) this else copy(place = AppLockPlace.Active, switchPrompt = false)

    /** The prompt can't be shown. Never locks. */
    fun inactive(): AppLock = if (place == AppLockPlace.Away) this else copy(place = AppLockPlace.Inactive)

    /**
     * Android: the activity finished while the process lives on. [place] stays, because a new activity can start before
     * the old one reports this.
     */
    fun closed(): AppLock = endAsk(askAgain = true).copy(unlocked = false, note = null, switchPrompt = false)

    /** The prompt is about to open; it replaces any earlier one. Hand the new [askId] to the prompt. */
    fun ask(ask: AppLockAsk): AppLock = copy(
        asking = ask,
        askId = askId + 1,
        leftWhileAsking = false,
        staleAskId = null,
        note = null,
        switchPrompt = ask != AppLockAsk.Unlock,
        endedAway = false,
    )

    /** The prompt ended. Ignored unless ask [askId] is still open, so an ask is answered at most once. */
    fun answered(askId: Int, answer: AppLockAnswer): AppLockStep {
        val ask = asking
        if (ask == null || askId != this.askId) return AppLockStep(this)
        val next = endAsk(askAgain = answer == AppLockAnswer.Interrupted && leftWhileAsking).copy(
            // Still active: no prompt made us inactive, so the next inactive is a real one.
            switchPrompt = switchPrompt && place != AppLockPlace.Active,
            // Asking again on this return would loop: ask, credential screen (away), cancel, return, ask.
            endedAway = place == AppLockPlace.Away && answer != AppLockAnswer.Interrupted && answer != AppLockAnswer.Verified,
        )
        if (answer == AppLockAnswer.Verified) {
            val open = next.copy(unlocked = true)
            return when (ask) {
                AppLockAsk.Unlock -> AppLockStep(open)
                AppLockAsk.TurnOn -> AppLockStep(open.copy(on = true), save = true)
                AppLockAsk.TurnOff -> AppLockStep(open.copy(on = false), save = false)
            }
        }
        // Closed on purpose, or by the system: nothing to explain.
        if (answer == AppLockAnswer.Cancelled || answer == AppLockAnswer.Interrupted) return AppLockStep(next)
        // Also a Turn off that the lock overtook: the lock screen explains it, not Accounts behind it.
        if (ask == AppLockAsk.Unlock || locked) return AppLockStep(next.copy(note = answer))
        if (answer == AppLockAnswer.NoScreenLock) return AppLockStep(next, needsScreenLock = true)
        return AppLockStep(next, snackbar = AppLockText.switchFailed(ask))
    }

    /**
     * [LATE_ANSWER_MILLIS] passed without an answer to a leftover ask ([staleAskId]). Any other ask is untouched, and so
     * is this one unless active: start the timer again on the next [active].
     */
    fun noAnswer(askId: Int): AppLock =
        if (place != AppLockPlace.Active || asking == null || askId != staleAskId) this else endAsk(askAgain = true)

    private fun endAsk(askAgain: Boolean): AppLock =
        copy(asking = null, leftWhileAsking = false, staleAskId = null, askWhenActive = askAgain, endedAway = false)

    companion object {
        /** Away this long or longer locks. */
        const val AWAY_MILLIS = 60_000L
        const val LATE_ANSWER_MILLIS = 500L

        /** A new process: nothing known yet. */
        val Start = AppLock()
    }
}

/**
 * What an event did: [next] to keep. [save]: write the setting. [snackbar]: show it. [needsScreenLock]: show the
 * "Set a screen lock first" dialog ([AppLockText.needsTitle]).
 */
data class AppLockStep(
    val next: AppLock,
    val save: Boolean? = null,
    val snackbar: String? = null,
    val needsScreenLock: Boolean = false,
)

/** App lock's words (design/app-lock/mobile.md §4). */
object AppLockText {
    const val TITLE = "App lock"
    const val APP_NAME = "QualitySpend"
    const val LOCKED = "Locked"
    const val UNLOCK = "Unlock"
    /** The lock screen's spoken name (TalkBack, VoiceOver). */
    const val SPOKEN = "QualitySpend, locked"
    const val SIGN_OUT = "Sign out"
    const val OPEN_SETTINGS = "Open Settings"
    const val CANCEL = "Cancel"
    const val OK = "OK"

    /** Under the switch on Accounts. */
    fun switchDescription(method: AppLockMethod): String {
        val asksFor = when (method) {
            AppLockMethod.Android -> "your fingerprint, face or screen lock"
            AppLockMethod.FaceId -> "Face ID or your passcode"
            AppLockMethod.TouchId -> "Touch ID or your passcode"
            AppLockMethod.Passcode -> "your passcode"
        }
        return "Asks for $asksFor when you open QualitySpend or come back after a minute."
    }

    /** The system prompt's title (Android) or reason (iOS). */
    fun prompt(ask: AppLockAsk): String = when (ask) {
        AppLockAsk.Unlock -> "Unlock QualitySpend"
        AppLockAsk.TurnOn -> "Turn on App lock"
        AppLockAsk.TurnOff -> "Turn off App lock"
    }

    /** The lock screen's note for [AppLock.note]; null when there is nothing to explain. */
    fun note(answer: AppLockAnswer?, method: AppLockMethod): String? = when (answer) {
        AppLockAnswer.LockedOut -> "Too many tries. Tap Unlock and use your ${screenLock(method)}."
        AppLockAnswer.Failed -> "That didn't work. Tap Unlock to try again."
        AppLockAnswer.NoScreenLock ->
            "This phone has no ${screenLock(method)}. Set one in Settings to unlock QualitySpend, or sign out."
        AppLockAnswer.Verified, AppLockAnswer.Cancelled, AppLockAnswer.Interrupted, null -> null
    }

    /** The dialog instead of the prompt when the phone has no screen lock ([AppLockStep.needsScreenLock]). */
    fun needsTitle(method: AppLockMethod): String = "Set a ${screenLock(method)} first"

    fun needsBody(method: AppLockMethod): String {
        val body = "App lock uses this phone's own ${screenLock(method)}, and none is set yet."
        // Android's dialog has an Open Settings button instead.
        return if (method == AppLockMethod.Android) body else "$body Add one in Settings, then turn on App lock."
    }

    /** The snackbar when Turn on or Turn off didn't work. */
    fun switchFailed(ask: AppLockAsk): String =
        if (ask == AppLockAsk.TurnOff) "Couldn't turn off App lock. Try again." else "Couldn't turn on App lock. Try again."

    /** The snackbar when signing in turned App lock off. */
    fun offWithoutScreenLock(method: AppLockMethod): String =
        "App lock is off because this phone has no ${screenLock(method)}."

    private fun screenLock(method: AppLockMethod): String =
        if (method == AppLockMethod.Android) "screen lock" else "passcode"
}
