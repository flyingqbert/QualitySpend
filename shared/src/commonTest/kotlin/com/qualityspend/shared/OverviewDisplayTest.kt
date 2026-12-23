package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.OverviewDisplay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Overview's sentences (web Overview; iOS later). */
class OverviewDisplayTest {
    @Test fun `review title counts`() {
        assertEquals("1 transaction needs review", OverviewDisplay.reviewTitle(1))
        assertEquals("6 transactions need review", OverviewDisplay.reviewTitle(6))
    }

    @Test fun `spent card link needs review`() {
        val one = OverviewDisplay.spentCardLink(needsReviewCount = 1, isCurrentMonth = true)!!
        assertEquals("1 transaction needs review", one.label)
        assertEquals("1 transaction needs review. Show it in Transactions", one.accessibilityLabel)
        assertEquals(true, one.opensReview)
        assertEquals(1, one.reviewCount)
        val many = OverviewDisplay.spentCardLink(needsReviewCount = 3, isCurrentMonth = false)!!
        assertEquals("3 transactions need review", many.label)
        assertEquals("3 transactions need review. Show them in Transactions", many.accessibilityLabel)
        assertEquals(true, many.opensReview)
    }

    @Test fun `spent card link with nothing to review`() {
        val recent = OverviewDisplay.spentCardLink(needsReviewCount = 0, isCurrentMonth = true)!!
        assertEquals(OverviewDisplay.RECENT, recent.label)
        assertEquals(OverviewDisplay.RECENT, recent.accessibilityLabel)
        assertEquals(false, recent.opensReview)
        assertNull(OverviewDisplay.spentCardLink(needsReviewCount = 0, isCurrentMonth = false))
    }

    @Test fun `re-auth and the Spent card`() {
        assertEquals("Checking ••0000 needs re-auth", OverviewDisplay.reauthTitle("Checking ••0000"))
        assertEquals("78% of budget used, $615.63 left", OverviewDisplay.budgetBarState(78, "$615.63 left"))
    }

    @Test fun `sync result and error body`() {
        assertEquals("Up to date. No new transactions.", OverviewDisplay.syncResult(0))
        assertEquals("1 new transaction.", OverviewDisplay.syncResult(1))
        assertEquals("3 new transactions.", OverviewDisplay.syncResult(3))
        assertEquals(OverviewDisplay.SYNC_CHECKING_BANK, OverviewDisplay.syncResult(0, refreshing = true))
        assertEquals("2 new transactions.", OverviewDisplay.syncResult(2, refreshing = true))
        assertEquals(OverviewDisplay.SYNC_CHECKING_BANK, OverviewDisplay.syncOutcome(0, listOf("BCU"), emptyList(), null, emptyList(), refreshing = true))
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
