package com.qualityspend.shared.display

/**
 * What the app shell can put up by itself, highest first (design/onboarding/plan.md §1.4). One at a time: a lower one
 * waits until everything above it has closed; nothing is stacked on another sheet.
 */
enum class ShellSheet {
    /** A push-notification tap (`NotificationRoute`) navigates first. */
    NotificationRoute,
    /** Re-auth / Fix connection (`NotificationRoute.Accounts(fixConnectionId)`, Plaid Link update mode) and its sheets. */
    Reauth,
    /** `/join?code=` → `JoinFamilySheet`. Getting started reads the role again after it (a new member gets the member pages). */
    JoinFamily,
    /** Getting started ([com.qualityspend.shared.model.Me.GUIDE_WELCOME] / `welcome_web`). */
    Welcome,
    /** Bills' first-visit "How to use Bills". */
    BillsGuide,
}

object ShellSheetOrder {
    /** Highest first. */
    val order: List<ShellSheet> = ShellSheet.entries

    /**
     * [sheet] must wait: something above it is open or waiting ([busy]), or, for [ShellSheet.Welcome], this run started
     * from a notification tap or went through a re-auth flow ([thisRun]): the person came to act, so the welcome opens on
     * the next plain start instead. Pass the result as `welcomeDue`'s `shellBusy`.
     */
    fun blocks(sheet: ShellSheet, busy: Set<ShellSheet>, thisRun: Set<ShellSheet> = emptySet()): Boolean =
        (sheet == ShellSheet.Welcome && welcomeSkippedThisRun(thisRun)) ||
            busy.any { it.ordinal < sheet.ordinal && !(it == ShellSheet.Welcome && welcomeSkippedThisRun(thisRun)) }

    /** Of the sheets [waiting], the one to show now; null while one is [open] or every waiting one is blocked. */
    fun next(open: ShellSheet?, waiting: Set<ShellSheet>, thisRun: Set<ShellSheet> = emptySet()): ShellSheet? {
        if (open != null) return null
        return order.firstOrNull { it in waiting && !blocks(it, waiting, thisRun) }
    }

    /** A run that started from a notification tap or went through re-auth doesn't show Getting started (it waits, not waits on). */
    private fun welcomeSkippedThisRun(thisRun: Set<ShellSheet>) = ShellSheet.NotificationRoute in thisRun || ShellSheet.Reauth in thisRun
}
