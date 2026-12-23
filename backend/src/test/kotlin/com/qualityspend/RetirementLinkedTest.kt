package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidBalances
import com.qualityspend.service.RETIREMENT_SUBTYPES
import com.qualityspend.service.retirementAccountLabel
import com.qualityspend.service.retirementAccountUnmarked
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.CreatedInviteDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementLinkResultDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementPreviewPersonDto
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.display.RETIREMENT_ACCOUNT_SUBTYPES
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import com.qualityspend.support.testServices
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Retirement balances from Plaid (design/retirement-balances/plan.md §9, phase R1): links, the overlay, release, refresh. */
class RetirementLinkedTest {

    private val matt = CreateRetirementPersonRequest(
        name = "Matt", birthMonth = "1979-09", salaryCents = 18_219_900, contributionBp = 0, matchBp = 10_000, matchUpToBp = 0,
        balanceCents = 100_000, stopWorkMonth = "2035-09", withdrawalAge = 60, retirementYears = 40,
    )
    private val kelly = CreateRetirementPersonRequest(
        name = "Kelly", birthMonth = "1981-07", salaryCents = 10_294_800, contributionBp = 400, matchBp = 7_500, matchUpToBp = 400,
        balanceCents = 200_000, stopWorkMonth = "2037-07", withdrawalAge = 60, retirementYears = 40,
    )

    private fun inv(id: String, mask: String, subtype: String?, current: Double?, type: String = "investment", asOf: String? = null) =
        PlaidAccount(id, "Plaid name $mask", null, mask, type, subtype, PlaidBalances(current = current, lastUpdatedDatetime = asOf))

    /** Fidelity ("pub1"): a 401(k), a Roth IRA, and accounts that never count. Vanguard ("pub2"): an IRA and an unmarked one. */
    private fun plaid() = FakePlaid().apply {
        accountsByToken["pub1"] = listOf(
            inv("f-401k", "3318", "401k", 612_400.12),
            inv("f-roth", "0912", "roth", 395_300.46),
            inv("f-529", "5555", "529", 32_410.0),
            inv("f-hsa", "6666", "hsa", 4_000.0),
            inv("f-brokerage", "7777", "brokerage", 9_000.0),
            PlaidAccount("f-card", "Visa", null, "4417", "credit", "credit card", PlaidBalances(412.38, 4587.62, 5000.0)),
        )
        accountsByToken["pub2"] = listOf(
            inv("v-ira", "5521", "ira", 416_672.81),
            inv("v-other", "4402", "other", 28_115.0),
        )
        accountsByToken["pubS"] = listOf(inv("s-401k", "9001", "401k", 1_000.0))
    }

    private class Fixture(val plaid: FakePlaid, val services: Services, val clock: TestClock)

    /** The server's clock is fixed a few weeks after any real sync time, so synced balances grow by a known amount. */
    private fun test(block: suspend ApplicationTestBuilder.(Fixture) -> Unit) {
        val plaid = plaid()
        val clock = TestClock(Instant.now().plus(java.time.Duration.ofDays(20)))
        apiTest(plaid, clock = clock) { s -> block(Fixture(plaid, s, clock)) }
    }

    // ---------- helpers ----------

