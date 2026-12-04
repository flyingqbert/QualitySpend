package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.OverviewDisplay
import kotlin.test.Test
import kotlin.test.assertEquals

/** Overview's sentences (web Overview; iOS later). */
class OverviewDisplayTest {
    @Test fun `review card title and caption count`() {
        assertEquals("0 transactions need review", OverviewDisplay.reviewTitle(0))
        assertEquals("1 transaction needs review", OverviewDisplay.reviewTitle(1))
        assertEquals("6 transactions need review", OverviewDisplay.reviewTitle(6))
        assertEquals(OverviewDisplay.REVIEW_CAPTION, OverviewDisplay.reviewCaption(0))
        assertEquals("Confirm categories, including 1 uncategorized", OverviewDisplay.reviewCaption(1))
    }

    @Test fun `review row line`() {
        assertEquals("Suggested: Dining out · Fri, Nov 27", OverviewDisplay.reviewRowLine("Dining out", "Fri, Nov 27"))
        assertEquals("Uncategorized · Tue, Nov 24", OverviewDisplay.reviewRowLine(null, "Tue, Nov 24"))
    }

    @Test fun `confirm, re-auth and the Spent card`() {
        assertEquals("Confirm Chipotle as Dining out", OverviewDisplay.confirmA11y("Chipotle", "Dining out"))
        assertEquals("Chipotle confirmed as Dining out.", OverviewDisplay.confirmed("Chipotle", "Dining out"))
        assertEquals("Checking ••0000 needs re-auth", OverviewDisplay.reauthTitle("Checking ••0000"))
        assertEquals("78% of budget used, $615.63 left", OverviewDisplay.budgetBarState(78, "$615.63 left"))
    }

    @Test fun `sync result and error body`() {
        assertEquals("Up to date. No new transactions.", OverviewDisplay.syncResult(0))
        assertEquals("1 new transaction.", OverviewDisplay.syncResult(1))
        assertEquals("3 new transactions.", OverviewDisplay.syncResult(3))
        assertEquals("Check your connection and try again.", OverviewDisplay.loadErrorBody(AppError.Offline))
        assertEquals("Something went wrong on our end.", OverviewDisplay.loadErrorBody(AppError.Server("internal")))
        assertEquals(AppError.NotFound().readMessage, OverviewDisplay.loadErrorBody(AppError.NotFound()))
    }

    @Test fun `sync outcome across banks`() {
        val off = AppError.Offline.readMessage
        val none = emptyList<String>()
        assertEquals("3 new transactions.", OverviewDisplay.syncOutcome(3, listOf("BCU", "Checking"), none, null, none))
        assertEquals("Synced 3 new from BCU, but Checking failed: $off", OverviewDisplay.syncOutcome(3, listOf("BCU"), listOf("Checking"), off, none))
        assertEquals("Nothing new from BCU, but Checking and Amex failed: $off", OverviewDisplay.syncOutcome(0, listOf("BCU"), listOf("Checking", "Amex"), off, none))
        assertEquals(off, OverviewDisplay.syncOutcome(0, none, listOf("BCU", "Checking"), off, none))
        assertEquals("Up to date. No new transactions.", OverviewDisplay.syncOutcome(0, listOf("BCU"), none, null, listOf("Checking")))
        assertEquals("BCU needs reconnecting", OverviewDisplay.syncOutcome(0, none, none, null, listOf("BCU")))
        assertEquals("2 banks need reconnecting", OverviewDisplay.syncOutcome(0, none, none, null, listOf("BCU", "Checking")))
    }
}
