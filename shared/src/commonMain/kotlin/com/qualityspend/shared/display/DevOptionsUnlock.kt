package com.qualityspend.shared.display

/**
 * Turning on Accounts › Developer options on a production build (design/onboarding/plan.md §9): tap the version line
 * at the bottom of Accounts 7 times, each within [MAX_GAP_MILLIS] of the previous one. A longer gap starts the count
 * again at 1; leaving Accounts resets it ([DevOptionsUnlock()]). From tap 4 a snackbar counts down; tap 7 turns them on
 * (a per-device pref the app keeps). Debug builds don't count: Developer options are always on ([visible]).
 * Immutable: keep the latest value in the screen's state.
 */
data class DevOptionsUnlock(val taps: Int = 0, val lastTapAtMillis: Long? = null) {

    /** One tap at [atMillis] (a monotonic clock). [alreadyOn]: the pref is on already. */
    fun tap(atMillis: Long, alreadyOn: Boolean): DevOptionsTap {
        if (alreadyOn) return DevOptionsTap(DevOptionsUnlock(), DevOptionsText.ALREADY_ON, turnOn = false)
        val last = lastTapAtMillis
        val count = if (last != null && atMillis - last in 0..MAX_GAP_MILLIS) taps + 1 else 1
        if (count >= TAPS) return DevOptionsTap(DevOptionsUnlock(), DevOptionsText.TURNED_ON, turnOn = true)
        val left = TAPS - count
        return DevOptionsTap(DevOptionsUnlock(count, atMillis), DevOptionsText.moreTaps(left).takeIf { count >= COUNTDOWN_FROM }, turnOn = false)
    }

    companion object {
        const val TAPS = 7
        const val MAX_GAP_MILLIS = 2_000L
        /** The first tap that shows the countdown ("3 more taps"). */
        const val COUNTDOWN_FROM = 4

        /** The Developer options row shows on Accounts. */
        fun visible(debugBuild: Boolean, optedIn: Boolean): Boolean = debugBuild || optedIn

        /** The screen's **Show developer options** switch (turns the pref off again): production builds only. */
        fun showsSwitch(debugBuild: Boolean): Boolean = !debugBuild
    }
}

/** What a tap did: [next] to keep, [snackbar] to show (null: none), [turnOn]: save the pref now. */
data class DevOptionsTap(val next: DevOptionsUnlock, val snackbar: String?, val turnOn: Boolean)

/** Developer options' words (§9). */
object DevOptionsText {
    const val TITLE = "Developer options"
    const val WALKTHROUGHS = "Walkthroughs"
    const val SHOW_WELCOME = "Show Getting started"
    const val SHOW_BILLS_GUIDE = "Show How to use Bills"
    const val WALKTHROUGHS_HELPER = "Opens them as a new person sees them. Doesn't change what you've seen."
    const val DEBUG_BUILD = "Debug build"
    const val SHOW_SWITCH = "Show developer options"
    const val TURNED_ON = "Developer options are on."
    const val ALREADY_ON = "Developer options are already on."

    /** "3 more taps", "1 more tap". */
    fun moreTaps(left: Int): String = if (left == 1) "1 more tap" else "$left more taps"
}
