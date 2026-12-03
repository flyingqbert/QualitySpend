package com.qualityspend

import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.service.PaycheckDetector
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.PaycheckCandidateDto
import com.qualityspend.shared.api.PaycheckDepositDto
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.support.FakePlaid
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
import io.ktor.client.request.setBody
import io.ktor.http.HttpStatusCode
import org.postgresql.util.PSQLException
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Savings goals, phase 4: saving on paychecks, and auto increase. */
class SavingsPaychecksTest {

    private val plaid = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card"),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking"),
            PlaidAccount("acc-sav", "BCU Savings", null, "0133", "depository", "savings"),
        )
    }

    /** Sat, Nov 28, 2026 (UTC: no time zone sent). */
    private val clock = TestClock()

    /** A deposit into checking (Plaid: negative = money in). */
    private fun pay(
        id: String, date: String, dollars: Double = 2150.0, payer: String = "Acme Corp Payroll", pending: Boolean = false, pendingId: String? = null,
        account: String = "acc-chk",
    ) = txn(id, payer, -dollars, date = date, primary = "INCOME", pending = pending, pendingId = pendingId, account = account)

    /** Acme every 2 weeks since Oct 16, two Venmo deposits, one tax refund and a purchase. */
    private val history = listOf(
        pay("acme-1016", "2026-10-16"), pay("acme-1030", "2026-10-30"), pay("acme-1113", "2026-11-13"), pay("acme-1127", "2026-11-27"),
        pay("venmo-1012", "2026-10-12", 25.0, "Venmo"), pay("venmo-1103", "2026-11-03", 40.0, "Venmo"),
        pay("irs", "2026-11-02", 812.0, "IRS Treas 310"),
        txn("target", "Target", 42.0, account = "acc-chk"),
    )

    private lateinit var connection: ConnectionDto

    private suspend fun HttpClient.linkChecking(): String {
        plaid.page(added = history)
        connection = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${connection.id}/sync")
        return accountId("BCU Checking")
    }

    private suspend fun HttpClient.accountId(name: String) =
        get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.name == name }.id

    /** Delivers [added] (and [removed]) in the next sync, at [at]; the sync runs the savings job. */
    private suspend fun HttpClient.sync(at: String, added: List<com.qualityspend.plaid.PlaidTransaction>, removed: List<String> = emptyList()) {
        clock.set("${at}T18:00:00Z")
        plaid.page(added = added, removed = removed)
        post("/v1/connections/${connection.id}/sync")
    }

    private suspend fun HttpClient.goal(): SavingsGoalDto = get("/v1/goals").body<List<SavingsGoalDto>>().single()
    private suspend fun HttpClient.entries(id: String): List<SavingsEntryDto> = get("/v1/goals/$id/entries").body<SavingsEntryPage>().items
    private suspend fun HttpClient.create(req: CreateGoalRequest): SavingsGoalDto = post("/v1/goals") { setBody(req) }.body()

    private fun onPaychecks(accountId: String, every: Int = 1, goal: Long = 500_000, contribution: Long = 10_000) =
        CreateGoalRequest("Couch", goal, accountId, contribution, schedule = "paycheck", paycheckPayer = ACME, paycheckEvery = every)

    private fun services(block: suspend io.ktor.server.testing.ApplicationTestBuilder.(Services) -> Unit) = apiTest(plaid, clock, block = block)

    @Test fun `paycheck candidates group recent repeating deposits by payer`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val candidates: List<PaycheckCandidateDto> = matt.get("/v1/goals/paycheck-candidates?accountId=$checking").body()
        // Newest payer first; one-off deposits (the tax refund) and purchases aren't offered.
        assertEquals(listOf(ACME, "venmo"), candidates.map { it.payer })
        val acme = candidates.first()
        assertEquals("Acme Corp Payroll", acme.name)
        assertEquals(14, acme.cadenceDays)
        assertEquals(PaycheckDepositDto("2026-11-27", 215_000), acme.recent.first())
        assertEquals(4, acme.recent.size)
        assertNull(candidates[1].cadenceDays) // two deposits aren't a steady cadence yet

        // Someone else's account, or an unknown one, looks missing; a card or a hidden account can't hold a goal.
        assertEquals(HttpStatusCode.NotFound, clientFor("sam").get("/v1/goals/paycheck-candidates?accountId=$checking").status)
        assertEquals(HttpStatusCode.NotFound, matt.get("/v1/goals/paycheck-candidates?accountId=${UUID.randomUUID()}").status)
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/goals/paycheck-candidates?accountId=nope").status)
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/goals/paycheck-candidates?accountId=${matt.accountId("BCU Visa Signature")}").status)
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }
        assertEquals(HttpStatusCode.BadRequest, matt.get("/v1/goals/paycheck-candidates?accountId=$checking").status)
    }

    @Test fun `a paycheck goal needs a payer that deposits into its account`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(onPaychecks(checking).copy(paycheckPayer = null)) }.status)
        val unknown = matt.post("/v1/goals") { setBody(onPaychecks(checking).copy(paycheckPayer = "someone else")) }
        assertEquals("Pick a paycheck that's deposited into this account.", unknown.body<ErrorResponse>().message)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(onPaychecks(checking, every = 0)) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(onPaychecks(checking, every = 27)) }.status)

        val goal = matt.create(onPaychecks(checking, every = 2))
        assertEquals("paycheck", goal.schedule)
        val p = goal.paycheck!!
        assertEquals(ACME, p.payer)
        assertEquals("Acme Corp Payroll", p.payerName)
        assertEquals(2, p.every)
        assertEquals("2026-11-27", p.lastOn)
        assertEquals(14, p.cadenceDays)

        // Back to a day of the month: the payer is dropped.
        val monthly: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(schedule = "day_of_month", scheduleDay = 1)) }.body()
        assertEquals("day_of_month", monthly.schedule)
        assertNull(monthly.paycheck)
    }

    @Test fun `every paycheck from the payer saves, from the schedule start on, and unrelated deposits don't`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking()))
        // Nov 27's paycheck came before the goal: not caught up.
        assertEquals(emptyList(), matt.entries(goal.id))

        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11"), pay("venmo-1210", "2026-12-10", 60.0, "Venmo"), pay("bonus", "2026-12-11", 500.0, "Acme Bonus Pool")))
        val entries = matt.entries(goal.id)
        assertEquals(listOf("2026-12-11"), entries.map { it.onDate })
        assertEquals(10_000, entries.single().amountCents)
        assertTrue(entries.single().fromPaycheck)
        val posted = s.db.tx { one("SELECT id FROM transactions WHERE plaid_txn_id = 'acme-1211'") { it.getObject("id", UUID::class.java) } }
        assertEquals(posted.toString(), s.db.tx { one("SELECT period_key FROM savings_entries WHERE goal_id = ?", UUID.fromString(goal.id)) { it.getString("period_key") } })
        assertEquals(0, s.savingsJob.runAll()) // re-runs never count it twice

        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        assertEquals(20_000, matt.goal().savedCents)
        assertEquals(2, matt.goal().paycheck!!.counted)
        assertEquals("2026-12-25", matt.goal().paycheck!!.lastOn)
    }

    @Test fun `every other paycheck saves on the first, third and fifth`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking(), every = 2))
        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11")))
        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        matt.sync("2027-01-08", listOf(pay("acme-0108", "2027-01-08")))
        matt.sync("2027-01-22", listOf(pay("acme-0122", "2027-01-22")))
        assertEquals(listOf("2027-01-08", "2026-12-11"), matt.entries(goal.id).map { it.onDate })
        assertEquals(4, matt.goal().paycheck!!.counted)

        // A new "every" restarts the count: the next paycheck saves.
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(paycheckEvery = 3)) }
        assertEquals(0, matt.goal().paycheck!!.counted)
        matt.sync("2027-02-05", listOf(pay("acme-0205", "2027-02-05")))
        assertEquals(3, matt.entries(goal.id).size)
    }

    @Test fun `a pending paycheck counts once, when it posts`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking()))
        matt.sync("2026-12-10", listOf(pay("acme-p", "2026-12-10", pending = true)))
        assertEquals(emptyList(), matt.entries(goal.id))

        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11", pendingId = "acme-p")), removed = listOf("acme-p"))
        assertEquals(1, matt.entries(goal.id).size)
        assertEquals(0, s.savingsJob.runAll())
        assertEquals(1, matt.goal().paycheck!!.counted)
    }

    @Test fun `reaching the goal caps the last paycheck and stops saving`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking(), goal = 15_000))
        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11")))
        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        assertEquals(listOf(5_000L, 10_000L), matt.entries(goal.id).map { it.amountCents })
        assertEquals("reached", matt.goal().status)
        matt.sync("2027-01-08", listOf(pay("acme-0108", "2027-01-08")))
        assertEquals(0, s.savingsJob.runAll())
        assertEquals(2, matt.entries(goal.id).size)
    }

    @Test fun `paychecks while the account is hidden aren't caught up`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val goal = matt.create(onPaychecks(checking))
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }
        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11")))
        assertEquals(0, s.savingsJob.runAll())

        clock.set("2026-12-20T18:00:00Z")
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = true)) }
        assertEquals(0, s.savingsJob.runAll()) // Dec 11 came while paused
        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        assertEquals(listOf("2026-12-25"), matt.entries(goal.id).map { it.onDate })
    }

    @Test fun `percent increases apply on schedule, rounded to the cent, and stop at reached`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val goal = matt.create(
            CreateGoalRequest("Couch", 120_000, checking, 33_333, scheduleDay = 1, autoIncrease = AutoIncreaseDto("percent", 500, 3)),
        )
        assertEquals(AutoIncreaseDto("percent", 500, 3, "2027-02-28", "2027-02-28"), goal.autoIncrease)
        suspend fun run(at: String): Int { clock.set("${at}T12:00:00Z"); return s.savingsJob.runAll() }

        assertEquals(1, run("2026-12-01"))
        assertEquals(1, run("2027-01-01"))
        assertEquals(1, run("2027-02-01"))
        // Feb 28: +5% of $333.33 = $16.67 (16.6665, half up), so March sets aside $350.00 … capped at what's left.
        assertEquals(0, run("2027-02-28"))
        assertEquals(35_000, matt.goal().contributionCents)
        assertEquals("2027-05-28", matt.goal().autoIncrease!!.nextOn)
        assertEquals(1, run("2027-03-01"))
        assertEquals(listOf(20_001L, 33_333L, 33_333L, 33_333L), matt.entries(goal.id).map { it.amountCents })
        assertEquals("reached", matt.goal().status)

        // Reached: no more increases.
        run("2027-06-01")
        assertEquals(35_000, matt.goal().contributionCents)
        assertEquals("2027-05-28", matt.goal().autoIncrease!!.nextOn)
    }

    @Test fun `amount increases, changing and turning them off, and the database checks`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val goal = matt.create(CreateGoalRequest("Couch", 500_000, checking, 20_000, scheduleDay = 1))
        assertNull(goal.autoIncrease)
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("percent", 10_001, 3))) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("amount", 2_500, 0))) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("double", 1, 1))) }.status)

        val on: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("amount", 2_500, 1))) }.body()
        assertEquals(AutoIncreaseDto("amount", 2_500, 1, "2026-12-28", "2026-12-28"), on.autoIncrease)
        // A new amount keeps the date; a new "every" moves it.
        clock.set("2026-12-05T12:00:00Z")
        assertEquals("2026-12-28", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("amount", 3_000, 1))) }.body<SavingsGoalDto>().autoIncrease!!.nextOn)
        assertEquals("2027-02-05", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("amount", 3_000, 2))) }.body<SavingsGoalDto>().autoIncrease!!.nextOn)
        clock.set("2027-02-05T12:00:00Z")
        s.savingsJob.runAll()
        assertEquals(23_000, matt.goal().contributionCents)
        assertEquals("2027-04-05", matt.goal().autoIncrease!!.nextOn)

        val off: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("off", 0, 0))) }.body()
        assertNull(off.autoIncrease)

        val id = UUID.fromString(goal.id)
        assertFailsWith<PSQLException> { s.db.tx { update("UPDATE savings_goals SET increase_kind = 'percent' WHERE id = ?", id) } }
        assertFailsWith<PSQLException> {
            s.db.tx {
                update(
                    "UPDATE savings_goals SET increase_kind = 'percent', increase_value = 10001, increase_every_months = 1, next_increase_on = ?, increase_anchor = ? WHERE id = ?",
                    LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 1), id,
                )
            }
        }
        assertFailsWith<PSQLException> { s.db.tx { update("UPDATE savings_goals SET schedule = 'paycheck' WHERE id = ?", id) } }
        assertFailsWith<PSQLException> {
            s.db.tx {
                update(
                    """UPDATE savings_goals SET increase_kind = 'amount', increase_value = 1000000001, increase_every_months = 1,
                       next_increase_on = ?, increase_anchor = ? WHERE id = ?""",
                    LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 1), id,
                )
            }
        }
    }

    @Test fun `paycheck increases apply before the paycheck they fall on`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking()).copy(autoIncrease = AutoIncreaseDto("amount", 1_000, 1)))
        assertEquals("2026-12-28", goal.autoIncrease!!.nextOn)
        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        matt.sync("2027-01-08", listOf(pay("acme-0108", "2027-01-08")))
        assertEquals(listOf(11_000L, 10_000L), matt.entries(goal.id).map { it.amountCents })
    }

    @Test fun `moving a paycheck goal to another account restarts it from today`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking(), every = 2))
        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11"), pay("sav-1204", "2026-12-04", account = "acc-sav")))
        assertEquals(1, matt.goal().paycheck!!.counted)

        clock.set("2026-12-20T18:00:00Z")
        val moved: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(accountId = matt.accountId("BCU Savings"))) }.body()
        assertEquals("2026-12-20", moved.scheduleStart)
        assertEquals(0, moved.paycheck!!.counted)
        // Dec 4 (and a late-posting Dec 15) came before the move: not caught up.
        matt.sync("2026-12-21", listOf(pay("sav-1215", "2026-12-15", account = "acc-sav")))
        assertEquals(0, s.savingsJob.runAll())
        matt.sync("2026-12-25", listOf(pay("sav-1225", "2026-12-25", account = "acc-sav")))
        assertEquals(listOf("2026-12-25", "2026-12-11"), matt.entries(goal.id).map { it.onDate })
    }

    @Test fun `picking another payer restarts from today, and paycheck fields need the paycheck schedule`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        val goal = matt.create(onPaychecks(checking))
        clock.set("2026-12-02T18:00:00Z")
        val venmo: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(paycheckPayer = "venmo")) }.body()
        assertEquals("2026-12-02", venmo.scheduleStart)
        assertEquals("Venmo", venmo.paycheck!!.payerName)

        val monthly = matt.create(CreateGoalRequest("Trip", 100_000, checking, 10_000, scheduleDay = 1))
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${monthly.id}") { setBody(UpdateGoalRequest(paycheckEvery = 2)) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${monthly.id}") { setBody(UpdateGoalRequest(paycheckPayer = ACME)) }.status)
        assertEquals(HttpStatusCode.OK, matt.patch("/v1/goals/${monthly.id}") { setBody(UpdateGoalRequest(schedule = "paycheck", paycheckPayer = ACME)) }.status)
    }

    @Test fun `a counted paycheck the bank removes stops counting, and one re-sent under a new id saves once`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking(), every = 2))
        matt.sync("2026-12-11", listOf(pay("acme-1211", "2026-12-11")))
        val first = matt.entries(goal.id).single()

        matt.sync("2026-12-12", listOf(pay("acme-1211-b", "2026-12-11")), removed = listOf("acme-1211"))
        val entries = matt.entries(goal.id)
        assertEquals(1, entries.size)
        assertEquals(10_000, matt.goal().savedCents)
        assertEquals(1, matt.goal().paycheck!!.counted)
        // The removed deposit's line can't come back: its paycheck is gone.
        val restore = matt.post("/v1/goals/${goal.id}/entries/${first.id}/restore")
        assertEquals("paycheck_removed", restore.body<ErrorResponse>().code)

        // The rhythm carries on: the next one is skipped (every other).
        matt.sync("2026-12-25", listOf(pay("acme-1225", "2026-12-25")))
        assertEquals(1, matt.entries(goal.id).size)
    }

    @Test fun `several paychecks in one sync count in date order`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(onPaychecks(matt.linkChecking(), every = 2))
        matt.sync("2027-01-09", listOf(pay("acme-0108", "2027-01-08"), pay("acme-1211", "2026-12-11"), pay("acme-1225", "2026-12-25")))
        assertEquals(listOf("2027-01-08", "2026-12-11"), matt.entries(goal.id).map { it.onDate })
        assertEquals(3, matt.goal().paycheck!!.counted)
    }

    @Test fun `paychecks use the person's time zone for today`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        // 11 pm Dec 1 in Chicago is already Dec 2 in UTC: the goal starts on Dec 1 there.
        clock.set("2026-12-02T05:00:00Z")
        val goal: SavingsGoalDto = matt.post("/v1/goals") {
            header("X-Time-Zone", "America/Chicago")
            setBody(onPaychecks(checking))
        }.body()
        assertEquals("2026-12-01", goal.scheduleStart)
        plaid.page(added = listOf(pay("acme-1201", "2026-12-01")))
        matt.post("/v1/connections/${connection.id}/sync")
        assertEquals(listOf("2026-12-01"), matt.entries(goal.id).map { it.onDate })
        assertEquals(0, s.savingsJob.runAll())
    }

    @Test fun `increases stay anchored to the month's end`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.linkChecking()
        clock.set("2026-12-31T12:00:00Z")
        val goal = matt.create(CreateGoalRequest("Couch", 900_000, checking, 10_000, scheduleDay = 1, autoIncrease = AutoIncreaseDto("amount", 1_000, 1)))
        assertEquals("2027-01-31", goal.autoIncrease!!.nextOn)
        for (day in listOf("2027-01-31", "2027-02-28", "2027-03-31")) { clock.set("${day}T12:00:00Z"); s.savingsJob.runAll() }
        // Jan 31 → Feb 28 → Mar 31 → Apr 30, not Mar 28.
        assertEquals("2027-04-30", matt.goal().autoIncrease!!.nextOn)
        assertEquals(13_000, matt.goal().contributionCents)
    }

    @Test fun `payer detection is pure`() {
        val id = { UUID.randomUUID() }
        val d = LocalDate.of(2026, 10, 2)
        val deposits = (0..3).map { PaycheckDetector.Deposit(id(), "ACME CORP PAYROLL #12", d.plusDays(14L * it), 200_000) } +
            PaycheckDetector.Deposit(id(), "Acme Corp Payroll", d.plusDays(56), 210_000)
        val payer = PaycheckDetector.candidates(deposits).single()
        assertEquals(ACME, payer.key)
        assertEquals("Acme Corp Payroll", payer.name)
        assertEquals(14, payer.cadenceDays)
    }

    private companion object {
        const val ACME = "acme corp payroll"
    }
}
