package com.qualityspend.shared.display

/**
 * Whether a display function writes real amounts ([Shown]) or the mask ([Hidden]). Hide balances masks bank account
 * balances (and everything worked out from them) and every Retirement amount; spending, budgets, bills, transactions
 * and savings goals' saved amounts are never masked, and editors always show real values.
 */
enum class AmountVisibility {
    Shown, Hidden;

    val isHidden: Boolean get() = this == Hidden
}

/**
 * Hide balances (privacy mode): the mask, its spoken word and the peek rules, so Android, iOS and web behave alike.
 *
 * - The setting is per device (Android DataStore, iOS UserDefaults, web localStorage) under [PREF_KEY], default
 *   [PREF_DEFAULT] (off). Before the pref has been read (null) amounts are **hidden**: map with [visibility], never
 *   compute real strings first.
 * - Masked text is [TEXT] ("$••••", never sized to the amount: no sign, no cents) or [PER_MONTH]; chart value-axis
 *   labels are empty instead. Spoken text says [SPOKEN] ("hidden") where the amount was and never contains "•".
 * - Warnings keep their state and words without the amount ("Over limit by $••••", "More set aside than in the account").
 * - Peek: each group (an account row, a Retirement card, …) has one Eye button. Tapping it shows that group's real
 *   amounts for [PEEK_MILLIS] (scaled by the platform's accessibility timeout); [togglePeek] gives the next peeking
 *   group: **one group at a time**, and tapping the peeking group's Eye masks it at once.
 * - Everything is masked again when the app goes to the background (or the screen is left / rotated), and whenever
 *   the pref changes (no peek outlives a switch flip). Peek state is never persisted.
 */
object HiddenAmounts {
    /** The visual mask for one amount. */
    const val TEXT = "$••••"
    /** The visual mask for a monthly amount ("$12,751/mo"). */
    const val PER_MONTH = "$••••/mo"
    /** What screen readers say instead of a masked amount. */
    const val SPOKEN = "hidden"
    /** How long a peek shows real amounts, before the platform's accessibility scaling. */
    const val PEEK_MILLIS = 5_000L
    /** The per-device preference key. */
    const val PREF_KEY = "hide_balances"
    /** Hide balances is off until turned on. */
    const val PREF_DEFAULT = false

    /**
     * How to map a group: real only when the pref is known to be off, or it's on and this group is peeking. A null
     * pref (not read yet) is hidden, even for a peeking group.
     */
    fun visibility(hideBalances: Boolean?, peeking: Boolean = false): AmountVisibility = when (hideBalances) {
        false -> AmountVisibility.Shown
        true -> if (peeking) AmountVisibility.Shown else AmountVisibility.Hidden
        null -> AmountVisibility.Hidden
    }

    /** The peeking group after tapping [group]'s Eye while [peeking] shows: the same group masks it, another replaces it. */
    fun <G> togglePeek(peeking: G?, group: G): G? = if (peeking == group) null else group
}

/** The amount's text, or the mask. */
internal inline fun AmountVisibility.text(real: () -> String): String = if (isHidden) HiddenAmounts.TEXT else real()

/** The amount's spoken text, or "hidden". */
internal inline fun AmountVisibility.spoken(real: () -> String): String = if (isHidden) HiddenAmounts.SPOKEN else real()