    private suspend fun HttpClient.bank(token: String, name: String): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest(token, institutionName = name)) }.body()
        assertEquals(HttpStatusCode.OK, post("/v1/connections/${item.id}/sync").status)
        return item
    }

    private suspend fun HttpClient.sync(bank: ConnectionDto) = post("/v1/connections/${bank.id}/sync")

    private suspend fun HttpClient.add(req: CreateRetirementPersonRequest): RetirementPersonDto {
        val r = post("/v1/retirement/people") { setBody(req) }
        assertEquals(HttpStatusCode.Created, r.status)
        val p: RetirementPersonDto = r.body()
        // Typed long before any sync, so a synced snapshot is always the newer value.
        sql("UPDATE retirement_people SET balance_updated_at = '2026-11-03T18:00:00Z' WHERE id = ?::uuid", p.id)
        return p
    }

    private suspend fun HttpClient.plan(): RetirementDto = get("/v1/retirement").body()
    private suspend fun HttpClient.person(id: String): RetirementPersonDto = plan().people.single { it.id == id }
    private suspend fun HttpClient.linkCall(person: String, account: String): HttpResponse = put("/v1/retirement/people/$person/accounts/$account")
    private suspend fun HttpClient.unlinkCall(person: String, account: String): HttpResponse = delete("/v1/retirement/people/$person/accounts/$account")
    private suspend fun HttpClient.link(person: String, account: String): RetirementLinkResultDto =
        linkCall(person, account).also { assertEquals(HttpStatusCode.OK, it.status) }.body()
    private suspend fun HttpClient.unlink(person: String, account: String): RetirementLinkResultDto =
        unlinkCall(person, account).also { assertEquals(HttpStatusCode.OK, it.status) }.body()

    private fun ConnectionDto.id(mask: String): String = accounts.single { it.mask == mask }.id

    private suspend fun HttpResponse.code(): String = body<ErrorResponse>().code

    private fun sql(statement: String, vararg params: Any?) = runBlocking { TestDb.db.tx { update(statement, *params) } }

    private fun <T> read(q: String, vararg params: Any?, map: (java.sql.ResultSet) -> T): T? = runBlocking { TestDb.db.tx { one(q, *params, map = map) } }

    private fun syncedAt(accountId: String): Instant = read("SELECT balance_updated_at FROM accounts WHERE id = ?::uuid", accountId) { it.getTimestamp(1).toInstant() }!!

    private fun cents(dollars: Double) = Math.round(dollars * 100)

    // ---------- eligibility ----------

    @Test fun `the server's list labels each subtype, groups unmarked ones and refuses the rest`() {
        val expected = mapOf(
            "401a" to "401(a)", "401k" to "401(k)", "403b" to "403(b)", "457b" to "457(b)", "roth 401k" to "Roth 401(k)",
            "thrift savings plan" to "TSP", "profit sharing plan" to "Profit sharing", "ira" to "IRA", "roth" to "Roth IRA",
            "sep ira" to "SEP IRA", "simple ira" to "SIMPLE IRA", "sarsep" to "SARSEP", "keogh" to "Keogh", "pension" to "Pension",
            "retirement" to "Retirement",
        )
        assertEquals(expected, RETIREMENT_SUBTYPES)
        assertEquals(expected.keys, RETIREMENT_ACCOUNT_SUBTYPES, "Accounts' Retirement group (shared) lists the same subtypes")
        expected.forEach { (subtype, label) ->
            assertEquals(label, retirementAccountLabel("investment", subtype))
            assertEquals(label, retirementAccountLabel("brokerage", subtype.uppercase()), "legacy type, any case")
            assertEquals(false, retirementAccountUnmarked(subtype))
        }
        for (unmarked in listOf(null, "other", "non-taxable brokerage account")) {
            assertEquals("Investment", retirementAccountLabel("investment", unmarked))
            assertEquals(true, retirementAccountUnmarked(unmarked))
        }
        for (never in listOf("529", "education savings account", "hsa", "brokerage", "ugma", "utma", "stock plan", "crypto exchange",
            "trust", "mutual fund", "fixed annuity", "variable annuity", "life insurance", "gic", "rrsp", "tfsa", "isa", "sipp", "lira")) {
            assertNull(retirementAccountLabel("investment", never), never)
        }
        assertNull(retirementAccountLabel("depository", "401k"), "only investment accounts")
        assertNull(retirementAccountLabel("credit", null))
    }

    @Test fun `eligible accounts list retirement ones first, leave out hidden, 529 and HSA, and those can't be linked`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)

        val offered = c.plan().eligibleAccounts
        assertEquals(listOf("401(k) 3318 false", "Roth IRA 0912 false", "IRA 5521 false", "Investment 4402 true"), offered.map { "${it.label} ${it.mask} ${it.unmarked}" })
        assertEquals(listOf("Fidelity", "Fidelity", "Vanguard", "Vanguard"), offered.map { it.institutionName })
        assertEquals(cents(612_400.12), offered[0].balanceCents)
        assertEquals("connected", offered[0].itemStatus)
        assertTrue(offered.all { it.personId == null && !it.balanceAsOf && it.balanceDate != null })

        for (mask in listOf("5555", "6666", "7777", "4417")) {
            val r = c.linkCall(m.id, fidelity.id(mask))
            assertEquals(HttpStatusCode.BadRequest, r.status, mask)
            assertEquals("not_retirement", r.code())
        }
        assertEquals(HttpStatusCode.OK, c.patch("/v1/accounts/${vanguard.id("4402")}") { setBody(AccountUpdate(shown = false)) }.status)
        assertEquals(listOf("3318", "0912", "5521"), c.plan().eligibleAccounts.map { it.mask })
        val hidden = c.linkCall(m.id, vanguard.id("4402"))
        assertEquals(HttpStatusCode.BadRequest, hidden.status)
        assertEquals("This account can't count toward retirement.", hidden.body<ErrorResponse>().message)
    }

    // ---------- ownership ----------

    @Test fun `links stay inside the household, members can't change them and see no hidden accounts`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        val sam = clientFor("sam")
        val samBank = sam.bank("pubS", "Sam's bank")
        val s = sam.add(kelly.copy(name = "Sam"))

        // Another household's person with your account, and your person with another household's account.
        assertEquals(HttpStatusCode.NotFound, c.linkCall(s.id, fidelity.id("3318")).status)
        assertEquals(HttpStatusCode.NotFound, c.linkCall(m.id, samBank.id("9001")).status)
        assertEquals(HttpStatusCode.NotFound, c.unlinkCall(m.id, samBank.id("9001")).status)
        assertEquals(HttpStatusCode.NotFound, sam.linkCall(s.id, fidelity.id("3318")).status)
        assertEquals(HttpStatusCode.NotFound, c.linkCall(UUID.randomUUID().toString(), fidelity.id("3318")).status)
        assertEquals(HttpStatusCode.BadRequest, c.linkCall(m.id, "not-a-uuid").status)
        assertEquals(listOf("9001"), sam.plan().eligibleAccounts.map { it.mask })

        // A member reads the same plan, but linking is the owner's.
        val ana = clientFor("ana")
        val invite: CreatedInviteDto = c.post("/v1/family/invites") { setBody(CreateInviteRequest("ana@example.dev")) }.body()
        assertEquals(HttpStatusCode.OK, ana.post("/v1/family/join") { setBody(JoinFamilyRequest(invite.code)) }.status)
        c.link(m.id, fidelity.id("3318"))
        c.patch("/v1/accounts/${fidelity.id("0912")}") { setBody(AccountUpdate(shown = false)) }
        val put = ana.linkCall(m.id, fidelity.id("0912"))
        assertEquals(HttpStatusCode.Forbidden, put.status)
        assertEquals("owner_only", put.code())
        assertEquals("owner_only", ana.unlinkCall(m.id, fidelity.id("3318")).code())
        val seen = ana.plan()
        assertEquals(listOf("3318"), seen.eligibleAccounts.map { it.mask })
        assertEquals(m.id, seen.eligibleAccounts.single().personId)
        assertEquals("linked", seen.people.single().balanceSource)
        assertEquals(c.plan(), seen)
    }

    @Test fun `one person per account is the database's rule too, so account_taken can't be skipped past`() = test { _ ->
        // link() answers 409 account_taken if its insert finds the account linked; under the household lock that can't
        // happen through the API, so this checks the constraint that insert relies on.
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        val k = c.add(kelly)
        c.link(m.id, fidelity.id("3318"))
        val err = runCatching {
            sql("INSERT INTO retirement_person_accounts (person_id, account_id) VALUES (?::uuid, ?::uuid)", k.id, fidelity.id("3318"))
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(generateSequence(err) { it.cause }.any { it is java.sql.SQLException && it.sqlState == "23505" }, "unique violation: $err")
        assertEquals(0, sql(
            "INSERT INTO retirement_person_accounts (person_id, account_id) VALUES (?::uuid, ?::uuid) ON CONFLICT (account_id) DO NOTHING",
            k.id, fidelity.id("3318"),
        ), "the insert link() makes is a no-op, which is what sends it to account_taken")
        assertEquals(listOf(fidelity.id("3318")), c.person(m.id).accountIds)
        assertEquals(emptyList(), c.person(k.id).accountIds)
    }

    @Test fun `link and unlink are idempotent`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        val first = c.link(m.id, fidelity.id("3318"))
        val again = c.link(m.id, fidelity.id("3318"))
        assertEquals(first.copy(change = again.change), again)
        assertNull(again.change.movedFrom)
        assertEquals(listOf(fidelity.id("3318")), again.people.single().accountIds)
        assertEquals(m.id, again.eligibleAccounts.first { it.mask == "3318" }.personId)

        val off = c.unlink(m.id, fidelity.id("3318"))
        assertEquals(m.id, off.change.releasedPersonId)
        val offAgain = c.unlink(m.id, fidelity.id("3318"))
        assertNull(offAgain.change.releasedPersonId)
        assertEquals(off.people, offAgain.people)
        assertEquals("typed", offAgain.people.single().balanceSource)
    }

    // ---------- the overlay ----------

    @Test fun `a linked balance is the sum dated by the oldest snapshot, prefers Plaid's as-of time and drives the projection`() = test { f ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        c.link(m.id, fidelity.id("3318"))
        val linked = c.link(m.id, fidelity.id("0912")).people.single()
        assertEquals("linked", linked.balanceSource)
        assertEquals(cents(612_400.12) + cents(395_300.46), linked.balanceCents)
        assertEquals(listOf(fidelity.id("3318"), fidelity.id("0912")), linked.accountIds)
        assertEquals(false, linked.balanceAsOf)
        assertNull(linked.paused)
        val oldest = minOf(syncedAt(fidelity.id("3318")), syncedAt(fidelity.id("0912")))
        assertEquals(oldest.toString(), linked.balanceUpdatedAt)

        // The projection starts from the overlay, not the typed $1,000.
        val plan = c.plan()
        assertEquals(linked.balanceCents, plan.projection!!.balanceTodayCents)
        val expected = RetirementMath.projectionDto(plan.people.map { it.domain(f.clock.now) }, RetirementSettings(), kotlinx.datetime.YearMonth.parse(plan.projection!!.asOfMonth))
        assertEquals(expected, plan.projection)

        // Plaid's own time wins over our sync time, and the oldest of them dates the total.
        f.plaid.accountsByToken["pub1"] = f.plaid.accountsByToken["pub1"]!!.map {
            when (it.accountId) {
                "f-401k" -> it.copy(balances = it.balances!!.copy(lastUpdatedDatetime = "2026-12-16T09:30:00-06:00"))
                "f-roth" -> it.copy(balances = it.balances!!.copy(lastUpdatedDatetime = "2026-12-15T12:00:00Z"))
                else -> it
            }
        }
        val before = read("SELECT updated_at FROM retirement_people WHERE id = ?::uuid", m.id) { it.getTimestamp(1).toInstant() }
        c.sync(fidelity)
        val asOf = c.person(m.id)
        assertEquals(true, asOf.balanceAsOf)
        assertEquals("2026-12-15T12:00:00Z", asOf.balanceUpdatedAt)
        val account = c.plan().eligibleAccounts.first { it.mask == "3318" }
        assertEquals("2026-12-16T15:30:00Z", account.balanceDate)
        assertEquals(true, account.balanceAsOf)
        // A sync never writes the person.
        assertEquals(before, read("SELECT updated_at FROM retirement_people WHERE id = ?::uuid", m.id) { it.getTimestamp(1).toInstant() })
        assertEquals(100_000L, read("SELECT balance_cents FROM retirement_people WHERE id = ?::uuid", m.id) { it.getLong(1) })

        // One account without an as-of time: the person's date is "synced", not "as of".
        f.plaid.accountsByToken["pub1"] = f.plaid.accountsByToken["pub1"]!!.map {
            if (it.accountId == "f-roth") it.copy(balances = it.balances!!.copy(lastUpdatedDatetime = null)) else it
        }
        c.sync(fidelity)
        assertEquals(false, c.person(m.id).balanceAsOf)

        // A linked person can't take a typed balance; other fields still save.
        val typed = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = 5)) }
        assertEquals(HttpStatusCode.Conflict, typed.status)
        assertEquals("balance_linked", typed.code())
        assertEquals("This balance syncs from linked accounts.", typed.body<ErrorResponse>().message)
        val renamed: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(name = "Matthew")) }.body()
        assertEquals("linked", renamed.balanceSource)
        assertEquals(linked.balanceCents, renamed.balanceCents)

        // The preview reads through the same overlay.
        val preview: RetirementDto = c.post("/v1/retirement/preview") {
            setBody(RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(id = m.id, stopWorkMonth = "2036-09"))))
        }.body()
        assertEquals(linked.balanceCents, preview.people.single().balanceCents)
        assertEquals("linked", preview.people.single().balanceSource)
        assertEquals(c.plan().eligibleAccounts, preview.eligibleAccounts)
        // A typed balance for a Linked person is refused, as PATCH refuses it.
        val typedPreview = c.post("/v1/retirement/preview") {
            setBody(RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(id = m.id, balanceCents = 5))))
        }
        assertEquals(HttpStatusCode.Conflict, typedPreview.status)
        assertEquals("balance_linked", typedPreview.code())
        assertEquals("This balance syncs from linked accounts.", typedPreview.body<ErrorResponse>().message)
    }

    @Test fun `paused picks re-auth, then hidden, then missing, then no balance`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)
        for (a in listOf(fidelity.id("3318"), fidelity.id("0912"), vanguard.id("5521"), vanguard.id("4402"))) c.link(m.id, a)
        sql("UPDATE accounts SET missing_since = now() WHERE id = ?::uuid", vanguard.id("5521"))
        sql("UPDATE accounts SET balance_current = NULL WHERE id = ?::uuid", vanguard.id("4402"))
        sql("UPDATE accounts SET shown = false WHERE id = ?::uuid", fidelity.id("0912"))
        sql("UPDATE plaid_items SET status = 'login_required' WHERE id = ?::uuid", fidelity.id)

        fun check(p: RetirementPersonDto, reason: String, account: String, bank: ConnectionDto, label: String, name: String) {
            assertEquals("paused", p.balanceSource)
            val paused = assertNotNull(p.paused)
            assertEquals(reason, paused.reason)
            assertEquals(account, paused.accountId)
            assertEquals(bank.id, paused.itemId)
            assertEquals(label, paused.accountLabel)
            assertEquals(name, paused.institutionName)
        }
        check(c.person(m.id), "reauth", fidelity.id("3318"), fidelity, "401(k) ••3318", "Fidelity")
        assertEquals("needs_reauth", c.plan().eligibleAccounts.first { it.mask == "3318" }.itemStatus)
        sql("UPDATE plaid_items SET status = 'pending_disconnect' WHERE id = ?::uuid", fidelity.id)
        assertEquals("reauth", c.person(m.id).paused!!.reason)
        sql("UPDATE plaid_items SET status = 'connected' WHERE id = ?::uuid", fidelity.id)
        check(c.person(m.id), "hidden", fidelity.id("0912"), fidelity, "Roth IRA ••0912", "Fidelity")
        // A hidden link isn't offered; it only shows as the person's reason.
        assertEquals(listOf("3318", "5521", "4402"), c.plan().eligibleAccounts.map { it.mask })
        sql("UPDATE accounts SET shown = true WHERE id = ?::uuid", fidelity.id("0912"))
        check(c.person(m.id), "missing", vanguard.id("5521"), vanguard, "IRA ••5521", "Vanguard")
        sql("UPDATE accounts SET missing_since = NULL WHERE id = ?::uuid", vanguard.id("5521"))
        val noBalance = c.person(m.id)
        check(noBalance, "no_balance", vanguard.id("4402"), vanguard, "Investment ••4402", "Vanguard")
        // No balance: its last value is gone, so the typed one stays.
        assertEquals(100_000L, noBalance.balanceCents)
        assertEquals("2026-11-03T18:00:00Z", noBalance.balanceUpdatedAt)
        c.sync(vanguard)
        assertEquals("linked", c.person(m.id).balanceSource)
    }

    @Test fun `while paused the newest of a typed balance and the last synced total wins`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, fidelity.id("0912"))
        val synced = cents(612_400.12) + cents(395_300.46)
        sql("UPDATE accounts SET shown = false WHERE id = ?::uuid", fidelity.id("0912"))
        val paused = c.person(m.id)
        assertEquals("paused", paused.balanceSource)
        assertEquals(synced, paused.balanceCents, "the last synced total, hidden account included")

        // A balance typed while paused is a transition, and the newer value.
        Thread.sleep(5)
        val typed: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = 777_00)) }.body()
        assertEquals("paused", typed.balanceSource)
        assertEquals(777_00L, typed.balanceCents)
        assertEquals(typed, c.person(m.id))

        // A later sync brings a newer snapshot: it replaces the typed value (still paused: the account is still hidden).
        Thread.sleep(5)
        c.sync(fidelity)
        val after = c.person(m.id)
        assertEquals("paused", after.balanceSource)
        assertEquals(synced, after.balanceCents)
        assertEquals(minOf(syncedAt(fidelity.id("3318")), syncedAt(fidelity.id("0912"))).toString(), after.balanceUpdatedAt)
        sql("UPDATE accounts SET shown = true WHERE id = ?::uuid", fidelity.id("0912"))
        assertEquals("linked", c.person(m.id).balanceSource)
    }

    @Test fun `a negative account shows as reported and a total below zero is zero`() = test { f ->
        val c = clientFor("matt")
        f.plaid.accountsByToken["pub1"] = listOf(inv("f-401k", "3318", "401k", -120.0), inv("f-roth", "0912", "roth", 50.0))
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        c.link(m.id, fidelity.id("3318"))
        val r = c.link(m.id, fidelity.id("0912"))
        assertEquals(-12_000L, r.eligibleAccounts.first { it.mask == "3318" }.balanceCents)
        assertEquals(0L, r.people.single().balanceCents)
        assertEquals("linked", r.people.single().balanceSource)
        assertEquals(0L, r.projection!!.balanceTodayCents)

        f.plaid.accountsByToken["pub1"] = listOf(inv("f-401k", "3318", "401k", -120.0), inv("f-roth", "0912", "roth", 395_300.46))
        c.sync(fidelity)
        assertEquals(cents(395_300.46) - 12_000, c.person(m.id).balanceCents)
    }

    // ---------- move ----------

    @Test fun `moving someone's last account releases them at their total, and Undo leaves the mover typed at the synced number`() = test { _ ->
        val c = clientFor("matt")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)
        val k = c.add(kelly)
        val ira = vanguard.id("5521")
        val kellyLinked = c.link(k.id, ira).people.single { it.id == k.id }
        assertEquals(cents(416_672.81), kellyLinked.balanceCents)

        val moved = c.link(m.id, ira)
        assertEquals(k.id, moved.change.movedFrom)
        assertEquals(k.id, moved.change.releasedPersonId)
        val kellyAfter = moved.people.single { it.id == k.id }
        assertEquals("typed", kellyAfter.balanceSource)
        assertEquals(kellyLinked.balanceCents, kellyAfter.balanceCents)
        assertEquals(kellyLinked.balanceUpdatedAt, kellyAfter.balanceUpdatedAt)
        assertEquals(emptyList(), kellyAfter.accountIds)
        assertEquals("moved", kellyAfter.released!!.kind)
        assertEquals("IRA ••5521", kellyAfter.released!!.name)
        val mattAfter = moved.people.single { it.id == m.id }
        assertEquals("linked", mattAfter.balanceSource)
        assertEquals(listOf(ira), mattAfter.accountIds)
        assertEquals(m.id, moved.eligibleAccounts.first { it.accountId == ira }.personId)

        // Undo: Kelly is linked again, note cleared; Matt's only link went, so he's typed at the synced number (not $1,000).
        val undo = c.link(k.id, ira)
        assertEquals(m.id, undo.change.movedFrom)
        assertEquals(m.id, undo.change.releasedPersonId)
        val kellyBack = undo.people.single { it.id == k.id }
        assertEquals("linked", kellyBack.balanceSource)
        assertNull(kellyBack.released)
        assertEquals(kellyLinked.balanceCents, kellyBack.balanceCents)
        val mattTyped = undo.people.single { it.id == m.id }
        assertEquals("typed", mattTyped.balanceSource)
        assertEquals(cents(416_672.81), mattTyped.balanceCents)
        assertEquals("moved", mattTyped.released!!.kind)

        // Not the last account: nobody is released.
        c.link(k.id, vanguard.id("4402"))
        val second = c.link(m.id, vanguard.id("4402"))
        assertEquals(k.id, second.change.movedFrom)
        assertNull(second.change.releasedPersonId)
        assertEquals("linked", second.people.single { it.id == k.id }.balanceSource)
        assertNull(second.people.single { it.id == m.id }.released, "a new link clears the note")
    }

    @Test fun `concurrent moves end with one owner and consistent release flags, and a typed save and a link serialize`() = test { _ ->
        val c = clientFor("matt")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)
        val k = c.add(kelly)
        val ira = vanguard.id("5521")
        repeat(5) {
            c.link(k.id, ira)
            val results = coroutineScope {
                val a = async { c.link(m.id, ira) }
                val b = async { c.link(m.id, ira) }
                listOf(a.await(), b.await())
            }
            assertEquals(1, results.count { it.change.movedFrom == k.id }, "exactly one of them moved it")
            val plan = c.plan()
            assertEquals(listOf(ira), plan.people.single { it.id == m.id }.accountIds)
            val kel = plan.people.single { it.id == k.id }
            assertEquals(emptyList(), kel.accountIds)
            assertEquals("moved", kel.released?.kind)
            assertEquals(1L, read("SELECT count(*) FROM retirement_person_accounts WHERE account_id = ?::uuid", ira) { it.getLong(1) })

            // Both directions at once: whoever ends up with it, the other one has no links and is typed.
            val both = coroutineScope {
                val a = async { c.link(k.id, ira) }
                val b = async { c.link(m.id, ira) }
                listOf(a.await(), b.await())
            }
            assertTrue(both.all { it.people.size == 2 })
            val end = c.plan()
            val owners = end.people.filter { ira in it.accountIds }
            assertEquals(1, owners.size)
            val other = end.people.single { it.id != owners.single().id }
            assertEquals("typed", other.balanceSource)
            assertEquals(emptyList(), other.accountIds)
            if (owners.single().id == k.id) c.link(m.id, ira)
            c.unlink(m.id, ira)
        }

        // A typed save racing a link: either the save lands first (then the link wins) or it's refused; never a mix.
        repeat(5) { i ->
            val statuses = coroutineScope {
                val save = async { c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = 1_000L + i)) }.status }
                val link = async { c.linkCall(m.id, ira).status }
                listOf(save.await(), link.await())
            }
            assertTrue(statuses[0] == HttpStatusCode.OK || statuses[0] == HttpStatusCode.Conflict, statuses.toString())
            assertEquals(HttpStatusCode.OK, statuses[1])
            val p = c.person(m.id)
            assertEquals("linked", p.balanceSource)
            assertNull(p.released)
            c.unlink(m.id, ira)
        }
    }

    // ---------- release ----------

    @Test fun `unlinking a bank releases its people at the total they showed and clears all their links`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)
        val k = c.add(kelly)
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, fidelity.id("0912"))
        c.link(k.id, vanguard.id("5521"))
        val before = c.person(m.id)
        val kellyBefore = c.person(k.id)

        assertEquals(HttpStatusCode.NoContent, c.delete("/v1/connections/${fidelity.id}").status)
        val after = c.person(m.id)
        assertEquals("typed", after.balanceSource)
        assertEquals(before.balanceCents, after.balanceCents)
        assertEquals(before.balanceUpdatedAt, after.balanceUpdatedAt)
        assertEquals(emptyList(), after.accountIds)
        assertEquals("unlinked", after.released!!.kind)
        assertEquals("Fidelity", after.released!!.name)
        assertEquals(kellyBefore, c.person(k.id), "someone with no link to that bank is untouched")

        // A typed save clears the note; so does a new link.
        val typed: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = after.balanceCents)) }.body()
        assertNull(typed.released)
        assertNull(read("SELECT released_kind FROM retirement_people WHERE id = ?::uuid", m.id) { it.getString(1) })
        c.delete("/v1/connections/${vanguard.id}")
        assertEquals("unlinked", c.person(k.id).released!!.kind)
        val again = c.bank("pub2", "Vanguard")
        val relinked = c.link(k.id, again.id("4402")).people.single { it.id == k.id }
        assertNull(relinked.released)
        assertNull(read("SELECT links_released_at FROM retirement_people WHERE id = ?::uuid", k.id) { it.getTimestamp(1) })
    }

    @Test fun `release keeps the paused total - hidden, missing, no balance, and a second link paused at another bank`() = test { f ->
        val c = clientFor("matt")
        val m = c.add(matt)
        val both = cents(612_400.12) + cents(395_300.46)

        // Paused, hidden: the hidden account's last balance is part of what's kept.
        var fidelity = c.bank("pub1", "Fidelity")
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, fidelity.id("0912"))
        c.patch("/v1/accounts/${fidelity.id("0912")}") { setBody(AccountUpdate(shown = false)) }
        assertEquals("hidden", c.person(m.id).paused!!.reason)
        c.delete("/v1/connections/${fidelity.id}")
        assertEquals(both, c.person(m.id).balanceCents)
        assertEquals("typed", c.person(m.id).balanceSource)

        // Paused, missing: Plaid stopped listing the Roth IRA; its last balance still counts.
        fidelity = c.bank("pub1", "Fidelity")
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, fidelity.id("0912"))
        val listed = f.plaid.accountsByToken["pub1"]!!
        f.plaid.accountsByToken["pub1"] = listed.filterNot { it.accountId == "f-roth" }
        c.sync(fidelity)
        assertEquals("missing", c.person(m.id).paused!!.reason)
        c.delete("/v1/connections/${fidelity.id}")
        assertEquals(both, c.person(m.id).balanceCents)
        f.plaid.accountsByToken["pub1"] = listed

        // Paused, no balance: the typed value is kept.
        sql("UPDATE retirement_people SET balance_cents = 4242, balance_updated_at = '2026-11-03T18:00:00Z' WHERE id = ?::uuid", m.id)
        fidelity = c.bank("pub1", "Fidelity")
        c.link(m.id, fidelity.id("3318"))
        sql("UPDATE accounts SET balance_current = NULL WHERE id = ?::uuid", fidelity.id("3318"))
        assertEquals("no_balance", c.person(m.id).paused!!.reason)
        c.delete("/v1/connections/${fidelity.id}")
        val noBalance = c.person(m.id)
        assertEquals(4242L, noBalance.balanceCents)
        assertEquals("2026-11-03T18:00:00Z", noBalance.balanceUpdatedAt)

        // A second link at another bank, paused for re-auth: every link goes, its last balance is in the kept total.
        fidelity = c.bank("pub1", "Fidelity")
        val vanguard = c.bank("pub2", "Vanguard")
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, vanguard.id("5521"))
        sql("UPDATE plaid_items SET status = 'login_required' WHERE id = ?::uuid", vanguard.id)
        assertEquals("reauth", c.person(m.id).paused!!.reason)
        c.delete("/v1/connections/${fidelity.id}")
        val released = c.person(m.id)
        assertEquals(cents(612_400.12) + cents(416_672.81), released.balanceCents)
        assertEquals(emptyList(), released.accountIds)
        assertEquals("Fidelity", released.released!!.name)
        assertNull(c.plan().eligibleAccounts.single { it.mask == "5521" }.personId)
    }

    @Test fun `deleting a person frees their accounts, and deleting the user removes the links`() = test { _ ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        val k = c.add(kelly)
        c.link(m.id, fidelity.id("3318"))
        assertEquals(HttpStatusCode.NoContent, c.delete("/v1/retirement/people/${m.id}").status)
        assertNull(c.plan().eligibleAccounts.single { it.mask == "3318" }.personId)
        assertEquals(0L, read("SELECT count(*) FROM retirement_person_accounts") { it.getLong(1) })
        c.link(k.id, fidelity.id("3318"))
        assertEquals(1L, read("SELECT count(*) FROM retirement_person_accounts") { it.getLong(1) })
        assertEquals(HttpStatusCode.NoContent, c.delete("/v1/me").status)
        assertEquals(0L, read("SELECT count(*) FROM retirement_person_accounts") { it.getLong(1) })
    }

    // ---------- sync facts ----------

    @Test fun `upsertAccounts marks accounts Plaid stopped listing and clears them when they come back`() = test { f ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val roth = fidelity.id("0912")
        fun missing(id: String) = read("SELECT missing_since FROM accounts WHERE id = ?::uuid", id) { it.getTimestamp(1)?.toInstant() }
        assertNull(missing(roth))
        val listed = f.plaid.accountsByToken["pub1"]!!
        f.plaid.accountsByToken["pub1"] = listed.filterNot { it.accountId == "f-roth" }
        c.sync(fidelity)
        val since = assertNotNull(missing(roth))
        assertNull(missing(fidelity.id("3318")))
        c.sync(fidelity)
        assertEquals(since, missing(roth), "kept from the first sync that missed it")
        f.plaid.accountsByToken["pub1"] = listed
        c.sync(fidelity)
        assertNull(missing(roth))
    }

    // ---------- daily refresh ----------

    @Test fun `the refresh picks connected banks with linked accounts not synced for 20 hours, and the sync keeps the cursor`() = test { f ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val vanguard = c.bank("pub2", "Vanguard")
        val m = c.add(matt)
        c.link(m.id, fidelity.id("3318"))
        c.link(m.id, fidelity.id("0912"))
        assertEquals(emptyList(), f.services.retirement.itemsToRefresh(), "just synced")
        sql("UPDATE plaid_items SET last_synced_at = now() - interval '21 hours'")
        assertEquals(listOf(UUID.fromString(fidelity.id)), f.services.retirement.itemsToRefresh(), "one per bank; Vanguard has no links")
        sql("UPDATE plaid_items SET last_synced_at = NULL WHERE id = ?::uuid", fidelity.id)
        assertEquals(listOf(UUID.fromString(fidelity.id)), f.services.retirement.itemsToRefresh(), "never synced")
        sql("UPDATE plaid_items SET status = 'login_required' WHERE id = ?::uuid", fidelity.id)
        assertEquals(emptyList(), f.services.retirement.itemsToRefresh(), "re-auth: skipped until fixed")
        sql("UPDATE plaid_items SET status = 'connected' WHERE id = ?::uuid", fidelity.id)
        c.link(m.id, vanguard.id("5521"))
        assertEquals(2, f.services.retirement.itemsToRefresh().size)

        // The refresh is the ordinary sync: with nothing new, Plaid's empty page leaves the cursor where it was.
        val cursor = read("SELECT sync_cursor FROM plaid_items WHERE id = ?::uuid", fidelity.id) { it.getString(1) }
        f.services.sync.sync(UUID.fromString(fidelity.id))
        assertEquals(cursor, f.plaid.syncCursors.last())
        assertEquals(cursor, read("SELECT sync_cursor FROM plaid_items WHERE id = ?::uuid", fidelity.id) { it.getString(1) })
        assertEquals(emptyList(), f.services.retirement.itemsToRefresh().filter { it.toString() == fidelity.id })
    }

    /** The person as the math sees it at [now] (synced balances grown from their date, as the server does). */
    private fun RetirementPersonDto.domain(now: Instant) = RetirementPerson(
        id, position, name, kotlinx.datetime.YearMonth.parse(birthMonth), Money(salaryCents), contributionBp, matchBp, matchUpToBp, pensionBp,
        Money(balanceCents), kotlin.time.Instant.parse(balanceUpdatedAt), kotlinx.datetime.YearMonth.parse(stopWorkMonth), withdrawalAge, retirementYears,
        growsFrom = growsFrom?.let { kotlin.time.Instant.parse(it) },
        growthYears = RetirementMath.growthYears(growsFrom?.let { kotlin.time.Instant.parse(it) }, kotlin.time.Instant.parse(now.toString())),
    )

    /** Where the chart starts for person [i]: the balance grown to now. */
    private fun RetirementDto.start(i: Int): Long = projection!!.chart.series[i].first().balanceCents

    @Test fun `synced balances grow from their date to now, typed ones count as entered today`() = test { f ->
        val c = clientFor("matt")
        val fidelity = c.bank("pub1", "Fidelity")
        val m = c.add(matt)
        // Kelly: the same answers as Matt and the 401(k)'s balance, typed.
        val k = c.add(matt.copy(name = "Kelly", balanceCents = cents(612_400.12)))
        val now = f.clock.now
        c.link(m.id, fidelity.id("3318"))
        val monthAgo = now.minus(java.time.Duration.ofDays(30))
        sql("UPDATE accounts SET balance_as_of = ? WHERE id = ?::uuid", monthAgo, fidelity.id("3318"))

        val plan = c.plan()
        val mattP = plan.people.single { it.id == m.id }
        val kellyP = plan.people.single { it.id == k.id }
        assertEquals(monthAgo.toString(), mattP.growsFrom)
        assertNull(kellyP.growsFrom, "typed: entered today")
        assertEquals(mattP.balanceCents, kellyP.balanceCents)
        // 30 days at 7%: × 1.07^(30/365).
        val grown = cents(612_400.12) * Math.pow(1.07, 30.0 / 365.0)
        assertTrue(kotlin.math.abs(plan.start(0) - grown) <= 1.0, "${plan.start(0)} vs $grown")
        assertEquals(kellyP.balanceCents, plan.start(1), "a typed balance doesn't grow")
        val (mp, kp) = plan.projection!!.people
        assertTrue(mp.atWithdrawalCents > kp.atWithdrawalCents)
        // "Today" stays the balances as shown; the catch-up is part of growth.
        assertEquals(mattP.balanceCents, mp.parts.todayCents)

        // Released: still the last synced total, so it keeps growing from its date until a typed save.
        c.delete("/v1/connections/${fidelity.id}")
        val released = c.plan()
        assertEquals("typed", released.people.single { it.id == m.id }.balanceSource)
        assertEquals(monthAgo.toString(), released.people.single { it.id == m.id }.growsFrom)
        assertEquals(plan.start(0), released.start(0))
        // A PATCH of anything but the balance (name, salary, ages) keeps it synced data, growing from the same date.
        val edited: RetirementPersonDto = c.patch("/v1/retirement/people/${m.id}") {
            setBody(UpdateRetirementPersonRequest(name = "Matthew", salaryCents = 150_000_00, withdrawalAge = 62, retirementYears = 35))
        }.body()
        assertEquals("Matthew", edited.name)
        assertEquals(monthAgo.toString(), edited.growsFrom)
        assertEquals(mattP.balanceCents, edited.balanceCents)
        assertEquals(true, read("SELECT balance_synced FROM retirement_people WHERE id = ?::uuid", m.id) { it.getBoolean(1) })
        assertEquals(monthAgo.toString(), c.person(m.id).growsFrom)
        c.patch("/v1/retirement/people/${m.id}") { setBody(UpdateRetirementPersonRequest(balanceCents = mattP.balanceCents)) }
        val typed = c.plan()
        assertNull(typed.people.single { it.id == m.id }.growsFrom)
        assertEquals(mattP.balanceCents, typed.start(0))

        // Unticking the last account also keeps the synced total growing; a future date never grows.
        val again = c.bank("pub1", "Fidelity")
        c.link(m.id, again.id("3318"))
        sql("UPDATE accounts SET balance_as_of = ? WHERE id = ?::uuid", now.plus(java.time.Duration.ofDays(2)), again.id("3318"))
        val future = c.plan()
        assertEquals(future.people.single { it.id == m.id }.balanceCents, future.start(0))
        sql("UPDATE accounts SET balance_as_of = ? WHERE id = ?::uuid", monthAgo, again.id("3318"))
        val off = c.unlink(m.id, again.id("3318"))
        assertEquals(monthAgo.toString(), off.people.single { it.id == m.id }.growsFrom)
        assertTrue(off.projection!!.chart.series[0].first().balanceCents > off.people.single { it.id == m.id }.balanceCents)
    }

    // ---------- migration ----------

    @Test fun `an existing typed person reads the same after V30, and V30 links nobody`() {
        val ds = TestDb.db.dataSource
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").cleanDisabled(false).target("29").load().apply {
            clean()
            migrate()
        }
        val personId = runBlocking {
            TestDb.db.tx {
                val user = one("INSERT INTO users (firebase_uid, email, display_name) VALUES ('dev-matt', 'matt@example.dev', 'matt') RETURNING id") { it.getObject(1, UUID::class.java) }!!
                one(
                    """INSERT INTO retirement_people (user_id, position, name, birth_month, salary_cents, contribution_bp, match_bp, match_up_to_bp,
                           pension_bp, balance_cents, balance_updated_at, stop_work_month, withdrawal_age, retirement_years)
                       VALUES (?, 0, 'Matt', DATE '1979-09-01', 18219900, 0, 10000, 0, 0, 100770058, '2026-11-03T18:00:00Z', DATE '2035-09-01', 60, 40)
                       RETURNING id""",
                    user,
                ) { it.getObject(1, UUID::class.java) }!!
            }
        }
        com.qualityspend.db.Db.migrate(ds)
        assertEquals(0L, read("SELECT count(*) FROM retirement_person_accounts") { it.getLong(1) })
        testApplication {
            application { module(testServices(FakePlaid())) }
            val plan: RetirementDto = clientFor("matt").get("/v1/retirement").body()
            val p = plan.people.single()
            assertEquals(
                RetirementPersonDto(
                    id = personId.toString(), position = 0, name = "Matt", birthMonth = "1979-09", salaryCents = 18_219_900, contributionBp = 0,
                    matchBp = 10_000, matchUpToBp = 0, pensionBp = 0, balanceCents = 100_770_058, balanceUpdatedAt = "2026-11-03T18:00:00Z",
                    stopWorkMonth = "2035-09", withdrawalAge = 60, retirementYears = 40,
                ),
                p,
                "every new field at its default: typed, no links, no note",
            )
            val month = kotlinx.datetime.YearMonth.parse(plan.projection!!.asOfMonth)
            assertEquals(RetirementMath.projectionDto(listOf(p.domain(Instant.now())), RetirementSettings(), month), plan.projection)
            assertEquals(emptyList(), plan.eligibleAccounts)
        }
    }
}
