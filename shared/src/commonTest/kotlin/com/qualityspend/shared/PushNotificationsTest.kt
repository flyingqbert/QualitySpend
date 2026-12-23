package com.qualityspend.shared

import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.display.MuteRequest
import com.qualityspend.shared.display.NotificationAction
import com.qualityspend.shared.display.NotificationCopy
import com.qualityspend.shared.display.PushNotifications
import com.qualityspend.shared.repo.MuteRunner
import com.qualityspend.shared.repo.MuteStep
import com.qualityspend.shared.model.NotificationMutes
import com.qualityspend.shared.model.NotificationRoute
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Payload → notification (delivery.md §6.1), the recipient guard, and the mute flow's states (events.md §2.1). */
class PushNotificationsTest {
    private fun payload(type: PushType, extra: Map<String, String> = emptyMap()): PushPayload {
        val map = mapOf(
            "v" to "1", "type" to type.wire, "nid" to "nid-1", "to" to "row-1",
            "channel" to when (type) {
                PushType.Reauth -> "bank_stopped"
                PushType.Upcoming, PushType.UpcomingMany -> "upcoming"
                PushType.ReviewDigest -> "review"
                else -> "over_budget"
            },
            "title" to "Title", "body" to "Body", "publicTitle" to "Public", "sentAt" to "1797000000000",
        ) + extra
        return checkNotNull(PushPayload.parse(map))
    }

