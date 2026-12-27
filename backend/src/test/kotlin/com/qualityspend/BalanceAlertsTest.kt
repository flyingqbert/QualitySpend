package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import com.qualityspend.service.AlertMode
import com.qualityspend.service.BalanceAlertEpisodes
import com.qualityspend.service.lockItemSync
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.NotificationSettingsDto
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.PushTokenRequest
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.PushPayload
import com.qualityspend.shared.model.PushType
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.RecordingPushSender
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Balance alerts, P1 (design/balance-alerts/plan.md §2, §8, §9): E5 Near credit limit and E6 Low balance over the real
 * app with a fake Plaid and a [RecordingPushSender]. Everyone is in America/Chicago (UTC−6); the clock starts at noon
 * there, and each sync moves it a minute on so every episode has its own whole-second `since`.
 */
class BalanceAlertsTest {
    private val clock = TestClock().apply { set("2026-12-16T18:00:00Z") }
    private val sender = RecordingPushSender()
    private val plaid = FakePlaid()

    private fun test(block: suspend ApplicationTestBuilder.(Services) -> Unit) = apiTest(plaid, clock = clock, pushSender = sender, block = block)

    /** The BCU Visa ($10,000 limit by default), in dollars as Plaid sends them. */
    private fun card(current: Double?, available: Double? = null, limit: Double? = 10_000.0, currency: String? = "USD", id: String = "acc-bcu") =
        PlaidAccount(id, "BCU Visa Signature", null, "4417", "credit", "credit card", PlaidBalances(current, available, limit, isoCurrencyCode = currency))

    private fun checking(current: Double?, available: Double? = null, id: String = "acc-chk") =
        PlaidAccount(id, "BCU Checking", null, "0000", "depository", "checking", PlaidBalances(current, available, isoCurrencyCode = "USD"))

    private class Fam(val matt: HttpClient, val item: String, val card: String, val checking: String, val mattId: UUID, val userId: UUID)

