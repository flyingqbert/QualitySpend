package com.qualityspend.shared

import com.qualityspend.shared.display.ReviewDisplay
import com.qualityspend.shared.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals

/** The review queue's words (web Review; iOS later). */
class ReviewDisplayTest {
    @Test fun `queue header and position`() {
        assertEquals("6 to review", ReviewDisplay.queueCount(6))
        assertEquals("Nothing to review", ReviewDisplay.queueCount(0))
        assertEquals("1 of 6", ReviewDisplay.position(0, 6))
    }

    @Test fun `next line counts the items after the open one`() {
        assertEquals("Next: Amazon, $34.99 · 5 more to review", ReviewDisplay.nextLine("Amazon", Money(3499), 5))
        assertEquals(ReviewDisplay.LAST_ONE, ReviewDisplay.nextLine(null, null, 0))
    }

    @Test fun `announcement after Mark reviewed`() {
        assertEquals(
            "Filed Chipotle as Dining out. Next: Amazon, $34.99. 4 left.",
            ReviewDisplay.reviewedAnnouncement("Chipotle", "Dining out", "Amazon", Money(3499), 4),
        )
        assertEquals(
            "Marked Target reviewed. Next: Speedway, $38.10. Last one.",
            ReviewDisplay.reviewedAnnouncement("Target", null, "Speedway", Money(3810), 0),
        )
        assertEquals(
            "Filed Barnes & Noble as Kids & school. All caught up.",
            ReviewDisplay.reviewedAnnouncement("Barnes & Noble", "Kids & school", null, null, 0),
        )
    }

    @Test fun `suggestion and confirm`() {
        assertEquals("Suggested: Dining out", ReviewDisplay.suggestion("Dining out"))
        assertEquals("Confirm Dining out", ReviewDisplay.confirmLabel("Dining out"))
    }
}
