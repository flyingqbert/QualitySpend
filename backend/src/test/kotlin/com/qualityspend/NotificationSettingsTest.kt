package com.qualityspend

import com.qualityspend.service.RecurringDetector
import com.qualityspend.service.UpcomingService
import com.qualityspend.service.rekeyMutedSeries
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.MergeCategoryRequest
import com.qualityspend.shared.api.MutedSeriesDto
import com.qualityspend.shared.api.NotificationSettingsDto
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.UpcomingListDto
import com.qualityspend.shared.api.UpdateCategoryRequest
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.RecordingHooks
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** design/push-notifications/events.md §5 (settings, mutes, off categories, muted series) and §3.4 (family). */
class NotificationSettingsTest {
    /** 03:00 UTC on Dec 1 is still Nov 30 in Chicago (the fallback zone) and already Dec 1 in Tokyo. */
    private val clock = TestClock().apply { set("2026-12-01T03:00:00Z") }
    private val hooks = RecordingHooks()

    private fun test(plaid: FakePlaid = FakePlaid(), block: suspend ApplicationTestBuilder.(Services) -> Unit) =
        apiTest(plaid, clock = clock, notificationHooks = hooks, block = block)

    private suspend fun HttpClient.settings(): NotificationSettingsDto = get("/v1/notifications/settings").body()
    private suspend fun HttpClient.patchSettings(u: NotificationSettingsUpdate): HttpResponse =
        patch("/v1/notifications/settings") { setBody(u) }
    private suspend fun HttpClient.categories(): List<CategoryDto> = get("/v1/categories?includeArchived=true").body()
    private suspend fun HttpClient.category(name: String = "Groceries"): String = categories().single { it.name == name }.id
    private suspend fun HttpResponse.code(): String = body<ErrorResponse>().code
    private suspend fun HttpResponse.field(): String? = body<ErrorResponse>().field

    private suspend fun ApplicationTestBuilder.joinFamily(owner: HttpClient, member: HttpClient, email: String) {
        val invite: CreatedInviteDto = owner.post("/v1/family/invites") { setBody(CreateInviteRequest(email)) }.body()
        assertEquals(HttpStatusCode.OK, member.post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
    }

    private fun personId(s: Services, user: String): UUID =
        s.db.txBlocking { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject("id", UUID::class.java) } }!!

    private fun count(s: Services, table: String, person: UUID): Int =
        s.db.txBlocking { one("SELECT count(*) AS n FROM $table WHERE person_id = ?", person) { it.getInt("n") } }!!

    @Test fun `a first read creates the defaults`() = test { s ->
        val matt = clientFor("matt")
        val got = matt.settings()
        assertEquals(
            NotificationSettingsDto(
                overBudgetEnabled = true, warnPercent = null, reauthEnabled = true, upcomingEnabled = true, upcomingDaysBefore = 2,
                upcomingMinCents = 2500, upcomingIncludeWeekly = false, upcomingTime = "09:00", reviewDigestEnabled = false,
                reviewDigestTime = "19:00", quietHoursEnabled = true, quietStart = "22:00", quietEnd = "07:00",
                offCategoryIds = emptyList(), mutesMonth = "2026-11", mutedCategoryIds = emptyList(), mutedSeries = emptyList(),
            ),
            got,
        )
        assertEquals(1, count(s, "notification_settings", personId(s, "matt")))
        // The shared defaults are the ones the server writes.
        assertEquals(NotificationSettingsRules.UPCOMING_MIN_CENTS_DEFAULT, got.upcomingMinCents)
        assertEquals(NotificationSettingsRules.QUIET_START_DEFAULT, got.quietStart)
        assertEquals(NotificationSettingsRules.UPCOMING_TIME_DEFAULT, got.upcomingTime)
    }

    @Test fun `the month follows the person's zone, else the owner's, else Chicago`() = test { s ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        assertEquals("2026-11", matt.settings().mutesMonth) // no zone yet: America/Chicago
        joinFamily(matt, kim, "kim@example.dev")
        matt.get("/v1/me") { header("X-Time-Zone", "Asia/Tokyo") }
        assertEquals("2026-12", matt.settings().mutesMonth)
        assertEquals("2026-12", kim.settings().mutesMonth) // no zone of her own: the owner's
        kim.get("/v1/me") { header("X-Time-Zone", "America/Los_Angeles") }
        assertEquals("2026-11", kim.settings().mutesMonth)
    }

