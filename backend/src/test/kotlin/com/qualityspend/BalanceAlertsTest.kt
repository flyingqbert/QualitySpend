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
 * Balance alerts (design/balance-alerts/plan.md §2, §8, §9, amended by custom-amounts.md: the near-limit alert is dollars
 * left, default 10% of the limit): E5 Near credit limit and E6 Low balance over the real app with a fake Plaid and a
 * [RecordingPushSender]. Everyone is in America/Chicago (UTC−6); the clock starts at noon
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

    /** Matt, linked (card at 10% used, so $9,000 left; its alert at the default $1,000 left; checking at $3,000), the first sync done (each account's silent first look), a phone registered. */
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

    @Test fun `a sync that leaves the amount or less sends once, and re-syncs send nothing`() = test { s ->
        val f = linked(s)
        f.sync(card(9_100.0), checking(3_000.0))
        val sent = sender.sent.single()
        val p = sent.payload
        assertEquals("tok-matt", sent.token)
        assertEquals(PushType.CreditLimit, p.type)
        assertEquals("credit_limit", p.channel)
        assertEquals("BCU card ending in 4417 is near its limit", p.title)
        assertEquals("It has $1,000 or less of credit left.", p.body)
        assertEquals("Card alert" to "A card is near its limit.", p.publicTitle to p.publicBody)
        assertEquals(f.card, p.accountId)
        assertTrue(PushPayload.KEYS.containsAll(p.build().keys))
        assertEquals(p, PushPayload.parse(p.build()))
        // No balance anywhere in it: not the $9,100 owed, not the $900 left (only the amount Matt set).
        assertTrue(p.build().values.none { "9,100" in it || "900" in it })
        val since = since(s, f.card)!!
        assertEquals(listOf(Row("credit_limit", f.card, since.toString(), "sent")), rows(s, f.mattId))

        f.sync() // the same balances again
        f.sync(card(9_400.0), checking(3_000.0)) // deeper into the same episode
        coroutineScope { List(2) { async { f.matt.post("/v1/connections/${f.item}/sync") } }.forEach { it.await() } } // a duplicate webhook
        assertEquals(1, sender.sent.size)
        assertEquals(since, since(s, f.card))
    }

    @Test fun `exactly 1,000_01 dollars left doesn't cross and exactly 1,000 does`() = test { s ->
        val f = linked(s)
        f.sync(card(8_999.99), checking(3_000.0)) // $1,000.01 left
        assertEquals(emptyList(), sender.sent)
        assertNull(since(s, f.card))
        f.sync(card(9_000.0), checking(3_000.0)) // $1,000.00 left
        assertEquals(listOf("BCU card ending in 4417 is near its limit"), sender.titles())
    }

    @Test fun `hysteresis, re-arming at the amount plus a tenth`() = test { s ->
        val f = linked(s)
        f.sync(card(9_000.0), checking(3_000.0))
        f.sync(card(8_950.0), checking(3_000.0)) // $1,050 left, under the $1,100 re-arm line: the episode goes on
        assertNotNull(since(s, f.card))
        f.sync(card(9_100.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)

        f.sync(card(8_900.0), checking(3_000.0)) // $1,100 left: re-armed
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

    @Test fun `nothing left at send time says it's at its limit`() = test { s ->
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
        // A typed-in $5,000 limit: $400 left, under the $1,000 kept from the bank's old limit. An edit never sends.
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditLimitCents = 500_000)).status)
        assertNotNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        // Back down, then up again by a sync: measured against the manual limit, not Plaid's $10,000.
        f.sync(card(1_000.0, available = 0.0, limit = 10_000.0), checking(3_000.0))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(4_600.0, available = 0.0, limit = 10_000.0), checking(3_000.0)) // $5,400 of Plaid's left, $400 of the manual
        assertEquals(listOf("BCU card ending in 4417 is near its limit"), sender.titles())
    }

    @Test fun `Plaid's available counts over limit minus current`() = test { s ->
        val f = linked(s)
        f.sync(card(8_000.0, available = 500.0), checking(3_000.0)) // $2,000 from the limit, but only $500 available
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

    @Test fun `an amount or limit edit writes silent rows and never sends`() = test { s ->
        val f = linked(s)
        f.sync(card(8_500.0), checking(3_000.0)) // $1,500 left at $1,000: nothing
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditAlertLeftCents = 200_000)).status)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        f.sync(card(8_600.0), checking(3_000.0)) // same episode
        assertEquals(emptyList(), sender.sent)
        // Lowering the amount under what's left ends it at once (no margin on an edit).
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 100_000))
        assertNull(since(s, f.card))
        // Off clears, and the DTO says so; it's stored as off (sticky), not never set.
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 200_000))
        val off: AccountDto = f.patch(f.card, AccountUpdate(clearCreditAlert = true)).body()
        assertNull(off.creditAlertLeftCents)
        assertEquals(true, creditOff(s, f.card))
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
        assertEquals(100_000L, item.accounts.single { it.type == "credit" }.creditAlertLeftCents) // 10% of $10,000
        assertNull(item.accounts.single { it.type == "depository" }.creditAlertLeftCents)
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

    @Test fun `a deferred row whose amount changed before send is rebuilt or dropped`() = test { s ->
        val f = linked(s)
        clock.set("2026-12-17T05:00:00Z")
        f.sync(card(9_200.0), checking(3_000.0)) // $800 left
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 150_000)) // still past: the same episode, the text says $1,500
        clock.set("2026-12-17T13:00:00Z")
        tick(s)
        assertEquals("It has $1,500 or less of credit left.", sender.sent.single().payload.body)

        sender.clear()
        clock.set("2026-12-19T05:00:00Z") // a night later, past the 24-hour flap window
        f.sync(card(1_000.0), checking(3_000.0))
        f.sync(card(9_200.0), checking(3_000.0))
        assertEquals("deferred", rows(s, f.mattId).last().status)
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 50_000)) // $800 left isn't $500 or less: the episode ends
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
        f.sync(card(8_500.0), checking(3_000.0)) // $1,500 left at $1,000: nothing
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 50_000))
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
            val patch = suspend { s.connections.updateAccount(f.userId, UUID.fromString(f.card), AccountUpdate(creditAlertLeftCents = 200_000)) }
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

    // ---------- PATCH errors (custom-amounts.md §5.2) and the server's CHECKs

    @Test fun `PATCH errors`() = test { s ->
        val f = linked(s)
        suspend fun err(account: String, u: AccountUpdate, client: HttpClient = f.matt): Pair<HttpStatusCode, ErrorResponse> =
            client.patch("/v1/accounts/$account") { setBody(u) }.let { it.status to it.body() }
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("bad_request", "Send an amount or clear it, not both.", "creditAlertLeftCents"),
            err(f.card, AccountUpdate(creditAlertLeftCents = 50_000, clearCreditAlert = true)),
        )
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("bad_request", BalanceAlertLevels.Errors.BOTH, "lowBalanceCents"),
            err(f.checking, AccountUpdate(lowBalanceCents = 100, clearLowBalance = true)),
        )
        for (c in listOf(0L, -1L, 100_000_001L)) {
            assertEquals(
                HttpStatusCode.BadRequest to ErrorResponse("invalid", "Enter an amount from $0.01 to $1,000,000.", "lowBalanceCents"),
                err(f.checking, AccountUpdate(lowBalanceCents = c)), "$c",
            )
            assertEquals(
                HttpStatusCode.BadRequest to ErrorResponse("invalid", "Enter an amount from $0.01 to $1,000,000.", "creditAlertLeftCents"),
                err(f.card, AccountUpdate(creditAlertLeftCents = c)), "$c",
            )
        }
        for (c in listOf(1_000_000L, 1_000_001L)) {
            assertEquals(
                HttpStatusCode.BadRequest to ErrorResponse("above_limit", "Enter an amount less than the $10,000.00 limit.", "creditAlertLeftCents"),
                err(f.card, AccountUpdate(creditAlertLeftCents = c)), "$c",
            )
        }
        // Checked against the limit the same PATCH leaves.
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("above_limit", "Enter an amount less than the $3,000.00 limit.", "creditAlertLeftCents"),
            err(f.card, AccountUpdate(creditLimitCents = 300_000, creditAlertLeftCents = 300_000)),
        )
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("not_credit", "Only cards and credit lines have this alert.", "creditAlertLeftCents"),
            err(f.checking, AccountUpdate(creditAlertLeftCents = 50_000)),
        )
        assertEquals(
            HttpStatusCode.BadRequest to ErrorResponse("not_depository", "Only checking and savings have this alert.", "lowBalanceCents"),
            err(f.card, AccountUpdate(lowBalanceCents = 50_000)),
        )
        // Nothing changed on a failed PATCH (checked before any write).
        assertEquals(100_000L, account(f).creditAlertLeftCents)
        assertNull(account(f).manualCreditLimitCents)
        val kim = join(f.matt, "kim")
        assertEquals("owner_only", err(f.card, AccountUpdate(creditAlertLeftCents = 50_000), kim).second.code)
        val other = clientFor("ann")
        assertEquals(HttpStatusCode.NotFound, err(f.card, AccountUpdate(creditAlertLeftCents = 50_000), other).first)
        assertEquals(HttpStatusCode.NotFound, err(UUID.randomUUID().toString(), AccountUpdate(creditAlertLeftCents = 50_000)).first)
        // The edges are fine, and a limit and an amount under it in one PATCH.
        assertEquals(HttpStatusCode.OK, f.patch(f.checking, AccountUpdate(lowBalanceCents = 1)).status)
        assertEquals(HttpStatusCode.OK, f.patch(f.checking, AccountUpdate(lowBalanceCents = 100_000_000)).status)
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditAlertLeftCents = 999_999)).status)
        assertEquals(HttpStatusCode.OK, f.patch(f.card, AccountUpdate(creditAlertLeftCents = 1)).status)
        val both: AccountDto = f.patch(f.card, AccountUpdate(creditLimitCents = 300_000, creditAlertLeftCents = 299_999)).body()
        assertEquals(300_000L to 299_999L, both.manualCreditLimitCents to both.creditAlertLeftCents)
    }

    @Test fun `a card with no limit can't take an amount`() = test { s ->
        plaid.accounts = listOf(card(4_600.0, available = 0.0, limit = null), checking(3_000.0))
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val visa = item.accounts.single { it.type == "credit" }
        val r = matt.patch("/v1/accounts/${visa.id}") { setBody(AccountUpdate(creditAlertLeftCents = 50_000)) }
        assertEquals(HttpStatusCode.BadRequest to ErrorResponse("no_limit", "Add a credit limit first.", "creditAlertLeftCents"), r.status to r.body<ErrorResponse>())
    }

    @Test fun `the CHECKs accept exactly what BalanceAlertLevels allows`() = test { s ->
        val f = linked(s)
        fun accepted(column: String, value: Long): Boolean = runCatching {
            s.db.txBlocking { update("UPDATE accounts SET $column = ? WHERE id = ?::uuid", value, f.card) }
        }.isSuccess
        for (c in listOf(-1L, 0L, 1L, 5_000L, 250_000L, 100_000_000L, 100_000_001L)) {
            assertEquals(BalanceAlertLevels.amountAllowed(c), accepted("low_balance_cents", c), "$c")
            assertEquals(BalanceAlertLevels.amountAllowed(c), accepted("credit_alert_left_cents", c), "$c")
        }
        s.db.txBlocking {
            update(
                "INSERT INTO notification_log (person_id, event, ref_id, period, status) VALUES (?, 'credit_limit', 'a', 'p', 'silent'), (?, 'low_balance', 'a', 'p', 'silent')",
                f.mattId, f.mattId,
            )
        }
    }

    // ---------- custom amounts (custom-amounts.md §2, §9)

    private fun account(f: Fam): AccountDto = kotlinx.coroutines.runBlocking {
        f.matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.single { it.id == f.card }
    }

    private fun creditOff(s: Services, account: String): Boolean? =
        s.db.txBlocking { one("SELECT credit_alert_off FROM accounts WHERE id = ?::uuid", account) { it.getBoolean(1) } }

    private fun left(s: Services, account: String): Long? =
        s.db.txBlocking { one("SELECT credit_alert_left_cents FROM accounts WHERE id = ?::uuid", account) { it.getObject(1) as Long? } }

    @Test fun `crossing 500 dollars left sends once - 520, 480, 540, 470 is one alert (re-arm at 550)`() = test { s ->
        val f = linked(s)
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 50_000))
        f.sync(card(9_480.0), checking(3_000.0)) // $520 left
        assertEquals(emptyList(), sender.sent)
        f.sync(card(9_520.0), checking(3_000.0)) // $480
        f.sync(card(9_460.0), checking(3_000.0)) // $540: under $550, same episode
        f.sync(card(9_530.0), checking(3_000.0)) // $470
        assertEquals(listOf("It has $500 or less of credit left."), sender.sent.map { it.payload.body })
        f.sync(card(9_450.0), checking(3_000.0)) // $550: re-armed
        assertNull(since(s, f.card))
    }

    @Test fun `off is sticky through a limit removed and re-added and a Plaid limit flapping`() = test { s ->
        val f = linked(s)
        f.patch(f.card, AccountUpdate(clearCreditAlert = true))
        f.sync(card(1_000.0, limit = null), checking(3_000.0)) // Plaid's limit goes away
        f.sync(card(1_000.0, limit = 10_000.0), checking(3_000.0)) // and comes back
        f.sync(card(1_000.0, limit = null), checking(3_000.0))
        f.sync(card(9_500.0, limit = 8_000.0), checking(3_000.0))
        f.patch(f.card, AccountUpdate(creditLimitCents = 500_000))
        f.patch(f.card, AccountUpdate(clearCreditLimit = true))
        f.patch(f.card, AccountUpdate(creditLimitCents = 600_000))
        assertNull(left(s, f.card))
        assertEquals(true, creditOff(s, f.card))
        assertNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
        // Only the owner's switch (an amount) turns it back on.
        val on: AccountDto = f.patch(f.card, AccountUpdate(creditAlertLeftCents = 60_000)).body()
        assertEquals(60_000L, on.creditAlertLeftCents)
        assertEquals(false, creditOff(s, f.card))
    }

    @Test fun `a BCU card with no limit stays never set until a limit is typed, which fills the default silently, once`() = test { s ->
        plaid.accounts = listOf(card(4_600.0, available = 0.0, limit = null), checking(3_000.0))
        val matt = clientFor("matt")
        matt.register("tok-matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val visa = item.accounts.single { it.type == "credit" }.id
        assertNull(item.accounts.single { it.type == "credit" }.creditAlertLeftCents)
        repeat(2) { clock.now = clock.now.plusSeconds(60); matt.post("/v1/connections/${item.id}/sync") }
        assertNull(left(s, visa))
        assertEquals(false, creditOff(s, visa))
        assertNull(since(s, visa))
        // The first typed limit: $500 (10% of $5,000); $400 left is past it, but the start is silent (an edit).
        val dto: AccountDto = matt.patch("/v1/accounts/$visa") { setBody(AccountUpdate(creditLimitCents = 500_000)) }.body()
        assertEquals(50_000L, dto.creditAlertLeftCents)
        assertNotNull(since(s, visa))
        assertEquals(emptyList(), sender.sent)
        // A later limit change keeps the amount (no refill).
        matt.patch("/v1/accounts/$visa") { setBody(AccountUpdate(creditLimitCents = 900_000)) }
        assertEquals(50_000L, left(s, visa))
    }

    @Test fun `a never-set card's first Plaid limit fills the default silently, and a flap doesn't change it`() = test { s ->
        plaid.accounts = listOf(card(9_500.0, available = 0.0, limit = null), checking(3_000.0))
        val matt = clientFor("matt")
        matt.register("tok-matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val visa = item.accounts.single { it.type == "credit" }.id
        clock.now = clock.now.plusSeconds(60); matt.post("/v1/connections/${item.id}/sync") // the silent first look
        assertNull(left(s, visa))
        plaid.accounts = listOf(card(9_500.0, limit = 10_000.0), checking(3_000.0)) // $500 left, under the new $1,000
        clock.now = clock.now.plusSeconds(60); matt.post("/v1/connections/${item.id}/sync")
        assertEquals(100_000L, left(s, visa))
        assertNotNull(since(s, visa))
        assertEquals(emptyList(), sender.sent)
        for (limit in listOf(null, 20_000.0, null, 10_000.0)) {
            plaid.accounts = listOf(card(9_500.0, limit = limit), checking(3_000.0))
            clock.now = clock.now.plusSeconds(60); matt.post("/v1/connections/${item.id}/sync")
        }
        assertEquals(100_000L, left(s, visa))
    }

    @Test fun `credit lines start off`() = test { s ->
        plaid.accounts = listOf(PlaidAccount("acc-heloc", "Home equity", null, "7788", "loan", "line of credit", PlaidBalances(1_000.0, null, 25_000.0, isoCurrencyCode = "USD")))
        val matt = clientFor("matt")
        val item: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        val heloc = item.accounts.single()
        assertNull(heloc.creditAlertLeftCents)
        assertEquals(true, creditOff(s, heloc.id))
        matt.post("/v1/connections/${item.id}/sync")
        assertNull(left(s, heloc.id))
        val on: AccountDto = matt.patch("/v1/accounts/${heloc.id}") { setBody(AccountUpdate(creditAlertLeftCents = 250_000)) }.body()
        assertEquals(250_000L, on.creditAlertLeftCents)
    }

    @Test fun `a limit lowered under the amount pauses it - kept, the episode ends, and a sync doesn't alert`() = test { s ->
        val f = linked(s)
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 200_000))
        f.sync(card(8_500.0), checking(3_000.0)) // $1,500 left: past $2,000
        assertNotNull(since(s, f.card))
        sender.clear()
        val paused: AccountDto = f.patch(f.card, AccountUpdate(creditLimitCents = 150_000)).body() // $1,500 ≤ $2,000
        assertEquals(200_000L, paused.creditAlertLeftCents)
        assertNull(since(s, f.card))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(1_450.0), checking(3_000.0)) // $50 left of the typed $1,500
        assertNull(since(s, f.card))
        // Plaid lowering it is the same.
        f.patch(f.card, AccountUpdate(clearCreditLimit = true))
        f.sync(card(1_900.0, limit = 2_000.0), checking(3_000.0))
        assertNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
        // A smaller amount clears the pause (an edit: silent).
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 15_000))
        assertNotNull(since(s, f.card))
        assertEquals(emptyList(), sender.sent)
    }

    @Test fun `saves apply in arrival order - off then amount is on, amount then off is off, on off on ends on`() = test { s ->
        val f = linked(s)
        f.patch(f.card, AccountUpdate(clearCreditAlert = true))
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 40_000))
        assertEquals(40_000L to false, left(s, f.card) to creditOff(s, f.card))
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 30_000))
        f.patch(f.card, AccountUpdate(clearCreditAlert = true))
        assertEquals(null to true, left(s, f.card) to creditOff(s, f.card))
        for (u in listOf(AccountUpdate(creditAlertLeftCents = 50_000), AccountUpdate(clearCreditAlert = true), AccountUpdate(creditAlertLeftCents = 60_000))) {
            f.patch(f.card, u)
        }
        assertEquals(60_000L to false, left(s, f.card) to creditOff(s, f.card))
    }

    @Test fun `the first sync after V35 (no credit_alert_checked_at) is silent even when alerts_checked_at is set`() = test { s ->
        val f = linked(s)
        // A V34 instance still serving during the rollout keeps alerts_checked_at set; only new code writes the marker.
        s.db.txBlocking { update("UPDATE accounts SET credit_alert_checked_at = NULL") }
        f.sync(card(9_500.0), checking(3_000.0))
        assertEquals(emptyList(), sender.sent)
        assertEquals(listOf("silent"), rows(s, f.mattId).map { it.status })
        assertNotNull(s.db.txBlocking { one("SELECT credit_alert_checked_at FROM accounts WHERE id = ?::uuid", f.card) { it.getTimestamp(1) } })
        // An open episode stays open through a silent look; it ends only past the re-arm line.
        s.db.txBlocking { update("UPDATE accounts SET credit_alert_checked_at = NULL") }
        val open = since(s, f.card)
        f.sync(card(9_400.0), checking(3_000.0))
        assertEquals(open, since(s, f.card))
        f.sync(card(1_000.0), checking(3_000.0))
        clock.now = clock.now.plusSeconds(25 * 3600)
        f.sync(card(9_500.0), checking(3_000.0))
        assertEquals(1, sender.sent.size)
    }

    // ---------- V35's conversion

    /** V35's two UPDATEs, re-run against whatever rows are set up (they only touch rows still never set). */
    private fun runV35Updates(s: Services) {
        val sql = javaClass.getResource("/db/migration/V35__balance_alert_amounts.sql")!!.readText()
        val statements = sql.lines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n").split(";")
            .map { it.trim() }.filter { it.startsWith("UPDATE") }
        assertEquals(2, statements.size)
        s.db.txBlocking { statements.forEach { update(it) } }
    }

    /** The conversion's rounding in Kotlin: (100 − percent)% of the limit, like `BalanceAlertLevels.defaultLeftCents`. */
    private fun leftFromPercent(percent: Int, limit: Long): Long? {
        if (limit <= 1) return null
        val share = limit * (100 - percent)
        val tens = maxOf((share + 50_000) / 100_000 * 1_000, 1_000)
        return minOf(if (tens < limit) tens else maxOf((share + 50) / 100, 1), BalanceAlertLevels.MAX_CENTS)
    }

    private fun setV34(s: Services, account: String, type: String, percent: Int?, plaid: Long?, manual: Long?) = s.db.txBlocking {
        update(
            """UPDATE accounts SET type = ?, credit_alert_percent = ?, credit_limit = ?, credit_limit_manual = ?,
                   credit_alert_left_cents = NULL, credit_alert_off = false WHERE id = ?::uuid""",
            type, percent, plaid, manual, account,
        )
    }

    @Test fun `V35 converts each card's percent to dollars left, and keeps off cards and credit lines off`() = test { s ->
        val f = linked(s)
        data class Case(val type: String, val percent: Int?, val plaid: Long?, val manual: Long?, val left: Long?, val off: Boolean)
        val cases = listOf(
            Case("credit", 90, 500_000, null, 50_000, false), // 90% of $5,000 → $500
            Case("credit", 80, 735_000, null, 147_000, false), // 80% of $7,350 → $1,470
            Case("credit", 90, 1_000_000, 300_000, 30_000, false), // the manual limit wins
            Case("credit", 90, null, null, null, false), // no limit: never set, reconcile fills it later
            Case("credit", null, 500_000, null, null, true), // off under V34 stays off
            Case("loan", null, 2_500_000, null, null, true), // a HELOC never turned on
            Case("credit", 95, 1_000, null, 50, false), // a $10 limit: cents
        )
        for (c in cases) {
            setV34(s, f.card, c.type, c.percent, c.plaid, c.manual)
            runV35Updates(s)
            assertEquals(c.left to c.off, left(s, f.card) to creditOff(s, f.card), "$c")
        }
        // The SQL agrees with the Kotlin rounding everywhere.
        for (limit in listOf(2L, 3L, 99L, 1_000L, 1_001L, 1_999L, 10_000L, 25_000L, 333_333L, 500_000L, 735_000L, 1_234_567L, 2_000_000_000L)) {
            for (p in (50..95 step 5)) {
                setV34(s, f.card, "credit", p, limit, null)
                runV35Updates(s)
                assertEquals(leftFromPercent(p, limit), left(s, f.card), "$p% of $limit")
                assertTrue(left(s, f.card)!! < limit)
            }
        }
    }

    @Test fun `new code doesn't read or write credit_alert_percent`() = test { s ->
        val f = linked(s)
        s.db.txBlocking { update("UPDATE accounts SET credit_alert_percent = 50 WHERE id = ?::uuid", f.card) }
        f.patch(f.card, AccountUpdate(clearCreditAlert = true))
        f.patch(f.card, AccountUpdate(creditAlertLeftCents = 70_000))
        assertEquals(50, s.db.txBlocking { one("SELECT credit_alert_percent FROM accounts WHERE id = ?::uuid", f.card) { it.getInt(1) } })
        f.sync(card(9_350.0), checking(3_000.0)) // $650 left: past $700 (a 50% level would not be)
        assertEquals(1, sender.sent.size)
    }
}
