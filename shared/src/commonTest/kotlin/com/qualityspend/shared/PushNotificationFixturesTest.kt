package com.qualityspend.shared

import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationAction
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.NotificationText
import com.qualityspend.shared.display.PostedNotification
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.shared.model.UpcomingDateKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Fixtures: one payload per event type, built the way the server builds it (shared copy → [PushPayload.build]), sent
 * through the FCM data map and [PushPayload.parse], then [PushNotifications.fromPayload]: the whole Android path.
 */
class PushNotificationFixturesTest {
    private val month = YearMonth(2026, 12)
    private val today = LocalDate(2026, 12, 15)
    private val sentAt = 1_797_000_000_000

    private fun roundTrip(p: PushPayload) = PushNotifications.fromPayload(PushPayload.parse(p.build())!!)

    private fun payload(type: PushType, nid: String, channel: String, t: NotificationText, actionKind: PushActionKind? = null, f: (PushPayload) -> PushPayload = { it }) =
        f(PushPayload(
            type = type, nid = nid, to = "row-1", channel = channel, title = t.title, body = t.body, publicTitle = t.publicTitle,
            publicBody = t.publicBody, lines = t.lines, action = t.action, actionKind = actionKind, sentAt = sentAt,
        ))

    private fun expected(nid: String, channel: String, t: NotificationText, tap: NotificationRoute, action: NotificationAction? = null) = PostedNotification(
        tag = nid, channel = channel, title = t.title, body = t.body, publicTitle = t.publicTitle, publicBody = t.publicBody,
        lines = t.lines, whenMs = sentAt, tap = tap, action = action,
    )

    @Test fun `over budget`() {
        val t = NotificationCopy.overBudget("Groceries", 64_218, 60_000, month)
        val n = roundTrip(payload(PushType.OverBudget, "n1", "over_budget", t, PushActionKind.Mute) { it.copy(categoryId = "c1", categoryName = "Groceries", month = "2026-12") })
        assertEquals(expected("n1", "over_budget", t, NotificationRoute.CategoryMonth("c1", "2026-12"),
            NotificationAction.Mute("Mute Groceries for this month", MuteRequest("n1", listOf("c1"), "2026-12", "Groceries"))), n)
        assertEquals("Groceries is over by $42.18", n.title)
    }

    @Test fun `budget warning, with a long name's short label`() {
        val t = NotificationCopy.budgetWarn("Kids activities and camps", 82, 10_840, month, today)
        val n = roundTrip(payload(PushType.BudgetWarn, "n2", "over_budget", t, PushActionKind.Mute) { it.copy(categoryId = "c9", categoryName = "Kids activities and camps", month = "2026-12") })
        assertEquals(expected("n2", "over_budget", t, NotificationRoute.CategoryMonth("c9", "2026-12"),
            NotificationAction.Mute(NotificationCopy.MUTE_SHORT, MuteRequest("n2", listOf("c9"), "2026-12", "Kids activities and camps"))), n)
    }

    @Test fun `over budget, several`() {
        val t = NotificationCopy.budgetMany(listOf("Groceries", "Dining out", "Gas"), anyWarn = false)
        val n = roundTrip(payload(PushType.OverBudgetMany, "n3", "over_budget", t, PushActionKind.MuteAll) { it.copy(categoryIds = listOf("c1", "c2", "c3"), month = "2026-12") })
        assertEquals(expected("n3", "over_budget", t, NotificationRoute.Budgets("2026-12"),
            NotificationAction.Mute(NotificationCopy.MUTE_ALL, MuteRequest("n3", listOf("c1", "c2", "c3"), "2026-12"))), n)
    }

    @Test fun `re-auth, now and soon`() {
        val now = NotificationCopy.reauth("BCU", null, soon = false)
        assertEquals(
            expected("n4", "bank_stopped", now, NotificationRoute.Accounts(), NotificationAction.Open(NotificationCopy.FIX_CONNECTION, NotificationRoute.Accounts("i1"))),
            roundTrip(payload(PushType.Reauth, "n4", "bank_stopped", now, PushActionKind.Fix) { it.copy(itemId = "i1") }),
        )
        val soon = NotificationCopy.reauth("BCU", NotificationCopy.endingIn("4417", card = true), soon = true)
        val n = roundTrip(payload(PushType.Reauth, "n5", "bank_soon", soon, PushActionKind.Fix) { it.copy(itemId = "i2") })
        assertEquals("bank_soon", n.channel)
        assertEquals("A bank needs re-auth.", n.publicBody)
    }

    @Test fun `upcoming, one and several`() {
        val one = NotificationCopy.upcoming(listOf(NotificationCopy.UpcomingEntry("Netflix", 1_549, false, UpcomingDateKind.Single, LocalDate(2026, 12, 17), null, null)), today)
        assertEquals(expected("n6", "upcoming", one, NotificationRoute.Upcoming("s1")),
            roundTrip(payload(PushType.Upcoming, "n6", "upcoming", one) { it.copy(seriesId = "s1") }))
        val many = NotificationCopy.upcoming(listOf(
            NotificationCopy.UpcomingEntry("Xcel Energy", 8_400, true, UpcomingDateKind.Range, null, LocalDate(2026, 12, 16), LocalDate(2026, 12, 19)),
            NotificationCopy.UpcomingEntry("Netflix", 1_549, false, UpcomingDateKind.Single, LocalDate(2026, 12, 17), null, null),
        ), today)
        val n = roundTrip(payload(PushType.UpcomingMany, "n7", "upcoming", many))
        assertEquals(expected("n7", "upcoming", many, NotificationRoute.Upcoming()), n)
        assertEquals(listOf("Xcel Energy, about $84.00, Dec 16 to 19", "Netflix, $15.49, Thursday, Dec 17"), n.lines)
    }

    @Test fun `review digest`() {
        val t = NotificationCopy.reviewDigest(5, listOf(NotificationCopy.ReviewEntry("Trader Joe's", 4_218), NotificationCopy.ReviewEntry("Shell", 3_800)))
        assertEquals(expected("n8", "review", t, NotificationRoute.Review("t1")),
            roundTrip(payload(PushType.ReviewDigest, "n8", "review", t) { it.copy(transactionId = "t1") }))
    }
}