    @Test fun `PATCH changes only what it sends, validates, and reports what turned on`() = test { s ->
        val matt = clientFor("matt")
        val r = matt.patchSettings(NotificationSettingsUpdate(warnPercent = 85, upcomingTime = "08:30", upcomingMinCents = 0))
        assertEquals(HttpStatusCode.OK, r.status)
        val got: NotificationSettingsDto = r.body()
        assertEquals(85, got.warnPercent)
        assertEquals("08:30", got.upcomingTime)
        assertEquals(0L, got.upcomingMinCents)
        assertEquals(matt.settings(), got)
        assertEquals(true, got.overBudgetEnabled)
        assertEquals("22:00", got.quietStart)
        assertEquals(listOf("enabled:budget_warn"), hooks.calls)

        // Raising the warning isn't a baseline; lowering it is. Turning things off isn't.
        matt.patchSettings(NotificationSettingsUpdate(warnPercent = 90, overBudgetEnabled = false, upcomingEnabled = false))
        matt.patchSettings(NotificationSettingsUpdate(warnPercent = 60, overBudgetEnabled = true, upcomingEnabled = true, reviewDigestEnabled = true))
        assertEquals("enabled:budget_warn,over_budget,review_digest,upcoming", hooks.calls.last())
        assertEquals(2, hooks.calls.size)

        assertNull(matt.patchSettings(NotificationSettingsUpdate(clearWarnPercent = true)).body<NotificationSettingsDto>().warnPercent)
        val bad = listOf(
            NotificationSettingsUpdate(warnPercent = 52) to "warnPercent",
            NotificationSettingsUpdate(warnPercent = 100) to "warnPercent",
            NotificationSettingsUpdate(warnPercent = 80, clearWarnPercent = true) to "warnPercent",
            NotificationSettingsUpdate(upcomingDaysBefore = 8) to "upcomingDaysBefore",
            NotificationSettingsUpdate(upcomingMinCents = 2499) to "upcomingMinCents",
            NotificationSettingsUpdate(upcomingTime = "08:15") to "upcomingTime",
            NotificationSettingsUpdate(reviewDigestTime = "24:00") to "reviewDigestTime",
            NotificationSettingsUpdate(quietStart = "7:00") to "quietStart",
            NotificationSettingsUpdate(quietEnd = "22:00") to "quietEnd", // same as the stored start
        )
        for ((u, field) in bad) {
            val e = matt.patchSettings(u)
            assertEquals(HttpStatusCode.BadRequest, e.status, "$u")
            assertEquals(field, e.field(), "$u")
        }
        assertEquals("08:30", matt.settings().upcomingTime) // nothing half-applied
    }

    @Test fun `reauthEnabled is the owner's only`() = test { s ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        joinFamily(matt, kim, "kim@example.dev")
        assertNull(kim.settings().reauthEnabled)
        val refused = kim.patchSettings(NotificationSettingsUpdate(reauthEnabled = true, upcomingDaysBefore = 3))
        assertEquals(HttpStatusCode.Forbidden, refused.status)
        assertEquals("owner_only", refused.code())
        assertEquals(2, kim.settings().upcomingDaysBefore)
        // Everything else is per person.
        assertEquals(HttpStatusCode.OK, kim.patchSettings(NotificationSettingsUpdate(upcomingDaysBefore = 3)).status)
        assertEquals(3, kim.settings().upcomingDaysBefore)
        assertEquals(2, matt.settings().upcomingDaysBefore)
        assertEquals(false, matt.patchSettings(NotificationSettingsUpdate(reauthEnabled = false)).body<NotificationSettingsDto>().reauthEnabled)
        assertTrue(hooks.calls.none { "reauth" in it })
        matt.patchSettings(NotificationSettingsUpdate(reauthEnabled = true))
        assertEquals("enabled:reauth", hooks.calls.last())
    }

