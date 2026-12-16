package com.qualityspend

import com.qualityspend.service.SpendingKey
import com.qualityspend.service.notify.Claim
import com.qualityspend.service.notify.EventFamily
import com.qualityspend.service.notify.PushTimings
import com.qualityspend.service.notify.SendOutcome
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.PushTokenRequest
import com.qualityspend.shared.api.RuleRequest
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.api.UpcomingListDto
import com.qualityspend.shared.api.UpdateCategoryRequest
import com.qualityspend.shared.model.PushActionKind
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.RecordingPushSender
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.txn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.time.YearMonth
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Push notifications N1b (design/push-notifications/events.md §11, delivery.md §9): the evaluator, the log's claim /
 * fence / reclaim, quiet hours, the tick and the sender pipeline, over the real app with a fake Plaid and a
 * [RecordingPushSender]. Nobody sends `X-Time-Zone`, so everyone is in the fallback zone, America/Chicago (UTC−6).
 */
class NotificationPipelineTest {
    /** Noon in Chicago, Wednesday Dec 16 2026. */
    private val clock = TestClock().apply { set("2026-12-16T18:00:00Z") }
    private val sender = RecordingPushSender()
    private val plaid = FakePlaid()

    private fun test(timings: PushTimings = PushTimings(), block: suspend ApplicationTestBuilder.(Services) -> Unit) =
        apiTest(plaid, clock = clock, pushSender = sender, pushTimings = timings, block = block)

    private class Family(val matt: HttpClient, val item: String, val groceries: String, val dining: String, val household: String, val mattId: UUID)

    private fun grocery(id: String, dollars: Double, date: String = "2026-12-10") =
        txn(id, "Trader Joe's", dollars, date = date, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_GROCERIES")
    private fun dining(id: String, dollars: Double, date: String = "2026-12-10") =
        txn(id, "Chipotle", dollars, date = date, primary = "FOOD_AND_DRINK", detailed = "FOOD_AND_DRINK_RESTAURANT")

    private fun personId(s: Services, user: String): UUID =
        s.db.txBlocking { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject("id", UUID::class.java) } }!!

    /**
     * Matt, linked, with Groceries at $600 and Dining out at $300 a month, the bank's history already imported (a
     * November purchase), and one phone registered for push. Nothing sent yet.
     */
    private suspend fun ApplicationTestBuilder.family(s: Services, register: Boolean = true): Family {
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val cats: List<CategoryDto> = matt.get("/v1/categories").body()
        fun id(name: String) = cats.single { it.name == name }.id
        matt.patch("/v1/categories/${id("Groceries")}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 60000)) }
        matt.patch("/v1/categories/${id("Dining out")}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 30000)) }
        matt.patch("/v1/categories/${id("Household")}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 10000)) }
        plaid.page(added = listOf(grocery("h1", 5.0, date = "2026-11-02")))
        assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/${item.id}/sync").status)
        if (register) matt.register("tok-matt")
        sender.clear()
        return Family(matt, item.id, id("Groceries"), id("Dining out"), id("Household"), personId(s, "matt"))
    }

    private suspend fun HttpClient.register(token: String) =
        assertEquals(HttpStatusCode.NoContent, post("/v1/devices/push-token") { setBody(PushTokenRequest(token)) }.status)

    private suspend fun Family.sync() = assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/$item/sync").status)

    private suspend fun ApplicationTestBuilder.join(owner: HttpClient, member: String): HttpClient {
        val client = clientFor(member)
        val invite: CreatedInviteDto = owner.post("/v1/family/invites") { setBody(CreateInviteRequest("$member@example.dev")) }.body()
        assertEquals(HttpStatusCode.OK, client.post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
        return client
    }

    private suspend fun HttpClient.txns(): List<TransactionDto> = get("/v1/transactions?limit=200").body<TransactionPage>().items

    private data class Row(val event: String, val ref: String, val period: String, val status: String, val attempts: Int, val delivered: Int?, val error: String?, val sendAfter: Instant?)

    private fun rows(s: Services, person: UUID, event: String? = null): List<Row> = s.db.txBlocking {
        query(
            """SELECT event, ref_id, period, status, attempts, delivered_to, last_error, send_after FROM notification_log
               WHERE person_id = ? AND (?::text IS NULL OR event = ?) ORDER BY event, ref_id""",
            person, event, event,
        ) {
            Row(
                it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5),
                it.getObject(6)?.let { v -> (v as Number).toInt() }, it.getString(7), it.getTimestamp(8)?.toInstant(),
            )
        }
    }

    private suspend fun tick(s: Services) = s.push!!.tick.run()

    // ---------- E1

    @Test fun `a sync that pushes a category over sends one alert, and re-runs and later purchases send nothing`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 642.18)))
        f.sync()
        assertEquals(listOf("Groceries is over by $42.18"), sender.titles())
        val p = sender.sent.single().payload
        assertEquals(PushType.OverBudget, p.type)
        assertEquals("$642.18 spent of $600.00 in December.", p.body)
        assertEquals("over_budget", p.channel)
        assertEquals("Over budget", p.publicTitle)
        assertEquals("Mute Groceries for this month", p.action)
        assertEquals(PushActionKind.Mute, p.actionKind)
        assertEquals(f.groceries, p.categoryId)
        assertEquals("2026-12", p.month)
        assertEquals(s.db.txBlocking { one("SELECT id FROM devices WHERE push_token = 'tok-matt'") { it.getObject(1).toString() } }, p.to)
        assertTrue(sender.sent.single().message.highPriority)
        // Only allowlisted keys, and the payload parses back.
        assertTrue(PushPayload.KEYS.containsAll(p.build().keys))
        assertEquals(p, PushPayload.parse(p.build()))
        assertEquals(listOf(Row("over_budget", f.groceries, "2026-12", "sent", 1, 1, null, null)), rows(s, f.mattId))