    @Test fun `over budget - its channel, tag, time, tap and the Mute action`() {
        val n = PushNotifications.fromPayload(payload(PushType.OverBudget, mapOf(
            "categoryId" to "c1", "categoryName" to "Groceries", "month" to "2026-12",
            "action" to "Mute Groceries for this month", "actionKind" to "mute",
        )))
        assertEquals("nid-1", n.tag)
        assertEquals("over_budget", n.channel)
        assertEquals(1_797_000_000_000, n.whenMs)
        assertEquals("Public", n.publicTitle)
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), n.tap)
        assertEquals(NotificationAction.Mute("Mute Groceries for this month", MuteRequest("nid-1", listOf("c1"), "2026-12", "Groceries")), n.action)
        assertTrue(n.autoCancel)
        assertFalse(n.silent)
    }

    @Test fun `combined over budget - Mute all every listed category, tap opens Budgets`() {
        val n = PushNotifications.fromPayload(payload(PushType.OverBudgetMany, mapOf(
            "categoryIds" to "c1,c2,c3", "month" to "2026-12", "action" to NotificationCopy.MUTE_ALL, "actionKind" to "mute_all",
        )))
        assertEquals(NotificationRoute.Budgets("2026-12"), n.tap)
        val mute = assertIs<NotificationAction.Mute>(n.action)
        assertEquals(listOf("c1", "c2", "c3"), mute.request.categoryIds)
        assertTrue(mute.request.many)
    }

    @Test fun `a mute without its ids or month has no action`() {
        assertNull(PushNotifications.fromPayload(payload(PushType.OverBudget, mapOf("actionKind" to "mute", "categoryId" to "c1"))).action)
        assertNull(PushNotifications.fromPayload(payload(PushType.OverBudgetMany, mapOf("actionKind" to "mute_all", "month" to "2026-12"))).action)
    }

    @Test fun `re-auth - the body opens Accounts, Fix connection opens it with the item`() {
        val n = PushNotifications.fromPayload(payload(PushType.Reauth, mapOf("itemId" to "i1", "action" to "Fix connection", "actionKind" to "fix")))
        assertEquals("bank_stopped", n.channel)
        assertEquals(NotificationRoute.Accounts(), n.tap)
        assertEquals(NotificationAction.Open("Fix connection", NotificationRoute.Accounts("i1")), n.action)
    }

    @Test fun `upcoming - one opens its series, several open the list with Inbox lines`() {
        assertEquals(NotificationRoute.Upcoming("s1"), PushNotifications.fromPayload(payload(PushType.Upcoming, mapOf("seriesId" to "s1"))).tap)
        val many = PushNotifications.fromPayload(payload(PushType.UpcomingMany, mapOf("lines" to """["A, $1.00, today","B, $2.00, Dec 16 to 19"]""")))
        assertEquals(NotificationRoute.Upcoming(), many.tap)
        assertEquals(listOf("A, $1.00, today", "B, $2.00, Dec 16 to 19"), many.lines)
        assertNull(many.action)
    }

    @Test fun `review digest - opens the newest purchase in review mode`() {
        val n = PushNotifications.fromPayload(payload(PushType.ReviewDigest, mapOf("transactionId" to "t1")))
        assertEquals("review", n.channel)
        assertEquals(NotificationRoute.Review("t1"), n.tap)
    }

    @Test fun `recipient guard - only this install's registered device row`() {
        val p = payload(PushType.ReviewDigest)
        assertTrue(PushNotifications.accept(p, "row-1"))
        assertFalse(PushNotifications.accept(p, "row-2"))
        assertFalse(PushNotifications.accept(p, null))
    }

    private val one = MuteRequest("nid-1", listOf("c1"), "2026-12", "Groceries")
    private val three = MuteRequest("nid-2", listOf("c1", "c2", "c3"), "2026-12")

    @Test fun `mute states replace the alert on its tag`() {
        val muting = PushNotifications.muting(one)
        assertEquals("Muting Groceries…", muting.title)
        assertEquals("nid-1", muting.tag)
        assertTrue(muting.silent)
        assertFalse(muting.autoCancel)
        assertNull(muting.action)
        assertEquals("Muting 3 categories…", PushNotifications.muting(three).title)
        assertEquals("Unmuting Groceries…", PushNotifications.unmuting(one).title)

        val done = PushNotifications.muteDone(one)
        assertEquals("Groceries muted for December", done.title)
        assertEquals("No more Groceries budget alerts this month.", done.body)
        assertEquals(PushNotifications.UNDO_TIMEOUT_MS, done.timeoutMs)
        assertEquals(NotificationAction.Undo("Undo", one), done.action)
        assertTrue(done.silent)
        assertEquals("3 categories muted for December", PushNotifications.muteDone(three).title)

        val failed = PushNotifications.muteFailed(one, AppError.Offline)
        assertEquals("Couldn't mute Groceries", failed.title)
        assertEquals(AppError.Offline.message, failed.body)
        assertEquals(NotificationRoute.CategoryMonth("c1", "2026-12"), failed.tap)
        assertEquals("Couldn't mute 3 categories", PushNotifications.muteFailed(three, AppError.Offline).title)
        assertEquals(NotificationRoute.Budgets("2026-12"), PushNotifications.muteFailed(three, AppError.Offline).tap)
        assertEquals(NotificationCopy.UNDO_FAILED, PushNotifications.undoFailed(one, AppError.Offline).title)
    }

    private class Api(var result: (String) -> ApiResult<Unit> = { ApiResult.Ok(Unit) }) {
        val calls = mutableListOf<String>()
        suspend fun set(id: String, month: String, muted: Boolean): ApiResult<Unit> {
            calls += "${if (muted) "PUT" else "DELETE"} $id $month"
            return result(id)
        }
    }

    private fun runner(api: Api, signedIn: Boolean = true, now: Long = 0) = MuteRunner(api::set, { signedIn }, { now })

    @Test fun `mute all mutes every category, then confirms with Undo`() = runTest {
        val api = Api()
        val step = runner(api).run(three, undo = false, tappedAt = 0)
        assertEquals(listOf("PUT c1 2026-12", "PUT c2 2026-12", "PUT c3 2026-12"), api.calls)
        assertEquals(MuteStep.Show(PushNotifications.muteDone(three)), step)
    }

    @Test fun `undo unmutes and removes the notification`() = runTest {
        val api = Api()
        assertEquals(MuteStep.Remove, runner(api).run(one, undo = true, tappedAt = 0))
        assertEquals(listOf("DELETE c1 2026-12"), api.calls)
    }

    @Test fun `offline retries inside the hour, then shows the save message`() = runTest {
        val api = Api { ApiResult.Err(AppError.Offline) }
        assertEquals(MuteStep.Retry, runner(api, now = NotificationMutes.RETRY_WINDOW_MS - 1).run(one, undo = false, tappedAt = 0))
        assertEquals(
            MuteStep.Show(PushNotifications.muteFailed(one, AppError.Offline)),
            runner(api, now = NotificationMutes.RETRY_WINDOW_MS).run(one, undo = false, tappedAt = 0),
        )
        assertEquals(
            MuteStep.Show(PushNotifications.undoFailed(one, AppError.Offline)),
            runner(api, now = NotificationMutes.RETRY_WINDOW_MS).run(one, undo = true, tappedAt = 0),
        )
    }

    @Test fun `a 4xx fails at once, and a closed month means there's nothing left to do`() = runTest {
        assertEquals(
            MuteStep.Show(PushNotifications.muteFailed(one, AppError.NotFound())),
            runner(Api { ApiResult.Err(AppError.NotFound()) }).run(one, undo = false, tappedAt = 0),
        )
        assertEquals(MuteStep.Remove, runner(Api { ApiResult.Err(AppError.Server("month_closed")) }).run(one, undo = true, tappedAt = 0))
    }

    @Test fun `signed out at run time - the notification goes and nothing is sent`() = runTest {
        val api = Api()
        assertEquals(MuteStep.Remove, runner(api, signedIn = false).run(one, undo = false, tappedAt = 0))
        assertTrue(api.calls.isEmpty())
    }

    @Test fun `a Mute all that fails partway retries every category, and an Undo meanwhile unmutes them all`() = runTest {
        var offline = true
        val api = Api { id -> if (id == "c2" && offline) ApiResult.Err(AppError.Offline) else ApiResult.Ok(Unit) }
        // c1 muted, c2 offline: stop there and retry the whole list (PUT is idempotent).
        assertEquals(MuteStep.Retry, runner(api).run(three, undo = false, tappedAt = 0))
        assertEquals(listOf("PUT c1 2026-12", "PUT c2 2026-12"), api.calls)
        // Undo tapped while it waits (WorkManager's REPLACE cancels the mute job): every category is unmuted.
        offline = false
        api.calls.clear()
        assertEquals(MuteStep.Remove, runner(api).run(three, undo = true, tappedAt = 0))
        assertEquals(listOf("DELETE c1 2026-12", "DELETE c2 2026-12", "DELETE c3 2026-12"), api.calls)
    }

    @Test fun `iOS mute request - from the routing keys of a budget alert only`() {
        fun route(type: PushType, extra: Map<String, String> = emptyMap()) =
            checkNotNull(PushPayload.parseRouting(mapOf("v" to "1", "type" to type.wire, "nid" to "nid-1", "to" to "row-1") + extra))
        val one = PushNotifications.muteRequest(route(PushType.OverBudget, mapOf("categoryId" to "groc", "categoryName" to "Groceries", "month" to "2026-12")))
        assertEquals(MuteRequest("nid-1", listOf("groc"), "2026-12", "Groceries"), one)
        assertEquals(listOf("dine"), PushNotifications.muteRequest(route(PushType.BudgetWarn, mapOf("categoryId" to "dine", "month" to "2026-12")))?.categoryIds)
        val many = PushNotifications.muteRequest(route(PushType.OverBudgetMany, mapOf("categoryIds" to "groc,dine", "month" to "2026-12")))
        assertEquals(MuteRequest("nid-1", listOf("groc", "dine"), "2026-12"), many)
        assertTrue(many!!.many)
        // Missing ids or month, or not a budget alert: no mute.
        assertNull(PushNotifications.muteRequest(route(PushType.OverBudget, mapOf("categoryId" to "groc"))))
        assertNull(PushNotifications.muteRequest(route(PushType.OverBudgetMany, mapOf("month" to "2026-12"))))
        assertNull(PushNotifications.muteRequest(route(PushType.Reauth, mapOf("itemId" to "item-1", "month" to "2026-12"))))
    }

    @Test fun `recipient guard - the same rule for a payload, a routing-only push and a recipient id`() {
        val route = checkNotNull(PushPayload.parseRouting(mapOf("v" to "1", "type" to "reauth", "nid" to "n", "to" to "row-1")))
        assertTrue(PushNotifications.accept(route, "row-1"))
        assertFalse(PushNotifications.accept(route, "row-2"))
        assertFalse(PushNotifications.accept(route, null))
        assertTrue(PushNotifications.accept("row-1", "row-1"))
        assertFalse(PushNotifications.accept(null as String?, "row-1"))
        assertFalse(PushNotifications.accept("row-1", null))
    }

    @Test fun `mute request codec - round trip, beside a route, and incomplete maps`() {
        val one = MuteRequest("nid-1", listOf("groc"), "2026-12", "Groceries")
        val all = MuteRequest("nid-2", listOf("a", "b"), "2026-12")
        assertEquals(one, MuteRequest.decode(one.encode()))
        assertEquals(all, MuteRequest.decode(all.encode()))
        assertEquals(one, MuteRequest.decode(one.encode() + NotificationRoute.CategoryMonth("groc", "2026-12").encode()))
        assertNull(MuteRequest.decode(one.encode() - "nid"))
        assertNull(MuteRequest.decode(one.encode() + ("categoryIds" to "")))
        assertNull(MuteRequest.decode(one.encode() - "month"))
    }
}