    @Test fun `off categories are idempotent, owner-checked, kept when archived and cascade when merged away`() = test { s ->
        val matt = clientFor("matt")
        val ana = clientFor("ana")
        val groceries = matt.category()
        val dining = matt.category("Dining out")
        repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.put("/v1/notifications/off-categories/$groceries").status) }
        matt.put("/v1/notifications/off-categories/$dining")
        assertEquals(listOf(groceries, dining), matt.settings().offCategoryIds)
        repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/notifications/off-categories/$dining").status) }
        assertEquals(listOf(groceries), matt.settings().offCategoryIds)

        // Another family's category, or no id at all: 404 / 400, and nothing is written.
        assertEquals(HttpStatusCode.NotFound, ana.put("/v1/notifications/off-categories/$groceries").status)
        assertEquals(HttpStatusCode.NotFound, ana.delete("/v1/notifications/off-categories/$groceries").status)
        assertEquals(HttpStatusCode.NotFound, matt.put("/v1/notifications/off-categories/${UUID.randomUUID()}").status)
        assertEquals(HttpStatusCode.BadRequest, matt.put("/v1/notifications/off-categories/nope").status)
        assertEquals(emptyList(), ana.settings().offCategoryIds)

        // Archived: accepted, and the row stays.
        matt.patch("/v1/categories/$dining") { setBody(UpdateCategoryRequest(archived = true)) }
        assertEquals(HttpStatusCode.NoContent, matt.put("/v1/notifications/off-categories/$dining").status)
        assertEquals(setOf(groceries, dining), matt.settings().offCategoryIds.toSet())
        // Merged away: its rows cascade.
        matt.post("/v1/categories/$groceries/merge") { setBody(MergeCategoryRequest(matt.category("Household"))) }
        assertEquals(listOf(dining), matt.settings().offCategoryIds)
    }

    @Test fun `a mute takes this month, accepts last month as a no-op and closes older ones`() = test { s ->
        val matt = clientFor("matt")
        val ana = clientFor("ana")
        val groceries = matt.category()
        val mutes = "/v1/notifications/mutes/$groceries"
        // Chicago: it's still November.
        repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.put("$mutes/2026-11").status) }
        assertEquals(listOf(groceries), matt.settings().mutedCategoryIds)
        assertEquals(HttpStatusCode.NoContent, matt.put("$mutes/2026-10").status) // previous: accepted, nothing changes
        assertEquals(1, count(s, "notification_mutes", personId(s, "matt")))
        val closed = matt.put("$mutes/2026-09")
        assertEquals(HttpStatusCode.BadRequest, closed.status)
        assertEquals("month_closed", closed.code())
        assertEquals("bad_request", matt.put("$mutes/2026-12").code()) // not this month yet
        assertEquals(HttpStatusCode.BadRequest, matt.put("$mutes/2026-1").status)
        assertEquals(HttpStatusCode.NotFound, ana.put("$mutes/2026-11").status)
        assertEquals(HttpStatusCode.NotFound, ana.delete("$mutes/2026-11").status)

        // Unmute: previous month is a 204 that changes nothing, older is month_closed, current unmutes (twice is fine).
        assertEquals(HttpStatusCode.NoContent, matt.delete("$mutes/2026-10").status)
        assertEquals("month_closed", matt.delete("$mutes/2026-08").code())
        assertEquals(listOf(groceries), matt.settings().mutedCategoryIds)
        repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.delete("$mutes/2026-11").status) }
        assertEquals(emptyList(), matt.settings().mutedCategoryIds)

        // The month ends: November's mute is no longer shown, and now November is "last month".
        matt.put("$mutes/2026-11")
        clock.set("2026-12-02T12:00:00Z")
        val dec = matt.settings()
        assertEquals("2026-12", dec.mutesMonth)
        assertEquals(emptyList(), dec.mutedCategoryIds)
        assertEquals(HttpStatusCode.NoContent, matt.put("$mutes/2026-11").status)
        assertEquals(emptyList(), matt.settings().mutedCategoryIds)
    }

    @Test fun `series mutes map ids to merchant keys, 404 for other families, and survive a re-key`() {
        val plaid = FakePlaid().apply {
            page(added = listOf(9, 10, 11).map { m -> txn("nf-$m", "Netflix", 15.49, date = "2026-%02d-15".format(m)) })
        }
        test(plaid) { s ->
            val matt = clientFor("matt")
            val ana = clientFor("ana")
            val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
            matt.post("/v1/connections/${item.id}/sync")
            val id = matt.get("/v1/upcoming?today=2026-11-30").body<UpcomingListDto>().items.single().id
            val path = "/v1/notifications/muted-series/$id"

            repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.put(path).status) }
            assertEquals(listOf(MutedSeriesDto(id, "Netflix")), matt.settings().mutedSeries)
            val owner = personId(s, "matt")
            val key = s.db.txBlocking { one("SELECT merchant_key FROM notification_muted_series") { it.getString(1) } }
            assertEquals(RecurringDetector.merchantKey("Netflix"), key)
            assertEquals(id, UpcomingService.seriesId(owner, key!!))

            assertEquals(HttpStatusCode.NotFound, ana.put(path).status)
            assertEquals(HttpStatusCode.NoContent, ana.delete(path).status) // nothing of hers to undo
            assertEquals(HttpStatusCode.NotFound, matt.put("/v1/notifications/muted-series/s_AAAAAAAAAAAAAAAA").status)
            assertEquals(listOf(MutedSeriesDto(id, "Netflix")), matt.settings().mutedSeries)

            // A MERCHANT_KEY_VERSION bump re-keys the row instead of dropping it.
            s.db.txBlocking {
                update("UPDATE notification_muted_series SET merchant_key = 'old-key', key_version = 0")
                assertEquals(1, rekeyMutedSeries())
            }
            assertEquals(listOf(MutedSeriesDto(id, "Netflix")), matt.settings().mutedSeries)

            repeat(2) { assertEquals(HttpStatusCode.NoContent, matt.delete(path).status) }
            assertEquals(emptyList(), matt.settings().mutedSeries)
        }
    }

    @Test fun `joining resets the joiner's notifications, and leaving or removal resets the member's`() = test { s ->
        val matt = clientFor("matt")
        val kim = clientFor("kim")
        // Kim's own account: a changed setting, an off category, a mute and a log row.
        kim.patchSettings(NotificationSettingsUpdate(upcomingDaysBefore = 5))
        val kimId = personId(s, "kim")
        val own = kim.category()
        kim.put("/v1/notifications/off-categories/$own")
        kim.put("/v1/notifications/mutes/$own/2026-11")
        s.db.txBlocking {
            update("INSERT INTO notification_log (person_id, event, ref_id, period, status) VALUES (?, 'over_budget', ?, '2026-11', 'sent')", kimId, own)
        }
        joinFamily(matt, kim, "kim@example.dev")
        for (t in listOf("notification_off_categories", "notification_mutes", "notification_log")) assertEquals(0, count(s, t, kimId), t)
        assertEquals(2, kim.settings().upcomingDaysBefore)
        assertEquals("joined:$kimId", hooks.calls.last())

        // As a member she mutes the owner's things; leaving clears them and resets her settings.
        val groceries = matt.category()
        kim.put("/v1/notifications/off-categories/$groceries")
        kim.put("/v1/notifications/mutes/$groceries/2026-11")
        kim.patchSettings(NotificationSettingsUpdate(quietHoursEnabled = false))
        assertEquals(listOf(groceries), kim.settings().offCategoryIds)
        assertEquals(HttpStatusCode.NoContent, kim.post("/v1/family/leave").status)
        val after = kim.settings()
        assertEquals(true, after.quietHoursEnabled)
        assertEquals(true, after.reauthEnabled) // an owner again, of an empty account
        assertEquals(emptyList(), after.offCategoryIds)
        assertEquals(0, count(s, "notification_mutes", kimId))

        // Removal does the same.
        joinFamily(matt, kim, "kim@example.dev")
        kim.put("/v1/notifications/off-categories/$groceries")
        assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/family/members/$kimId").status)
        assertEquals(0, count(s, "notification_off_categories", kimId))
        // And so does the owner deleting their account.
        joinFamily(matt, kim, "kim@example.dev")
        kim.put("/v1/notifications/off-categories/$groceries")
        kim.patchSettings(NotificationSettingsUpdate(upcomingDaysBefore = 6))
        assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/me").status)
        assertEquals(0, count(s, "notification_off_categories", kimId))
        assertEquals(2, kim.settings().upcomingDaysBefore)
    }

    @Test fun `deleting the person deletes every notification row`() = test { s ->
        val matt = clientFor("matt")
        val groceries = matt.category()
        matt.put("/v1/notifications/off-categories/$groceries")
        matt.put("/v1/notifications/mutes/$groceries/2026-11")
        val id = personId(s, "matt")
        assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/me").status)
        for (t in listOf("notification_settings", "notification_off_categories", "notification_mutes")) assertEquals(0, count(s, t, id), t)
    }
}
