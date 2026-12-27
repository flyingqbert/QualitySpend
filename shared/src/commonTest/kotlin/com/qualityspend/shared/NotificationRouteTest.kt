package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.model.NotificationMutes
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushRoute
import com.qualityspend.shared.model.PushType
import com.qualityspend.shared.model.route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Notification taps → destinations (events.md §2, §9), and the mute calls' retry rules. */
class NotificationRouteTest {
    private fun r(type: PushType, categoryId: String? = null, month: String? = null, itemId: String? = null, seriesId: String? = null, transactionId: String? = null) =
        PushRoute(type, nid = "n", to = "d", categoryId = categoryId, month = month, itemId = itemId, seriesId = seriesId, transactionId = transactionId)

    @Test fun tapsOpenTheRightScreen() {
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), NotificationRoute.tap(r(PushType.OverBudget, "c1", "2026-12")))
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), NotificationRoute.tap(r(PushType.BudgetWarn, "c1", "2026-12")))
        assertEquals(NotificationRoute.Budgets("2026-12"), NotificationRoute.tap(r(PushType.OverBudget, month = "2026-12")))
        assertEquals(NotificationRoute.Budgets("2026-12"), NotificationRoute.tap(r(PushType.OverBudgetMany, month = "2026-12")))
        // The body never launches Link; only the action does.
        assertEquals(NotificationRoute.Accounts(), NotificationRoute.tap(r(PushType.Reauth, itemId = "i1")))
        assertEquals(NotificationRoute.Upcoming("s1"), NotificationRoute.tap(r(PushType.Upcoming, seriesId = "s1")))
        assertEquals(NotificationRoute.Upcoming(), NotificationRoute.tap(r(PushType.UpcomingMany, seriesId = "s1")))
        assertEquals(NotificationRoute.Review("t1"), NotificationRoute.tap(r(PushType.ReviewDigest, transactionId = "t1")))
        assertEquals(NotificationRoute.Review(), NotificationRoute.tap(r(PushType.ReviewDigest)))
        // E5 / E6: Accounts, scrolled to that account's row (never a sheet), for owner and member alike.
        val near = PushRoute(PushType.CreditLimit, nid = "n", to = "d", accountId = "a1")
        assertEquals(NotificationRoute.Accounts(accountId = "a1"), NotificationRoute.tap(near))
        assertEquals(NotificationRoute.Accounts(accountId = "a2"), NotificationRoute.tap(PushRoute(PushType.LowBalance, nid = "n", to = "d", accountId = "a2")))
        assertNull(NotificationRoute.fix(near))
    }

    @Test fun fixConnectionCarriesTheItem() {
        assertEquals(NotificationRoute.Accounts("i1"), NotificationRoute.fix(r(PushType.Reauth, itemId = "i1")))
        assertNull(NotificationRoute.fix(r(PushType.Reauth)))
        assertNull(NotificationRoute.fix(r(PushType.OverBudget, itemId = "i1")))
    }

    @Test fun muteFailureOpensTheCategoryOrBudgets() {
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), NotificationRoute.muteFailed(listOf("c1"), "2026-12"))
        assertEquals(NotificationRoute.Budgets("2026-12"), NotificationRoute.muteFailed(listOf("c1", "c2"), "2026-12"))
    }

    @Test fun encodeRoundTrips() {
        listOf(
            NotificationRoute.CategoryMonth("c1", "2026-12"), NotificationRoute.Budgets(), NotificationRoute.Budgets("2026-11"),
            NotificationRoute.Accounts(), NotificationRoute.Accounts("i1"), NotificationRoute.Upcoming(), NotificationRoute.Upcoming("s1"),
            NotificationRoute.Review(), NotificationRoute.Review("t1"), NotificationRoute.Accounts(accountId = "a1"),
            NotificationRoute.Accounts("i1", "a1"),
        ).forEach { assertEquals(it, NotificationRoute.decode(it.encode())) }
        assertNull(NotificationRoute.decode(emptyMap()))
        assertNull(NotificationRoute.decode(mapOf(NotificationRoute.KIND to "bogus")))
    }

    @Test fun payloadRouteMatchesParseRouting() {
        val p = PushPayload(
            type = PushType.OverBudget, nid = "n", to = "d", channel = "over_budget", title = "t", body = "b", publicTitle = "p",
            categoryId = "c1", categoryName = "Groceries", month = "2026-12", sentAt = 1,
        )
        assertEquals(PushPayload.parseRouting(p.build()), p.route())
    }

    @Test fun muteRetries() {
        assertTrue(NotificationMutes.retryable(AppError.Offline))
        assertTrue(NotificationMutes.retryable(AppError.Server("http_503")))
        assertFalse(NotificationMutes.retryable(AppError.Server("http_400")))
        assertFalse(NotificationMutes.retryable(AppError.Server("month_closed")))
        assertFalse(NotificationMutes.retryable(AppError.NotFound()))
        assertFalse(NotificationMutes.retryable(AppError.Unauthorized))
        assertTrue(NotificationMutes.alreadyEnded(AppError.Server("month_closed")))
        assertFalse(NotificationMutes.alreadyEnded(AppError.Offline))
    }

    @Test fun tapCopy() {
        assertEquals("BCU is connected again.", NotificationCopy.reconnected("BCU"))
        assertEquals("Netflix isn't coming up anymore.", NotificationCopy.seriesGone("Netflix"))
        assertEquals("That charge isn't coming up anymore.", NotificationCopy.seriesGone(null))
        assertEquals("Unmuting 3 categories…", NotificationCopy.unmutingAll(3))
        assertEquals(PushPayload.CHANNELS, NotificationCopy.channelDescriptions.keys)
        assertEquals(PushPayload.CHANNELS, NotificationCopy.channelNames.keys)
    }
}
