package com.qualityspend.shared

import com.qualityspend.shared.api.NotificationSettingsDto
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.PushTokenRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.model.NotificationSettingsRules
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Notification settings' shared rules (events.md §5) and their API calls (delivery.md §4). */
class NotificationSettingsTest {

    @Test fun `defaults and ranges`() {
        with(NotificationSettingsRules) {
            assertEquals(listOf(50, 55, 60, 65, 70, 75, 80, 85, 90, 95), warnRange.toList())
            assertTrue(WARN_PRESELECTED in warnRange)
            assertEquals(0..7, daysBeforeRange)
            assertTrue(UPCOMING_DAYS_BEFORE_DEFAULT in daysBeforeRange)
            assertEquals(listOf(0L, 1000L, 2500L, 5000L, 10000L, 25000L), upcomingMinChoices)
            assertEquals(2500L, UPCOMING_MIN_CENTS_DEFAULT) // "$25 or more" [M2]
            assertEquals(48, halfHourTimes.size)
            assertEquals(listOf("00:00", "00:30", "01:00"), halfHourTimes.take(3))
            assertEquals("23:30", halfHourTimes.last())
            listOf(UPCOMING_TIME_DEFAULT, REVIEW_DIGEST_TIME_DEFAULT, QUIET_START_DEFAULT, QUIET_END_DEFAULT).forEach { assertTrue(isHalfHour(it), it) }
            assertTrue(OVER_BUDGET_DEFAULT && REAUTH_DEFAULT && UPCOMING_DEFAULT && QUIET_HOURS_DEFAULT)
            assertTrue(!REVIEW_DIGEST_DEFAULT && !UPCOMING_INCLUDE_WEEKLY_DEFAULT)
        }
    }

    @Test fun `check names the first bad field`() {
        val check = NotificationSettingsRules::check
        assertNull(check(NotificationSettingsUpdate()))
        assertNull(check(NotificationSettingsUpdate(warnPercent = 95, upcomingDaysBefore = 0, upcomingMinCents = 0, upcomingTime = "23:30")))
        assertEquals("warnPercent", check(NotificationSettingsUpdate(warnPercent = 45))?.first)
        assertEquals("warnPercent", check(NotificationSettingsUpdate(warnPercent = 81))?.first)
        assertEquals("upcomingDaysBefore", check(NotificationSettingsUpdate(upcomingDaysBefore = -1))?.first)
        assertEquals("upcomingMinCents", check(NotificationSettingsUpdate(upcomingMinCents = 2499))?.first)
        assertEquals("upcomingTime", check(NotificationSettingsUpdate(upcomingTime = "9:00"))?.first)
        assertEquals("reviewDigestTime", check(NotificationSettingsUpdate(reviewDigestTime = "19:15"))?.first)
        assertEquals("quietStart", check(NotificationSettingsUpdate(quietStart = "24:00"))?.first)
        assertEquals("quietEnd", check(NotificationSettingsUpdate(quietEnd = "07:00:00"))?.first)
        assertNull(NotificationSettingsRules.quietHoursProblem("22:00", "07:00"))
        assertTrue(NotificationSettingsRules.quietHoursProblem("22:00", "22:00") != null)
    }

    private val sample = NotificationSettingsDto(
        overBudgetEnabled = true, warnPercent = null, reauthEnabled = true, upcomingEnabled = true, upcomingDaysBefore = 2,
        upcomingMinCents = 2500, upcomingIncludeWeekly = false, upcomingTime = "09:00", reviewDigestEnabled = false,
        reviewDigestTime = "19:00", quietHoursEnabled = true, quietStart = "22:00", quietEnd = "07:00",
        offCategoryIds = emptyList(), mutesMonth = "2026-12", mutedCategoryIds = emptyList(), mutedSeries = emptyList(),
    )

    @Test fun `the API calls use the right methods and paths`() = runTest {
        val server = FakeServer()
        val noContent = listOf(
            "POST /v1/devices/push-token", "DELETE /v1/devices/push-token",
            "PUT /v1/notifications/off-categories/c1", "DELETE /v1/notifications/off-categories/c1",
            "PUT /v1/notifications/muted-series/s_abc", "DELETE /v1/notifications/muted-series/s_abc",
            "PUT /v1/notifications/mutes/c1/2026-12", "DELETE /v1/notifications/mutes/c1/2026-12",
        )
        noContent.forEach { route -> server.on(route) { ok("", HttpStatusCode.NoContent) } }
        server.on("GET /v1/notifications/settings") { ok(json(sample)) }
        server.on("PATCH /v1/notifications/settings") { ok(json(sample.copy(warnPercent = 80))) }
        val api = testApi(server)

        assertEquals(ApiResult.Ok(Unit), api.registerPushToken("tok"))
        assertEquals(ApiResult.Ok(Unit), api.clearPushToken())
        assertEquals(ApiResult.Ok(Unit), api.setCategoryAlertsOff("c1", off = true))
        assertEquals(ApiResult.Ok(Unit), api.setCategoryAlertsOff("c1", off = false))
        assertEquals(ApiResult.Ok(Unit), api.setSeriesMuted("s_abc", muted = true))
        assertEquals(ApiResult.Ok(Unit), api.setSeriesMuted("s_abc", muted = false))
        assertEquals(ApiResult.Ok(Unit), api.setCategoryMuted("c1", "2026-12", muted = true))
        assertEquals(ApiResult.Ok(Unit), api.setCategoryMuted("c1", "2026-12", muted = false))
        assertEquals(ApiResult.Ok(sample), api.notificationSettings())
        assertEquals(80, (api.updateNotificationSettings(NotificationSettingsUpdate(warnPercent = 80)) as ApiResult.Ok).value.warnPercent)

        assertEquals(noContent + listOf("GET /v1/notifications/settings", "PATCH /v1/notifications/settings"), server.requests.map { "${it.method.value} ${it.url.encodedPath}" })
        assertEquals("""{"token":"tok"}""", server.bodyOf(server.requests[0]))
        assertTrue(""""warnPercent":80""" in server.bodyOf(server.requests.last()))
        assertEquals(PushTokenRequest("tok"), com.qualityspend.shared.api.QualitySpendJson.decodeFromString(PushTokenRequest.serializer(), server.bodyOf(server.requests[0])))
    }

    @Test fun `a member changing bank alerts is OwnerOnly`() = runTest {
        val server = FakeServer()
        server.on("PATCH /v1/notifications/settings") { error(HttpStatusCode.Forbidden, "owner_only", "Only the family's owner can do this") }
        val e = (testApi(server).updateNotificationSettings(NotificationSettingsUpdate(reauthEnabled = true)) as ApiResult.Err).error
        assertIs<AppError.OwnerOnly>(e)
    }
}