        plaid.page(modified = listOf(grocery("g1", 642.18)))
        f.sync()
        plaid.page(added = listOf(grocery("g2", 10.0)))
        f.sync()
        assertEquals(1, sender.sent.size)
    }

    @Test fun `going back under and over again after a send sends nothing`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 642.18)))
        f.sync()
        val g1 = f.matt.txns().single { it.amountCents == 64218L }.id
        f.matt.patch("/v1/transactions/$g1") { setBody(TransactionUpdate(excluded = true)) }
        plaid.page(added = listOf(grocery("g3", 650.0)))
        f.sync()
        assertEquals(1, sender.sent.size)
    }

    @Test fun `the warning, then over, are two alerts, and crossing both at once sends only over`() = test { s ->
        val f = family(s)
        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(warnPercent = 80)) }
        plaid.page(added = listOf(dining("d1", 250.0)))
        f.sync()
        assertEquals(listOf("Dining out is at 83% of its budget"), sender.titles())
        assertEquals("$50.00 left for December, 15 days to go.", sender.sent.single().payload.body)
        assertEquals(PushType.BudgetWarn, sender.sent.single().payload.type)
        plaid.page(added = listOf(dining("d2", 60.0)))
        f.sync()
        assertEquals("Dining out is over by $10.00", sender.titles().last())

        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        assertEquals(listOf("Groceries is over by $100.00"), sender.titles().drop(2))
        val groceries = rows(s, f.mattId).filter { it.ref == f.groceries }.associate { it.event to it.status }
        assertEquals(mapOf("budget_warn" to "silent", "over_budget" to "sent"), groceries)
    }

    @Test fun `the person who made the change is not told but everyone else is, for edits, bulk, rules and syncs`() = test { s ->
        val f = family(s)
        val kim = join(f.matt, "kim")
        kim.register("tok-kim")
        val kimId = personId(s, "kim")
        plaid.page(added = listOf(dining("d1", 590.0), grocery("g1", 50.0), txn("sh", "Shell", 120.0, date = "2026-12-10", primary = "TRANSPORTATION")))
        f.sync() // Dining out goes over: both are told (a sync has no actor)
        assertEquals(setOf("tok-matt", "tok-kim"), sender.sent.map { it.token }.toSet())
        sender.clear()

        // Kim files the Chipotle charge under Groceries by hand: Groceries goes over. Matt hears; Kim made it.
        val d1 = f.matt.txns().single { it.merchant == "Chipotle" }.id
        kim.patch("/v1/transactions/$d1") { setBody(TransactionUpdate(categoryId = f.groceries)) }
        assertEquals(listOf("tok-matt" to "Groceries is over by $40.00"), sender.sent.map { it.token to it.payload.title })
        assertEquals("silent", rows(s, kimId, "over_budget").single { it.ref == f.groceries }.status)
        sender.clear()

        // Matt's bulk move (Shell into Household), then his rule applied to past (Trader Joe's into Shopping): Kim hears
        // each, Matt doesn't.
        val shopping = f.matt.get("/v1/categories").body<List<CategoryDto>>().single { it.name == "Shopping" }.id
        f.matt.patch("/v1/categories/$shopping") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 4000)) }
        val shell = f.matt.txns().single { it.merchant == "Shell" }.id
        f.matt.post("/v1/transactions/bulk") { setBody(BulkTransactionUpdate(ids = listOf(shell), categoryId = f.household)) }
        assertEquals(listOf("tok-kim" to "Household is over by $20.00"), sender.sent.map { it.token to it.payload.title })
        assertEquals("silent", rows(s, f.mattId, "over_budget").single { it.ref == f.household }.status)
        sender.clear()
        f.matt.post("/v1/rules") { setBody(RuleRequest("merchant", "contains", "Trader", categoryId = shopping, applyToPast = true)) }
        assertEquals(listOf("tok-kim" to "Shopping is over by $10.00"), sender.sent.map { it.token to it.payload.title })
    }

    @Test fun `Run all rules counts as the actor's change`() = test { s ->
        val f = family(s)
        val kim = join(f.matt, "kim")
        kim.register("tok-kim")
        plaid.page(added = listOf(txn("sh", "Shell", 120.0, date = "2026-12-10", primary = "TRANSPORTATION")))
        f.sync()
        sender.clear()
        f.matt.post("/v1/rules") { setBody(RuleRequest("merchant", "contains", "Shell", categoryId = f.household)) }
        assertEquals(emptyList(), sender.sent)
        kim.post("/v1/rules/apply")
        assertEquals(listOf("tok-matt" to "Household is over by $20.00"), sender.sent.map { it.token to it.payload.title })
    }

    @Test fun `changing a budget sends nothing by itself, the next spending change uses the new limit`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 500.0)))
        f.sync()
        f.matt.patch("/v1/categories/${f.groceries}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 40000)) }
        plaid.page(added = listOf(dining("d1", 10.0)))
        f.sync() // another category: Groceries isn't touched
        assertEquals(emptyList(), sender.sent)
        plaid.page(added = listOf(grocery("g2", 1.0)))
        f.sync()
        assertEquals(listOf("Groceries is over by $101.00"), sender.titles())
    }

    @Test fun `a posting in a month that has ended sends nothing`() = test { s ->
        val f = family(s)
        clock.set("2027-01-02T18:00:00Z")
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-28")))
        f.sync()
        assertEquals(emptyList(), sender.sent)
        assertEquals(emptyList(), rows(s, f.mattId, "over_budget"))
    }

    @Test fun `two crossings in one change are one notification with Mute all`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 700.0), dining("d1", 400.0)))
        f.sync()
        val p = sender.sent.single().payload
        assertEquals(PushType.OverBudgetMany, p.type)
        assertEquals("2 categories went over budget", p.title)
        assertEquals("Groceries and Dining out.", p.body)
        assertEquals("Mute all for this month", p.action)
        assertEquals(PushActionKind.MuteAll, p.actionKind)
        assertEquals(listOf(f.groceries, f.dining), p.categoryIds)
        assertNull(p.categoryId)
    }

    @Test fun `a muted or never-alert category is written silent so unmuting replays nothing`() = test { s ->
        val f = family(s)
        f.matt.put("/v1/notifications/mutes/${f.groceries}/2026-12")
        f.matt.put("/v1/notifications/off-categories/${f.dining}")
        plaid.page(added = listOf(grocery("g1", 700.0), dining("d1", 400.0)))
        f.sync()
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent", "silent"), rows(s, f.mattId).map { it.status })
    }

    @Test fun `an item's back-dated history is baselined, not alerted`() = test { s ->
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val groceries = matt.get("/v1/categories").body<List<CategoryDto>>().single { it.name == "Groceries" }.id
        matt.patch("/v1/categories/$groceries") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 60000)) }
        matt.register("tok-matt")
        plaid.page(added = listOf(grocery("g1", 700.0)))
        matt.post("/v1/connections/${item.id}/sync")
        assertEquals(emptyList(), sender.sent)
        assertEquals("silent", rows(s, personId(s, "matt")).single().status)
    }

    @Test fun `with no device rows are still written, and the first device baselines what's already past`() = test { s ->
        val f = family(s, register = false)
        plaid.page(added = listOf(grocery("g1", 500.0)))
        f.sync()
        // Over without a crossing: the budget was lowered. Nothing evaluates that.
        f.matt.patch("/v1/categories/${f.groceries}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 40000)) }
        plaid.page(added = listOf(dining("d1", 400.0)))
        f.sync() // Dining out crosses with no device: written and "sent" to nobody
        assertEquals(listOf(Row("over_budget", f.dining, "2026-12", "sent", 1, 0, null, null)), rows(s, f.mattId))

        f.matt.register("tok-matt")
        assertEquals("silent", rows(s, f.mattId).single { it.ref == f.groceries }.status)
        plaid.page(added = listOf(grocery("g2", 1.0)))
        f.sync()
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `turning the warning on baselines categories already past it`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 540.0)))
        f.sync()
        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(warnPercent = 80)) }
        assertEquals("silent", rows(s, f.mattId, "budget_warn").single().status)
        plaid.page(added = listOf(grocery("g2", 1.0)))
        f.sync()
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `joining a family baselines the owner's month for the joiner`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        val kim = join(f.matt, "kim")
        assertEquals("silent", rows(s, personId(s, "kim"), "over_budget").single().status)
        kim.register("tok-kim")
        sender.clear()
        plaid.page(added = listOf(grocery("g2", 1.0)))
        f.sync()
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `two evaluations of the same crossing at once send exactly once`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(grocery("g1", 500.0)))
        f.sync()
        f.matt.patch("/v1/categories/${f.groceries}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 40000)) }
        val keys = setOf(SpendingKey(UUID.fromString(f.groceries), YearMonth.of(2026, 12)))
        coroutineScope { List(4) { async { s.notificationHooks.spendingChanged(f.mattId, keys, actor = null) } }.awaitAll() }
        assertEquals(1, sender.sent.size)
        assertEquals("sent", rows(s, f.mattId).single().status)
    }

    @Test fun `family members in different zones each get their own month`() = test { s ->
        val f = family(s)
        val kim = join(f.matt, "kim")
        kim.get("/v1/me") { header("X-Time-Zone", "Asia/Tokyo") }
        kim.register("tok-kim")
        clock.set("2026-12-31T16:00:00Z") // 10:00 Dec 31 in Chicago, 01:00 Jan 1 in Tokyo
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-31")))
        f.sync()
        assertEquals(listOf("tok-matt"), sender.sent.map { it.token })
        assertEquals(emptyList(), rows(s, personId(s, "kim"), "over_budget"))
    }

    // ---------- quiet hours

    @Test fun `quiet hours defer, and the release batches what waited`() = test { s ->
        val f = family(s)
        clock.set("2026-12-17T05:00:00Z") // 23:00 in Chicago
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-16")))
        f.sync()
        plaid.page(added = listOf(dining("d1", 400.0, date = "2026-12-16")))
        f.sync()
        assertEquals(emptyList(), sender.sent)
        val waiting = rows(s, f.mattId)
        assertEquals(listOf("deferred", "deferred"), waiting.map { it.status })
        assertEquals(Instant.parse("2026-12-17T13:00:00Z"), waiting.first().sendAfter) // 07:00 local

        clock.set("2026-12-17T12:59:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        clock.set("2026-12-17T13:00:00Z")
        assertEquals(1, tick(s).released)
        assertEquals(listOf("2 categories went over budget"), sender.titles())
        assertEquals(listOf(1, 1), rows(s, f.mattId).map { it.attempts }) // a release counts as attempt 1
        tick(s)
        assertEquals(1, sender.sent.size)
    }

    @Test fun `a deferred alert no longer true is dropped at release, and a real re-crossing revives it once`() = test { s ->
        val f = family(s)
        clock.set("2026-12-17T05:00:00Z")
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-16")))
        f.sync()
        val g1 = f.matt.txns().single { it.amountCents == 70000L }.id
        f.matt.patch("/v1/transactions/$g1") { setBody(TransactionUpdate(excluded = true)) }
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        assertEquals("dropped", rows(s, f.mattId).single().status)

        plaid.page(added = listOf(grocery("g2", 650.0, date = "2026-12-17")))
        f.sync()
        assertEquals(listOf("Groceries is over by $50.00"), sender.titles())
        assertEquals("sent", rows(s, f.mattId).single().status)
        plaid.page(added = listOf(grocery("g3", 1.0, date = "2026-12-17")))
        f.sync()
        assertEquals(1, sender.sent.size)
    }

    @Test fun `turning over-budget back on settles a dropped alert, so the next purchase doesn't send it`() = test { s ->
        val f = family(s)
        clock.set("2026-12-17T05:00:00Z")
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-16")))
        f.sync()
        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(overBudgetEnabled = false)) }
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals("dropped", rows(s, f.mattId).single().status)

        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(overBudgetEnabled = true)) }
        assertEquals("silent", rows(s, f.mattId).single().status)
        plaid.page(added = listOf(grocery("g2", 5.0, date = "2026-12-17")))
        f.sync()
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `an alert deferred past the month's end is dropped`() = test { s ->
        val f = family(s)
        clock.set("2027-01-01T05:00:00Z") // 23:00 Dec 31 in Chicago
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-31")))
        f.sync()
        assertEquals("deferred", rows(s, f.mattId).single().status)
        clock.set("2027-01-01T13:00:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        assertEquals("dropped", rows(s, f.mattId).single().status)
    }

    @Test fun `two ticks at once release each row once`() = test { s ->
        val f = family(s)
        clock.set("2026-12-17T05:00:00Z")
        plaid.page(added = listOf(grocery("g1", 700.0, date = "2026-12-16")))
        f.sync()
        clock.set("2026-12-17T13:00:00Z")
        coroutineScope { List(3) { async { tick(s) } }.awaitAll() }
        assertEquals(1, sender.sent.size)
    }

    // ---------- E2

    private suspend fun ApplicationTestBuilder.webhook(code: String, error: String? = null) {
        val err = error?.let { ""","error":{"error_code":"$it"}""" } ?: ""
        client.post("/webhooks/plaid") { setBody("""{"webhook_type":"ITEM","webhook_code":"$code","item_id":"item-pub1"$err}""") }
    }

    @Test fun `a broken bank alerts its owner once per episode, never a member, and the 24-hour flap is silent`() = test { s ->
        val f = family(s)
        val kim = join(f.matt, "kim")
        kim.register("tok-kim")
        sender.clear()
        webhook("ERROR", "ITEM_LOGIN_REQUIRED")
        webhook("ERROR", "ITEM_LOGIN_REQUIRED")
        val p = sender.sent.single().payload
        assertEquals("tok-matt", sender.sent.single().token)
        assertEquals(PushType.Reauth, p.type)
        assertEquals("BCU needs re-auth", p.title)
        assertEquals("Sign in to your bank again so purchases keep syncing.", p.body)
        assertEquals("bank_stopped", p.channel)
        assertEquals("A bank needs re-auth.", p.publicBody)
        assertEquals(PushActionKind.Fix, p.actionKind)
        assertEquals(f.item, p.itemId)

        // Still broken days later: no reminder.
        clock.set("2026-12-19T18:00:00Z"); tick(s)
        clock.set("2026-12-23T18:00:00Z"); tick(s)
        assertEquals(1, sender.sent.size)
        assertEquals(1, rows(s, f.mattId, "reauth").size)

        // Fixed, then broken again within 24 hours of the alert: a new episode, written silent.
        clock.set("2026-12-16T20:00:00Z")
        f.matt.post("/v1/connections/${f.item}/reauth-complete")
        Thread.sleep(1100) // reauth_since is whole seconds
        webhook("PENDING_DISCONNECT")
        assertEquals(1, sender.sent.size)
        assertEquals(listOf("sent", "silent"), rows(s, f.mattId, "reauth").sortedBy { it.period }.map { it.status })

        // A day later, another episode is told: "soon" on its own channel.
        clock.set("2026-12-18T20:00:00Z")
        f.matt.post("/v1/connections/${f.item}/reauth-complete")
        Thread.sleep(1100)
        webhook("PENDING_DISCONNECT")
        assertEquals(listOf("BCU needs re-auth", "BCU needs re-auth soon"), sender.titles())
        assertEquals("bank_soon", sender.sent.last().payload.channel)
        assertEquals(emptyList(), rows(s, personId(s, "kim"), "reauth"))
    }

    // ---------- E3

    private fun monthly(prefix: String, merchant: String, dollars: Double, day: Int) =
        listOf(9, 10, 11).map { m -> txn("$prefix-$m", merchant, dollars, date = "2026-%02d-%02d".format(m, day), primary = "RENT_AND_UTILITIES") }

    @Test fun `upcoming reminds once inside its window, at the person's time, with the minimum and catch-up`() = test { s ->
        clock.set("2026-12-10T18:00:00Z") // registered before the window opens (registering baselines what's in it)
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        plaid.page(added = monthly("x", "Xcel Energy", 84.0, 18) + monthly("sp", "Spotify", 24.99, 18))
        matt.post("/v1/connections/${item.id}/sync")
        val xcel = matt.get("/v1/upcoming").body<UpcomingListDto>().items.single { it.merchant == "Xcel Energy" }
        assertEquals("2026-12-18", xcel.earliest)
        matt.register("tok-matt")
        sender.clear()

        clock.set("2026-12-16T14:59:00Z") // 08:59: before the 09:00 default
        tick(s)
        assertEquals(emptyList(), sender.sent)
        clock.set("2026-12-17T02:00:00Z") // 20:00 the same day: late is fine
        assertEquals(1, tick(s).ran)
        val p = sender.sent.single().payload
        assertEquals(PushType.Upcoming, p.type)
        assertEquals("Xcel Energy, $84.00", p.title)
        assertEquals("Expected Friday, Dec 18.", p.body)
        assertEquals(xcel.id, p.seriesId)
        tick(s)
        assertEquals(1, sender.sent.size)

        // Next day: the Xcel row exists; "Any amount" brings in Spotify ($24.99, under the $25 default).
        matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(upcomingMinCents = 0)) }
        clock.set("2026-12-17T15:00:00Z")
        tick(s)
        assertEquals(listOf("Xcel Energy, $84.00", "Spotify, $24.99"), sender.titles())

        // A joiner's baseline covers what's already in its window.
        val kim = join(matt, "kim")
        kim.register("tok-kim")
        clock.set("2026-12-18T15:00:00Z")
        tick(s)
        assertEquals(2, sender.sent.size)
        assertEquals(setOf("silent"), rows(s, personId(s, "kim"), "upcoming").map { it.status }.toSet())
    }

    // ---------- E4

    @Test fun `the digest is off by default and needs a new purchase since the last one`() = test { s ->
        val f = family(s)
        plaid.page(added = listOf(dining("d1", 12.0)))
        f.sync()
        clock.set("2026-12-17T01:00:00Z") // 19:00
        tick(s)
        assertEquals(emptyList(), sender.sent)

        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(reviewDigestEnabled = true)) }
        clock.set("2026-12-17T01:01:00Z")
        tick(s) // nothing new since turning it on
        assertEquals(emptyList(), sender.sent)

        plaid.page(added = listOf(dining("d2", 38.0, date = "2026-12-17"), dining("d3", 42.18, date = "2026-12-17")))
        f.sync()
        clock.set("2026-12-18T04:00:00Z") // 22:00 on Dec 17: 3 hours late, so skipped
        tick(s)
        assertEquals(emptyList(), sender.sent)
        clock.set("2026-12-19T01:00:00Z") // 19:00 Dec 18
        tick(s)
        val p = sender.sent.single().payload
        assertEquals(PushType.ReviewDigest, p.type)
        assertEquals("4 purchases to review", p.title) // the whole queue: the history row, d1, d2, d3
        assertEquals("Newest: Chipotle, $38.00, and Chipotle, $42.18, and 2 more.", p.body)
        assertEquals("review", p.channel)
        assertTrue(!sender.sent.single().message.highPriority)
        assertEquals(f.matt.txns().first { it.amountCents == 3800L }.id, p.transactionId)
        val lastDigest = s.db.txBlocking { one("SELECT last_digest_at FROM notification_settings WHERE person_id = ?", f.mattId) { it.getTimestamp(1) } }
        assertTrue(lastDigest != null)

        clock.set("2026-12-20T01:00:00Z")
        tick(s)
        assertEquals(1, sender.sent.size)
    }

    // ---------- sending

    @Test fun `transient failures back off 1 then 5 minutes and fail after exactly 3 sends`() = test { s ->
        val f = family(s)
        sender.default = SendOutcome.Transient("UNAVAILABLE")
        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        var row = rows(s, f.mattId).single()
        assertEquals("pending" to 1, row.status to row.attempts)
        assertEquals(Instant.parse("2026-12-16T18:01:00Z"), row.sendAfter)
        assertEquals("UNAVAILABLE", row.error)

        clock.set("2026-12-16T18:00:59Z"); tick(s)
        assertEquals(1, sender.sent.size)
        clock.set("2026-12-16T18:01:00Z"); assertEquals(1, tick(s).retried)
        row = rows(s, f.mattId).single()
        assertEquals(2, row.attempts)
        assertEquals(Instant.parse("2026-12-16T18:06:00Z"), row.sendAfter)
        clock.set("2026-12-16T18:06:00Z"); tick(s)
        row = rows(s, f.mattId).single()
        assertEquals("failed" to 3, row.status to row.attempts)
        clock.set("2026-12-16T19:00:00Z"); tick(s)
        assertEquals(3, sender.sent.size)
    }

    @Test fun `a longer Retry-After wins over the backoff`() = test { s ->
        val f = family(s)
        sender.default = SendOutcome.Transient("QUOTA_EXCEEDED", retryAfter = 10.minutes)
        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        assertEquals(Instant.parse("2026-12-16T18:10:00Z"), rows(s, f.mattId).single().sendAfter)
    }

    @Test fun `a dead token is cleared and isn't a failure, a bad payload fails at once`() = test { s ->
        val f = family(s)
        sender.script("tok-matt", SendOutcome.TokenDead)
        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        assertEquals(Row("over_budget", f.groceries, "2026-12", "sent", 1, 0, null, null), rows(s, f.mattId).single())
        assertNull(s.db.txBlocking { one("SELECT push_token FROM devices WHERE user_id = ?", f.mattId) { it.getString(1) } })

        f.matt.register("tok-matt-2")
        sender.default = SendOutcome.BadPayload("message.data")
        plaid.page(added = listOf(dining("d1", 400.0)))
        f.sync()
        val row = rows(s, f.mattId).single { it.ref == f.dining }
        assertEquals("failed" to "bad_payload", row.status to row.error)
        clock.set("2026-12-16T19:00:00Z"); tick(s)
        assertEquals(2, sender.sent.size)
    }

    @Test fun `one device accepting is enough`() = test { s ->
        val f = family(s)
        clientFor("matt", "matt-tablet-0002").register("tok-tablet")
        sender.script("tok-matt", SendOutcome.Transient("UNAVAILABLE"))
        plaid.page(added = listOf(grocery("g1", 700.0)))
        f.sync()
        assertEquals(2, sender.sent.size)
        assertEquals(1, sender.sent.map { it.payload.nid }.distinct().size) // one notification id on every device
        val row = rows(s, f.mattId).single()
        assertEquals("sent" to 1, row.status to row.delivered)
    }

    /** A claim left by a sender that crashed after the insert: pending, claimed 3 minutes ago. */
    private fun staleClaim(s: Services, person: UUID, category: String, attempts: Int, token: UUID = UUID.randomUUID(), batch: UUID = UUID.randomUUID()) {
        s.db.txBlocking {
            update(
                """INSERT INTO notification_log (person_id, event, ref_id, period, status, claimed_at, attempts, batch_id, claim_token, created_at)
                   VALUES (?, 'over_budget', ?, '2026-12', 'pending', ?, ?, ?, ?, ?)""",
                person, category, clock.instant().minusSeconds(180), attempts, batch, token, clock.instant().minusSeconds(180),
            )
        }
    }

    @Test fun `a crashed sender's claim is reclaimed after 2 minutes and sent once, and a stale sender changes nothing`() = test { s ->
        val f = family(s)
        f.matt.patch("/v1/categories/${f.groceries}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 100)) }
        plaid.page(added = listOf(grocery("g1", 5.0)))
        f.sync()
        // Start over as if the sender had crashed right after claiming: the row is pending, claimed 3 minutes ago.
        s.db.txBlocking { update("DELETE FROM notification_log") }
        sender.clear()
        val oldToken = UUID.randomUUID()
        val batch = UUID.randomUUID()
        staleClaim(s, f.mattId, f.groceries, attempts = 1, token = oldToken, batch = batch)
        assertEquals(1, tick(s).retried)
        assertEquals(listOf("Groceries is over by $4.00"), sender.titles())
        assertEquals(batch.toString(), sender.sent.single().payload.nid)
        val row = rows(s, f.mattId).single()
        assertEquals("sent" to 2, row.status to row.attempts)
        tick(s)
        assertEquals(1, sender.sent.size)

        // The crashed sender wakes up with its old token: nothing is sent or written.
        s.push!!.dispatcher.dispatch(Claim(f.mattId, EventFamily.Budget, batch, oldToken))
        assertEquals(1, sender.sent.size)
        assertEquals("sent", rows(s, f.mattId).single().status)
    }

    @Test fun `a stale claim already at 3 attempts is abandoned without a 4th send`() = test { s ->
        val f = family(s)
        f.matt.patch("/v1/categories/${f.groceries}") { setBody(UpdateCategoryRequest(monthlyBudgetCents = 100)) }
        staleClaim(s, f.mattId, f.groceries, attempts = 3)
        tick(s)
        assertEquals(emptyList(), sender.sent)
        val row = rows(s, f.mattId).single()
        assertEquals("failed" to "abandoned", row.status to row.error)
    }

    @Test fun `a send past its budget stays claimed and the tick reclaims it once`() =
        test(PushTimings(perCall = 2.seconds, batchBudget = 200.milliseconds)) { s ->
            val f = family(s)
            sender.delayMs = 1000
            plaid.page(added = listOf(grocery("g1", 700.0)))
            f.sync()
            assertEquals(1, sender.sent.size)
            assertEquals("pending" to 1, rows(s, f.mattId).single().let { it.status to it.attempts })
            sender.delayMs = 0
            clock.set("2026-12-16T18:01:00Z"); tick(s)
            assertEquals(1, sender.sent.size)
            clock.set("2026-12-16T18:02:01Z"); tick(s)
            assertEquals(2, sender.sent.size)
            assertEquals("sent" to 2, rows(s, f.mattId).single().let { it.status to it.attempts })
            assertEquals(1, sender.sent.map { it.payload.nid }.distinct().size) // the resend replaces, not stacks
        }

    @Test fun `housekeeping deletes rows and mutes older than 13 months`() = test { s ->
        val f = family(s)
        s.db.txBlocking {
            update(
                """INSERT INTO notification_log (person_id, event, ref_id, period, status, created_at) VALUES
                   (?, 'over_budget', 'a', '2025-10', 'sent', '2025-11-15T00:00:00Z'), (?, 'over_budget', 'b', '2026-01', 'sent', '2026-01-15T00:00:00Z')""",
                f.mattId, f.mattId,
            )
            update("INSERT INTO notification_mutes (person_id, category_id, month) VALUES (?, ?, '2025-10-01'), (?, ?, '2026-01-01')",
                f.mattId, UUID.fromString(f.groceries), f.mattId, UUID.fromString(f.dining))
        }
        tick(s)
        assertEquals(listOf("b"), rows(s, f.mattId).map { it.ref })
        assertEquals(1, s.db.txBlocking { one("SELECT count(*) FROM notification_mutes") { it.getInt(1) } })
    }

    // ---------- the local-only samples

    @Test fun `the dev route sends one sample of each type to the caller's devices`() = test { s ->
        val f = family(s)
        val all: com.qualityspend.shared.api.DevNotificationTestResult = f.matt.post("/v1/dev/notifications/test").body()
        assertEquals(PushType.entries.size, all.sent)
        assertEquals(PushType.entries.toList(), sender.sent.map { it.payload.type })
        sender.sent.forEach { assertTrue(PushPayload.KEYS.containsAll(it.payload.build().keys)) }
        val one: com.qualityspend.shared.api.DevNotificationTestResult =
            f.matt.post("/v1/dev/notifications/test") { setBody(com.qualityspend.shared.api.DevNotificationTestRequest("reauth")) }.body()
        assertEquals(1, one.sent)
        assertEquals(
            HttpStatusCode.BadRequest,
            f.matt.post("/v1/dev/notifications/test") { setBody(com.qualityspend.shared.api.DevNotificationTestRequest("balance")) }.status,
        )
        assertEquals(0, s.db.txBlocking { one("SELECT count(*) FROM notification_log WHERE status = 'pending'") { it.getInt(1) } })
    }
}