    private fun personId(s: Services, user: String): UUID =
        s.db.txBlocking { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.getObject("id", UUID::class.java) } }!!

    /** Matt, linked (card at 10%, checking at $3,000), the first sync done (each account's silent first look), a phone registered. */
    private suspend fun ApplicationTestBuilder.linked(s: Services, register: Boolean = true): Fam {
        plaid.accounts = listOf(card(1_000.0), checking(3_000.0))
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/${item.id}/sync").status)
        if (register) matt.register("tok-matt")
        sender.clear()
        val accounts = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts
        val id = personId(s, "matt")
        return Fam(matt, item.id, accounts.single { it.type == "credit" }.id, accounts.single { it.type == "depository" }.id, id, id)
    }

    private suspend fun HttpClient.register(token: String) =
        assertEquals(HttpStatusCode.NoContent, post("/v1/devices/push-token") { setBody(PushTokenRequest(token)) }.status)

    /** Plaid now reports [accounts]; one sync, a minute later. */
    private suspend fun Fam.sync(vararg accounts: PlaidAccount) {
        if (accounts.isNotEmpty()) plaid.accounts = accounts.toList()
        clock.now = clock.now.plusSeconds(60)
        assertEquals(HttpStatusCode.OK, matt.post("/v1/connections/$item/sync").status)
    }

    private suspend fun Fam.patch(account: String, u: AccountUpdate, client: HttpClient = matt) =
        client.patch("/v1/accounts/$account") { setBody(u) }.also { clock.now = clock.now.plusSeconds(60) }

    private suspend fun ApplicationTestBuilder.join(owner: HttpClient, member: String): HttpClient {
        val client = clientFor(member)
        val invite: CreatedInviteDto = owner.post("/v1/family/invites") { setBody(CreateInviteRequest("$member@example.dev")) }.body()
        assertEquals(HttpStatusCode.OK, client.post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
        return client
    }

    private data class Row(val event: String, val ref: String, val period: String, val status: String)

    private fun rows(s: Services, person: UUID, event: String? = null): List<Row> = s.db.txBlocking {
        query(
            """SELECT event, ref_id, period, status FROM notification_log
               WHERE person_id = ? AND event IN ('credit_limit', 'low_balance') AND (?::text IS NULL OR event = ?) ORDER BY created_at, period""",
            person, event, event,
        ) { Row(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
    }

    private fun since(s: Services, account: String, column: String = "credit_alert_since"): Instant? =
        s.db.txBlocking { one("SELECT $column FROM accounts WHERE id = ?::uuid", account) { it.getTimestamp(1)?.toInstant() } }

    private suspend fun tick(s: Services) = s.push!!.tick.run()

    // ---------- E5: crossing, boundaries, hysteresis

    @Test fun `a sync that crosses 90 percent sends once, and re-syncs send nothing`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0), checking(3_000.0))
        val sent = sender.sent.single()
        val p = sent.payload
        assertEquals("tok-matt", sent.token)
        assertEquals(PushType.CreditLimit, p.type)
        assertEquals("credit_limit", p.channel)
        assertEquals("BCU card ending in 4417 is near its limit", p.title)
        assertEquals("It passed 90% of its credit limit.", p.body)
        assertEquals("Card alert" to "A card is near its limit.", p.publicTitle to p.publicBody)
        assertEquals(f.card, p.accountId)
        assertTrue(PushPayload.KEYS.containsAll(p.build().keys))
        assertEquals(p, PushPayload.parse(p.build()))
        // No balance anywhere in it: not the $9,100 owed, not the $900 left (no amount at all).
        assertTrue(p.build().values.none { "9,100" in it || "$" in it })
        val since = since(s, f.card)!!
        assertEquals(listOf(Row("credit_limit", f.card, since.toString(), "sent")), rows(s, f.mattId))

        f.sync() // the same balances again
        f.sync(card(9_400.0), checking(3_000.0)) // deeper into the same episode
        coroutineScope { List(2) { async { f.matt.post("/v1/connections/${f.item}/sync") } }.forEach { it.await() } } // a duplicate webhook
        assertEquals(1, sender.sent.size)
        assertEquals(since, since(s, f.card))
    }

    @Test fun `exactly 89_99 percent doesn't cross 90 and exactly 90_00 does`() = test { s ->
        val f = linked(s)
        f.sync(card(8_999.0), checking(3_000.0)) // 89.99% of $10,000
        assertEquals(emptyList(), sender.sent)
        assertNull(since(s, f.card))
        f.sync(card(9_000.0), checking(3_000.0)) // 90.00%
        assertEquals(listOf("BCU card ending in 4417 is near its limit"), sender.titles())
    }

    @Test fun `hysteresis, 90 to 88 to 91 is one alert and 90 to 84 to 91 a day later is two`() = test { s ->
        val f = linked(s)
        f.sync(card(9_000.0), checking(3_000.0))
        f.sync(card(8_800.0), checking(3_000.0)) // above the 85% re-arm line: the episode goes on
        assertNotNull(since(s, f.card))
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)

        f.sync(card(8_400.0), checking(3_000.0)) // under 85%: re-armed
        assertNull(since(s, f.card))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(2, sender.sent.size)
        assertEquals(listOf("sent", "sent"), rows(s, f.mattId).map { it.status })
    }

    @Test fun `a new episode within 24 hours of the last sent one is silent`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0), checking(3_000.0))
        f.sync(card(1_000.0), checking(3_000.0))
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)
        assertEquals(listOf("sent", "silent"), rows(s, f.mattId).map { it.status })
    }

    @Test fun `at or past 100 percent at send time says it's at its limit`() = test { s ->
        val f = linked(s)
        f.sync(card(10_050.0), checking(3_000.0))
        assertEquals("BCU card ending in 4417 is at its limit", sender.sent.single().payload.title)
        assertEquals("New charges may be declined.", sender.sent.single().payload.body)
    }

    @Test fun `the manual limit wins, and BCU's available 0 with no limit isn't measured`() = test { s ->
        val f = linked(s)
        // BCU: no Plaid limit, available 0. Nothing to measure: no episode however much is owed.
        f.sync(card(4_600.0, available = 0.0, limit = null), checking(3_000.0))
        assertNull(since(s, f.card))
        // A typed-in $5,000 limit: 92% used. An edit never sends; the episode starts silently.
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditLimitCents = 500_000)).status)
        assertNotNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        // Back down, then up again by a sync: measured against the manual limit, not Plaid's $10,000.
        f.sync(card(1_000.0, available = 0.0, limit = 10_000.0), checking(3_000.0))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(4_600.0, available = 0.0, limit = 10_000.0), checking(3_000.0)) // 46% of Plaid's, 92% of the manual
        assertEquals(listOf("BCU card ending in 4417 is near its limit"), sender.titles())
    }

    @Test fun `Plaid's available counts over limit minus current`() = test { s ->
        val f = linked(s)
        f.sync(card(8_000.0, available = 500.0), checking(3_000.0)) // 80% owed, but only $500 left: 95% used
        assertEquals(1, sender.sent.size)
    }

    @Test fun `a missing balance or limit leaves the episode as it is`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0), checking(3_000.0))
        val since = since(s, f.card)
        f.sync(card(null), checking(3_000.0))
        assertEquals(since, since(s, f.card))
        f.sync(card(100.0, limit = null), checking(3_000.0))
        assertEquals(since, since(s, f.card))
        f.sync(card(9_200.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)
    }

    @Test fun `an overpaid card and available above the limit re-arm`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0), checking(3_000.0))
        f.sync(card(-120.0), checking(3_000.0))
        assertNull(since(s, f.card))
        f.sync(card(9_100.0), checking(3_000.0))
        assertNotNull(since(s, f.card))
        f.sync(card(10.0, available = 10_200.0), checking(3_000.0))
        assertNull(since(s, f.card))
    }

    @Test fun `non-USD accounts are skipped and keep their episode`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0, currency = "CAD"), checking(3_000.0))
        assertNull(since(s, f.card))
        f.sync(card(9_100.0), checking(3_000.0))
        val since = since(s, f.card)
        f.sync(card(100.0, currency = "CAD"), checking(3_000.0))
        assertEquals(since, since(s, f.card))
        assertEquals("CAD", s.db.txBlocking { one("SELECT iso_currency_code FROM accounts WHERE id = ?::uuid", f.card) { it.getString(1) } })
        // A sync with no currency keeps the stored one (still CAD, still skipped).
        f.sync(card(100.0, currency = null), checking(3_000.0))
        assertEquals(since, since(s, f.card))
        assertEquals("CAD", s.db.txBlocking { one("SELECT iso_currency_code FROM accounts WHERE id = ?::uuid", f.card) { it.getString(1) } })
        f.sync(card(100.0), checking(3_000.0))
        assertNull(since(s, f.card))
    }

    @Test fun `hidden, missing and re-auth accounts are skipped, Count in Overview off still alerts`() = test { s ->
        val f = linked(s)
        f.patch(f.card, AccountUpdate(shown = false))
        f.sync(card(9_100.0), checking(3_000.0))
        assertNull(since(s, f.card))
        f.patch(f.card, AccountUpdate(shown = true)) // shown again: an edit, so a silent start
        assertNotNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
        f.sync(card(1_000.0), checking(3_000.0))
        assertNull(since(s, f.card))

        // A bank that needs re-auth: the sync's balance step sees it before the sync marks it connected again.
        s.db.txBlocking { update("UPDATE plaid_items SET status = 'login_required' WHERE id = ?::uuid", f.item) }
        f.sync(card(9_100.0), checking(3_000.0))
        assertNull(since(s, f.card))

        // Missing from Plaid's list: not evaluated.
        s.db.txBlocking {
            update("UPDATE accounts SET missing_since = now(), balance_current = 950000 WHERE id = ?::uuid", f.card)
            BalanceAlertEpisodes.recompute(this, listOf(UUID.fromString(f.card)), AlertMode.Sync, clock.instant())
        }
        assertNull(since(s, f.card))

        f.patch(f.card, AccountUpdate(inOverview = false))
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)
    }

    @Test fun `a level or limit edit writes silent rows and never sends`() = test { s ->
        val f = linked(s)
        f.sync(card(8_500.0), checking(3_000.0)) // 85% at 90: nothing
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditAlertPercent = 80)).status)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        f.sync(card(8_600.0), checking(3_000.0)) // same episode
        assertEquals(emptyList(), sender.sent)
        // Raising the level past what's used ends it at once (no margin on an edit).
        f.patch(f.card, AccountUpdate(creditAlertPercent = 95))
        assertNull(since(s, f.card))
        // Off clears, and the DTO says so.
        f.patch(f.card, AccountUpdate(creditAlertPercent = 80))
        val off: AccountDto = f.patch(f.card, AccountUpdate(clearCreditAlert = true)).body()
        assertNull(off.creditAlertPercent)
        assertNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `clearing the manual limit mid-episode clears it`() = test { s ->
        val f = linked(s)
        f.sync(card(4_600.0, available = 0.0, limit = null), checking(3_000.0))
        f.patch(f.card, AccountUpdate(creditLimitCents = 500_000))
        assertNotNull(since(s, f.card))
        f.patch(f.card, AccountUpdate(clearCreditLimit = true))
        assertNull(since(s, f.card))
    }

    // ---------- first looks are silent

    @Test fun `a first link at 95 percent is a silent baseline`() = test { s ->
        plaid.accounts = listOf(card(9_500.0), checking(3_000.0))
        val matt = clientFor("matt")
        matt.register("tok-matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        assertEquals(90, item.accounts.single { it.type == "credit" }.creditAlertPercent)
        assertNull(item.accounts.single { it.type == "depository" }.creditAlertPercent)
        matt.post("/v1/connections/${item.id}/sync")
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, personId(s, "matt")).map { it.status })
    }

    @Test fun `the first sync after V34 (no alerts_checked_at) writes silent rows only`() = test { s ->
        val f = linked(s)
        s.db.txBlocking { update("UPDATE accounts SET alerts_checked_at = NULL") }
        f.sync(card(9_500.0), checking(3_000.0))
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        // The next crossing is a real one.
        f.sync(card(1_000.0), checking(3_000.0))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(9_500.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)
    }

    @Test fun `a relinked bank's new accounts start silently`() = test { s ->
        val f = linked(s)
        assertEquals(HttpStatusCode.NoContent, f.matt.delete("/v1/connections/${f.item}").status)
        plaid.accountsByToken["pub2"] = listOf(card(9_500.0, id = "acc-bcu-2"), checking(3_000.0, id = "acc-chk-2"))
        val item: ConnectionDto = f.matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "BCU")) }.body()
        f.matt.post("/v1/connections/${item.id}/sync")
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
    }

    // ---------- quiet hours and the re-check

    @Test fun `quiet hours defer, and a deferred alert whose episode ended is dropped`() = test { s ->
        val f = linked(s)
        clock.set("2026-12-17T05:00:00Z") // 23:00 in Chicago
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(listOf("deferred"), rows(s, f.mattId).map { it.status })
        f.sync(card(1_000.0), checking(3_000.0))
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("dropped"), rows(s, f.mattId).map { it.status })

        // A deferred one still true goes out at 07:00, one notification.
        clock.set("2026-12-18T05:00:00Z")
        f.sync(card(9_100.0), checking(3_000.0))
        clock.set("2026-12-18T13:00:00Z")
        tick(s)
        assertEquals(listOf("BCU card ending in 4417 is near its limit"), sender.titles())
    }

    @Test fun `a deferred row whose level changed before send is rebuilt or dropped`() = test { s ->
        val f = linked(s)
        clock.set("2026-12-17T05:00:00Z")
        f.sync(card(9_200.0), checking(3_000.0)) // 92%
        f.patch(f.card, AccountUpdate(creditAlertPercent = 80)) // still past: the same episode, the text says 80
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals("It passed 80% of its credit limit.", sender.sent.single().payload.body)

        sender.clear()
        clock.set("2026-12-19T05:00:00Z") // a night later, past the 24-hour flap window
        f.sync(card(1_000.0), checking(3_000.0))
        f.sync(card(9_200.0), checking(3_000.0))
        assertEquals("deferred", rows(s, f.mattId).last().status)
        f.patch(f.card, AccountUpdate(creditAlertPercent = 95)) // no longer past: the episode ends
        clock.set("2026-12-19T13:00:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        assertEquals("dropped", rows(s, f.mattId).last().status)
    }

    @Test fun `a deleted account's deferred row is dropped at re-check`() = test { s ->
        val f = linked(s)
        clock.set("2026-12-17T05:00:00Z")
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(HttpStatusCode.NoContent, f.matt.delete("/v1/connections/${f.item}").status)
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("dropped"), rows(s, f.mattId).map { it.status })
    }

    // ---------- E6

    @Test fun `low balance below the level sends once, names the level, and re-arms at level plus 10 percent`() = test { s ->
        val f = linked(s)
        val dto: AccountDto = f.patch(f.checking, AccountUpdate(lowBalanceCents = 50_000)).body()
        assertEquals(50_000L, dto.lowBalanceCents)
        f.sync(card(1_000.0), checking(520.0, available = 480.0)) // spendable is the available: $480
        val p = sender.sent.single().payload
        assertEquals(PushType.LowBalance, p.type)
        assertEquals("low_balance", p.channel)
        assertEquals("BCU checking ending in 0000 is below $500", p.title)
        assertEquals("A sync brought it under the alert level you set.", p.body)
        assertEquals("Balance alert" to "An account is running low.", p.publicTitle to p.publicBody)
        assertEquals(f.checking, p.accountId)
        f.sync(card(1_000.0), checking(540.0)) // under $550: same episode
        assertNotNull(since(s, f.checking, "low_balance_since"))
        f.sync(card(1_000.0), checking(550.0))
        assertNull(since(s, f.checking, "low_balance_since"))
        assertEquals(1, sender.sent.size)
    }

    // ---------- recipients, switches and baselines

    @Test fun `members get them by their own switch, with the member's wording`() = test { s ->
        val f = linked(s)
        val kim = join(f.matt, "kim")
        kim.register("tok-kim")
        val kimId = personId(s, "kim")
        val settings: NotificationSettingsDto = kim.get("/v1/notifications/settings").body()
        assertEquals(true to true, settings.creditLimitEnabled to settings.lowBalanceEnabled)
        f.patch(f.checking, AccountUpdate(lowBalanceCents = 50_000))
        // A member can't set levels (the route is the owner's).
        assertEquals(HttpStatusCode.Forbidden, kim.patch("/v1/accounts/${f.checking}") { setBody(AccountUpdate(lowBalanceCents = 10_000)) }.status)
        // Matt turns Near credit limit off for himself.
        f.matt.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(creditLimitEnabled = false)) }
        sender.clear()

        f.sync(card(9_100.0), checking(400.0))
        assertEquals(
            setOf("tok-kim" to "BCU card ending in 4417 is near its limit", "tok-matt" to "BCU checking ending in 0000 is below $500", "tok-kim" to "BCU checking ending in 0000 is below $500"),
            sender.sent.map { it.token to it.payload.title }.toSet(),
        )
        assertEquals(3, sender.sent.size)
        assertEquals("A sync brought it under the alert level set for it.", sender.sent.single { it.token == "tok-kim" && it.payload.type == PushType.LowBalance }.payload.body)
        assertEquals("silent", rows(s, f.mattId, "credit_limit").single().status)
        assertEquals(listOf("sent", "sent"), rows(s, kimId).map { it.status })
    }

    @Test fun `baselines on enable, first device and joining never send an open episode`() = test { s ->
        val f = linked(s, register = false)
        f.sync(card(9_100.0), checking(3_000.0)) // no device yet: written, not delivered
        f.matt.register("tok-matt") // first device: its baseline finds the row already written
        val kim = join(f.matt, "kim") // joining: Kim gets a silent row for the open episode
        kim.register("tok-kim")
        assertEquals(listOf("silent"), rows(s, personId(s, "kim")).map { it.status })

        // Kim's switch off while a deferred alert waits: dropped. Turning it on settles it silent; nothing replays.
        f.sync(card(1_000.0), checking(3_000.0))
        clock.set("2026-12-18T05:00:00Z")
        f.sync(card(9_100.0), checking(3_000.0))
        val kimId = personId(s, "kim")
        assertEquals("deferred", rows(s, kimId).last().status)
        kim.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(creditLimitEnabled = false)) }
        clock.set("2026-12-18T13:00:00Z")
        tick(s)
        assertEquals("dropped", rows(s, kimId).last().status)
        sender.clear()
        val on: NotificationSettingsDto = kim.patch("/v1/notifications/settings") { setBody(NotificationSettingsUpdate(creditLimitEnabled = true)) }.body()
        assertEquals(true, on.creditLimitEnabled)
        assertEquals("silent", rows(s, kimId).last().status)
        f.sync(card(9_300.0), checking(3_000.0))
        tick(s)
        assertEquals(emptyList(), sender.sent.filter { it.token == "tok-kim" })
    }

    // ---------- the race (plan §2.2: one writer under the item's sync lock)

    /** Waits until [n] transactions are queued on an advisory lock. */
    private suspend fun waiters(s: Services, n: Int) = withTimeout(10_000) {
        while (s.db.tx { one("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted") { it.getInt(1) } }!! < n) delay(20)
    }

    private suspend fun ApplicationTestBuilder.race(s: Services, patchFirst: Boolean) {
        val f = linked(s)
        f.sync(card(8_500.0), checking(3_000.0)) // 85% at 90: nothing
        f.patch(f.card, AccountUpdate(creditAlertPercent = 95))
        plaid.accounts = listOf(card(8_600.0), checking(3_000.0))
        val item = UUID.fromString(f.item)
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        coroutineScope {
            // Another transaction holds the item's lock, so the two queue in a known order behind it.
            val holder = async(Dispatchers.IO) {
                s.db.txBlocking {
                    lockItemSync(item)
                    held.complete(Unit)
                    kotlinx.coroutines.runBlocking { release.await() }
                }
            }
            held.await()
            val patch = suspend { s.connections.updateAccount(f.userId, UUID.fromString(f.card), AccountUpdate(creditAlertPercent = 80)) }
            val sync = suspend { s.sync.sync(item) }
            val first = async(Dispatchers.IO) { if (patchFirst) patch() else sync() }
            waiters(s, 1)
            val second = async(Dispatchers.IO) { if (patchFirst) sync() else patch() }
            waiters(s, 2)
            release.complete(Unit)
            holder.await(); first.await(); second.await()
        }
        // One episode, started by the edit, silently; no pending row and nothing sent.
        assertNotNull(since(s, f.card))
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `a PATCH and a sync racing, PATCH first, end in one silent episode`() = test { s -> race(s, patchFirst = true) }

    @Test fun `a sync and a PATCH racing, sync first, end in one silent episode`() = test { s -> race(s, patchFirst = false) }

    // ---------- PATCH errors (plan §8) and the server's CHECKs

    @Test fun `PATCH errors`() = test { s ->
        val f = linked(s)
        suspend fun err(account: String, u: AccountUpdate, client: HttpClient = f.matt): Pair<HttpStatusCode, ErrorResponse> =
            client.patch("/v1/accounts/$account") { setBody(u) }.let { it.status to it.body() }
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("bad_request", BalanceAlertLevels.Errors.BOTH, "creditAlertPercent"),
            err(f.card, AccountUpdate(creditAlertPercent = 80, clearCreditAlert = true)),
        )
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("bad_request", BalanceAlertLevels.Errors.BOTH, "lowBalanceCents"),
            err(f.checking, AccountUpdate(lowBalanceCents = 100, clearLowBalance = true)),
        )
        for (p in listOf(45, 87, 100)) {
            assertEquals(
                HttpStatusCode.BadRequest to ErrorResponse("invalid", "Pick 50 to 95%, in steps of 5.", "creditAlertPercent"),
                err(f.card, AccountUpdate(creditAlertPercent = p)), "$p",
            )
        }
        for (c in listOf(0L, -1L, 100_000_001L)) {
            assertEquals(
                HttpStatusCode.BadRequest to ErrorResponse("invalid", "Pick an amount from $0.01 to $1,000,000.", "lowBalanceCents"),
                err(f.checking, AccountUpdate(lowBalanceCents = c)), "$c",
            )
        }
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("not_credit", "Only cards and credit lines have this alert.", "creditAlertPercent"),
            err(f.checking, AccountUpdate(creditAlertPercent = 80)),
        )
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("not_depository", "Only checking and savings have this alert.", "lowBalanceCents"),
            err(f.card, AccountUpdate(lowBalanceCents = 50_000)),
        )
        // Nothing changed on a failed PATCH (checked before any write).
        assertEquals(90, f.matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.single { it.id == f.card }.creditAlertPercent)
        val kim = join(f.matt, "kim")
        assertEquals("owner_only", err(f.card, AccountUpdate(creditAlertPercent = 80), kim).second.code)
        // Another family's account, or none: 404.
        val other = clientFor("ann")
        assertEquals(HttpStatusCode.NotFound, err(f.card, AccountUpdate(creditAlertPercent = 80), other).first)
        assertEquals(HttpStatusCode.NotFound, err(UUID.randomUUID().toString(), AccountUpdate(creditAlertPercent = 80)).first)
        // The edges are fine.
        assertEquals(HttpStatusCode.OK, f.patch(f.checking, AccountUpdate(lowBalanceCents = 1)).status)
        assertEquals(HttpStatusCode.OK, f.patch(f.checking, AccountUpdate(lowBalanceCents = 100_000_000)).status)
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditAlertPercent = 85)).status)
    }

    @Test fun `the V34 CHECKs accept exactly what BalanceAlertLevels allows`() = test { s ->
        val f = linked(s)
        fun accepted(column: String, value: Long): Boolean = runCatching {
            s.db.txBlocking { update("UPDATE accounts SET $column = ? WHERE id = ?::uuid", value, f.card) }
        }.isSuccess
        for (p in 0..100) assertEquals(BalanceAlertLevels.creditAllowed(p), accepted("credit_alert_percent", p.toLong()), "$p%")
        for (c in listOf(-1L, 0L, 1L, 5_000L, 250_000L, 100_000_000L, 100_000_001L)) {
            assertEquals(BalanceAlertLevels.lowAllowed(c), accepted("low_balance_cents", c), "$c")
        }
        assertTrue(BalanceAlertLevels.lowChoices.filterNotNull().all { accepted("low_balance_cents", it) })
        // The log takes the two new events.
        s.db.txBlocking {
            update(
                "INSERT INTO notification_log (person_id, event, ref_id, period, status) VALUES (?, 'credit_limit', 'a', 'p', 'silent'), (?, 'low_balance', 'a', 'p', 'silent')",
                f.mattId, f.mattId,
            )
        }
    }
}
