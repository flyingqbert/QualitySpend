package com.qualityspend

import com.qualityspend.db.Tx
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.service.SavingsJob
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.PayFromGoalRequest
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.support.FakePlaid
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
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SavingsGoalsTest {

    private val plaid = FakePlaid().apply {
        accounts = listOf(
            PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card"),
            PlaidAccount("acc-chk", "BCU Checking", null, "0921", "depository", "checking"),
        )
    }

    /** Sat, Nov 28, 2026, noon in Minneapolis. */
    private val clock = TestClock()

    private suspend fun HttpClient.link(): ConnectionDto {
        val item: ConnectionDto = post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub1", institutionName = "BCU")) }.body()
        post("/v1/connections/${item.id}/sync")
        return get("/v1/connections").body<List<ConnectionDto>>().first()
    }

    private suspend fun HttpClient.checking() = link().accounts.first { it.type == "depository" }.id
    private suspend fun HttpClient.goals(): List<SavingsGoalDto> = get("/v1/goals").body()
    private suspend fun HttpClient.entries(id: String): List<SavingsEntryDto> = get("/v1/goals/$id/entries").body<SavingsEntryPage>().items
    private suspend fun HttpClient.create(req: CreateGoalRequest): SavingsGoalDto = post("/v1/goals") { setBody(req) }.body()

    private fun couch(accountId: String, goal: Long = 500_000, contribution: Long = 20_000, day: Int = 15) =
        CreateGoalRequest("Couch", goal, accountId, contribution, scheduleDay = day)

    private fun services(block: suspend io.ktor.server.testing.ApplicationTestBuilder.(Services) -> Unit) = apiTest(plaid, clock, block = block)

    @Test fun `goals need a shown checking or savings account and a unique name`() = services { _ ->
        val matt = clientFor("matt")
        val accounts = matt.link().accounts
        val card = accounts.first { it.type == "credit" }.id
        val checking = accounts.first { it.type == "depository" }.id

        val onCard = matt.post("/v1/goals") { setBody(couch(card)) }
        assertEquals(HttpStatusCode.BadRequest, onCard.status)
        assertEquals("Pick a checking or savings account.", onCard.body<ErrorResponse>().message)

        val created = matt.post("/v1/goals") { setBody(couch(checking)) }
        assertEquals(HttpStatusCode.Created, created.status)
        val goal: SavingsGoalDto = created.body()
        assertEquals("active", goal.status)
        assertEquals(0, goal.savedCents)

        assertEquals("duplicate_name", matt.post("/v1/goals") { setBody(couch(checking).copy(name = " couch ")) }.body<ErrorResponse>().code)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(couch(checking).copy(name = "Trip", scheduleDay = 29)) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(couch(checking).copy(name = "Trip", goalCents = 0)) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(couch(checking).copy(name = "x".repeat(41))) }.status)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(couch(checking).copy(name = "Trip", schedule = "paycheck")) }.status)

        val edited: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(name = "Sofa", scheduleDay = 31)) }.body()
        assertEquals("Sofa", edited.name)
        assertEquals(31, edited.scheduleDay)
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "paid")) }.status)

        // Someone else's goal looks missing.
        val sam = clientFor("sam")
        assertEquals(HttpStatusCode.NotFound, sam.get("/v1/goals/${goal.id}/entries").status)
        assertEquals(HttpStatusCode.NotFound, sam.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(name = "Mine")) }.status)
        assertEquals(HttpStatusCode.NotFound, sam.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 100)) }.status)
        assertEquals(HttpStatusCode.NotFound, sam.delete("/v1/goals/${goal.id}").status)
        assertEquals(emptyList(), sam.goals())

        assertEquals(HttpStatusCode.NoContent, matt.delete("/v1/goals/${goal.id}").status)
        assertEquals(emptyList(), matt.goals())
    }

    @Test fun `add, take out, remove and restore entries, and reaching the goal`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(couch(matt.checking(), goal = 50_000))

        val add: GoalEntryResult = matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 30_000, " bonus ")) }.body()
        assertEquals(30_000, add.goal.savedCents)
        assertEquals("bonus", add.entry.note)
        assertEquals("2026-11-28", add.entry.onDate)

        val tooMuch = matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("withdrawal", 30_001)) }
        assertEquals("You can take out up to \$300.", tooMuch.body<ErrorResponse>().message)
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("scheduled", 100)) }.status)

        val out: GoalEntryResult = matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("withdrawal", 10_000)) }.body()
        assertEquals(-10_000, out.entry.amountCents)
        assertEquals(20_000, out.goal.savedCents)

        // One-time adds may pass the goal; the goal is then reached.
        val big: GoalEntryResult = matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 40_000)) }.body()
        assertEquals(60_000, big.goal.savedCents)
        assertEquals("reached", big.goal.status)
        assertEquals(listOf(big.entry.id, out.entry.id, add.entry.id), matt.entries(goal.id).map { it.id })

        // Remove the big add: back below the goal, so saving again. Then restore it.
        val removed: SavingsGoalDto = matt.delete("/v1/goals/${goal.id}/entries/${big.entry.id}").body()
        assertEquals(20_000, removed.savedCents)
        assertEquals("active", removed.status)
        assertEquals(2, matt.entries(goal.id).size)
        val restored: GoalEntryResult = matt.post("/v1/goals/${goal.id}/entries/${big.entry.id}/restore").body()
        assertEquals(60_000, restored.goal.savedCents)
        assertEquals("reached", restored.goal.status)
        assertEquals(big.entry, restored.entry)
        matt.delete("/v1/goals/${goal.id}/entries/${big.entry.id}")

        // Removing the first add would leave -$100 saved.
        assertEquals(HttpStatusCode.BadRequest, matt.delete("/v1/goals/${goal.id}/entries/${add.entry.id}").status)
        assertEquals(HttpStatusCode.NotFound, matt.delete("/v1/goals/${goal.id}/entries/${UUID.randomUUID()}").status)
        assertEquals(HttpStatusCode.NotFound, clientFor("sam").delete("/v1/goals/${goal.id}/entries/${out.entry.id}").status)

        // A smaller goal can be reached by editing it.
        assertEquals("reached", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(goalCents = 20_000)) }.body<SavingsGoalDto>().status)
    }

    @Test fun `the ledger pages newest first with a cursor, and stays stable when an entry is removed`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(couch(matt.checking(), goal = 5_000_000))
        val ids = (1..5).map { i ->
            matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 100L * i)) }.body<GoalEntryResult>().entry.id
        }.reversed()

        val first: SavingsEntryPage = matt.get("/v1/goals/${goal.id}/entries?limit=2").body()
        assertEquals(ids.take(2), first.items.map { it.id })
        val cursor = assertNotNull(first.nextCursor)
        // Removing a line already seen doesn't shift the next page.
        matt.delete("/v1/goals/${goal.id}/entries/${ids[0]}")
        val second: SavingsEntryPage = matt.get("/v1/goals/${goal.id}/entries?limit=2&cursor=$cursor").body()
        assertEquals(ids.subList(2, 4), second.items.map { it.id })
        val last: SavingsEntryPage = matt.get("/v1/goals/${goal.id}/entries?limit=2&cursor=${second.nextCursor}").body()
        assertEquals(listOf(ids[4]), last.items.map { it.id })
        assertNull(last.nextCursor)

        // Without a limit: one page of up to 50.
        assertEquals(ids.drop(1), matt.entries(goal.id).map { it.id })
        val bad = matt.get("/v1/goals/${goal.id}/entries?cursor=nope")
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertEquals("cursor", bad.body<ErrorResponse>().field)
        assertEquals(HttpStatusCode.NotFound, clientFor("sam").get("/v1/goals/${goal.id}/entries?limit=2&cursor=$cursor").status)
    }

    @Test fun `Overview carries the goals that hold money`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        val couch = matt.create(couch(checking))
        val trip = matt.create(couch(checking).copy(name = "Trip"))
        matt.patch("/v1/goals/${trip.id}") { setBody(UpdateGoalRequest(status = "completed")) }

        val overview: OverviewDto = matt.get("/v1/overview?month=2026-11").body()
        assertEquals(listOf(couch.id), overview.goalsSummary.goals.map { it.id })
        assertEquals(emptyList(), clientFor("sam").get("/v1/overview?month=2026-11").body<OverviewDto>().goalsSummary.goals)
    }

    @Test fun `Overview's Saving card totals are the server's, over the goals that hold money`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        val couch = matt.create(couch(checking, goal = 100_000))
        val reached = matt.create(couch(checking, goal = 20_000).copy(name = "Bike"))
        val closed = matt.create(couch(checking, goal = 50_000).copy(name = "Trip"))
        matt.post("/v1/goals/${couch.id}/entries") { setBody(AddEntryRequest("one_time", 12_345)) }
        assertEquals("reached", matt.post("/v1/goals/${reached.id}/entries") { setBody(AddEntryRequest("one_time", 25_000)) }.body<GoalEntryResult>().goal.status)
        matt.post("/v1/goals/${closed.id}/entries") { setBody(AddEntryRequest("one_time", 7_000)) }
        matt.patch("/v1/goals/${closed.id}") { setBody(UpdateGoalRequest(status = "completed")) }

        val summary = matt.get("/v1/overview?month=2026-11").body<OverviewDto>().goalsSummary
        val goals = matt.get("/v1/goals").body<List<SavingsGoalDto>>().filter { it.id != closed.id }
        assertEquals(setOf(couch.id, reached.id), summary.goals.map { it.id }.toSet())
        assertEquals(2, summary.count)
        assertEquals(goals.sumOf { it.savedCents }, summary.totalSavedCents)
        assertEquals(12_345L + 25_000L, summary.totalSavedCents)
        assertEquals(120_000L, summary.totalGoalCents)
        // Someone else's goals never count.
        val sam = clientFor("sam").get("/v1/overview?month=2026-11").body<OverviewDto>().goalsSummary
        assertEquals(0, sam.count)
        assertEquals(0L, sam.totalSavedCents)
        assertEquals(0L, sam.totalGoalCents)
    }

    @Test fun `validation errors name their field`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.checking()

        val tooSmall = matt.post("/v1/goals") { setBody(couch(checking).copy(name = "Car", goalCents = 0)) }
        assertEquals("goalCents", tooSmall.body<ErrorResponse>().field)
        val badMonth = matt.get("/v1/overview?month=nov")
        assertEquals("month", badMonth.body<ErrorResponse>().field)
        // Errors that aren't about one field leave it null.
        assertNull(matt.get("/v1/goals/${UUID.randomUUID()}/entries").body<ErrorResponse>().field)
    }

    @Test fun `a completed goal's ledger is closed until it's reopened`() = services { _ ->
        val matt = clientFor("matt")
        val goal = matt.create(couch(matt.checking(), goal = 10_000))
        val add: GoalEntryResult = matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 10_000)) }.body()
        assertEquals("reached", add.goal.status)

        assertEquals("completed", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "completed")) }.body<SavingsGoalDto>().status)
        for (r in listOf(
            matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 100)) },
            matt.delete("/v1/goals/${goal.id}/entries/${add.entry.id}"),
            matt.post("/v1/goals/${goal.id}/entries/${add.entry.id}/restore"),
        )) {
            assertEquals(HttpStatusCode.Conflict, r.status)
            assertEquals("goal_closed", r.body<ErrorResponse>().code)
        }
        // Reopening a met goal makes it Reached, not Active.
        assertEquals("reached", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "active")) }.body<SavingsGoalDto>().status)
    }

    @Test fun `the job sets aside each month once, caps at the goal, and never re-adds a removed month`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(couch(matt.checking(), goal = 50_000, contribution = 20_000, day = 1))
        val id = UUID.fromString(goal.id)
        s.db.tx { update("UPDATE savings_goals SET schedule_start = ? WHERE id = ?", LocalDate.of(2026, 9, 15), id) }
        suspend fun run(at: String): Int { clock.set(at); return s.savingsJob.runAll() }

        assertEquals(0, run("2026-09-30T12:00:00Z"))
        assertEquals(2, run("2026-11-01T12:00:00Z")) // Oct 1 and Nov 1
        assertEquals(0, run("2026-11-20T12:00:00Z"))
        assertEquals(1, run("2026-12-01T00:30:00Z")) // Dec 1: only $100 left
        val reached = matt.goals().single()
        assertEquals(50_000, reached.savedCents)
        assertEquals("reached", reached.status)
        assertEquals("2026-12-01", reached.scheduledThrough)
        val entries = matt.entries(goal.id)
        assertEquals(listOf(10_000L, 20_000L, 20_000L), entries.map { it.amountCents })

        // Remove December's: saving again, but December isn't set aside a second time.
        matt.delete("/v1/goals/${goal.id}/entries/${entries.first().id}")
        assertEquals("active", matt.goals().single().status)
        assertEquals(0, run("2026-12-02T12:00:00Z"))
        assertEquals(1, run("2027-01-01T12:00:00Z"))
        assertEquals(50_000, matt.goals().single().savedCents)

        // Completed goals are left alone.
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "completed")) }
        assertEquals(0, run("2027-06-01T12:00:00Z"))
    }

    @Test fun `with Auto save off the job sets nothing aside, and turning it on needs an amount and saves from today`() = services { s ->
        val matt = clientFor("matt")
        suspend fun run(at: String): Int { clock.set(at); return s.savingsJob.runAll() }
        clock.set("2026-11-01T12:00:00Z")
        val checking = matt.checking()
        // No amount needed; a paycheck schedule or an auto increase isn't allowed while it's off.
        val goal = matt.create(CreateGoalRequest("Bonus fund", 100_000, checking, scheduleDay = 1, autoSave = false))
        assertEquals(false to 0L, goal.autoSave to goal.contributionCents)
        assertEquals(0L, goal.savedCents) // not set aside on its scheduled day either
        val withIncrease = CreateGoalRequest("Other", 100_000, checking, autoSave = false, autoIncrease = AutoIncreaseDto("percent", 500, 12))
        assertEquals(HttpStatusCode.BadRequest, matt.post("/v1/goals") { setBody(withIncrease) }.status)
        assertEquals(0, run("2027-01-02T12:00:00Z"))

        // A bonus added by hand.
        assertEquals(40_000, matt.add(goal.id, 40_000).body<GoalEntryResult>().goal.savedCents)

        // Back on: an amount is required; it saves from today (Nov and Dec aren't caught up).
        assertEquals(HttpStatusCode.BadRequest, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoSave = true)) }.status)
        val on: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoSave = true, contributionCents = 20_000)) }.body()
        assertEquals(true to "2027-01-02", on.autoSave to on.scheduleStart)
        assertEquals(1, run("2027-02-01T12:00:00Z"))
        assertEquals(60_000, matt.goals().single().savedCents)

        // Off again: the auto increase goes, the amount is kept for next time, and nothing more is set aside.
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoIncrease = AutoIncreaseDto("amount", 1_000, 6))) }
        val off: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(autoSave = false)) }.body()
        assertEquals(Triple(false, 20_000L, null), Triple(off.autoSave, off.contributionCents, off.autoIncrease))
        assertEquals(0, run("2027-03-01T12:00:00Z"))
    }

    @Test fun `a paused goal sets nothing aside, and resuming saves from that day without catching up`() = services { s ->
        val matt = clientFor("matt")
        suspend fun run(at: String): Int { clock.set(at); return s.savingsJob.runAll() }
        clock.set("2026-11-02T12:00:00Z")
        val goal = matt.create(couch(matt.checking(), goal = 100_000, contribution = 10_000, day = 1))
        suspend fun patch(req: UpdateGoalRequest) = matt.patch("/v1/goals/${goal.id}") { setBody(req) }
        assertEquals(true, patch(UpdateGoalRequest(paused = true)).body<SavingsGoalDto>().paused)
        assertEquals(0, run("2027-01-02T12:00:00Z")) // Dec 1 and Jan 1 skipped
        // Money can still be added by hand while paused.
        assertEquals(5_000, matt.add(goal.id, 5_000).body<GoalEntryResult>().goal.savedCents)
        val resumed: SavingsGoalDto = patch(UpdateGoalRequest(paused = false)).body()
        assertEquals(false to "2027-01-02", resumed.paused to resumed.scheduleStart)
        assertEquals(1, run("2027-02-01T12:00:00Z")) // Feb 1 only: Dec and Jan aren't made up
        // Auto save off can't be paused, and turning it off clears a pause.
        patch(UpdateGoalRequest(paused = true))
        val off: SavingsGoalDto = patch(UpdateGoalRequest(autoSave = false)).body()
        assertEquals(false, off.paused)
        assertEquals(HttpStatusCode.BadRequest, patch(UpdateGoalRequest(paused = true)).status)
    }

    @Test fun `last day of the month follows February`() = services { s ->
        val matt = clientFor("matt")
        val goal = matt.create(couch(matt.checking(), day = 31))
        s.db.tx { update("UPDATE savings_goals SET schedule_start = ? WHERE id = ?", LocalDate.of(2027, 2, 1), UUID.fromString(goal.id)) }
        clock.set("2027-02-27T12:00:00Z")
        assertEquals(0, s.savingsJob.runAll())
        clock.set("2027-02-28T12:00:00Z")
        assertEquals(1, s.savingsJob.runAll())
        assertEquals(listOf("2027-02-28"), matt.entries(goal.id).map { it.onDate })
    }

    @Test fun `the job uses the person's time zone, remembered from the last request that sent one`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        val goal: SavingsGoalDto = matt.post("/v1/goals") {
            header("X-Time-Zone", "America/Chicago")
            setBody(couch(checking, day = 1))
        }.body()
        // A later request without the header doesn't forget it.
        matt.get("/v1/goals")
        // 11:30 pm Nov 30 in Minneapolis is already Dec 1 in UTC: not yet.
        clock.set("2026-12-01T05:30:00Z")
        assertEquals(0, s.savingsJob.runAll())
        clock.set("2026-12-01T06:30:00Z")
        assertEquals(1, s.savingsJob.runAll())
        assertEquals("2026-12-01", matt.entries(goal.id).single().onDate)
    }

    @Test fun `saving pauses while the account is hidden or its bank is removed, and editing still works`() = services { s ->
        val matt = clientFor("matt")
        val item = matt.link()
        val checking = item.accounts.first { it.type == "depository" }.id
        val goal = matt.create(couch(checking, day = 1))
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }

        clock.set("2026-12-01T12:00:00Z")
        assertEquals(0, s.savingsJob.runAll())
        // Renaming keeps the (now hidden) account, and re-sending that same account is fine too.
        assertEquals("Sofa", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(name = "Sofa")) }.body<SavingsGoalDto>().name)
        assertEquals(HttpStatusCode.OK, matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(accountId = checking)) }.status)
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = true)) }
        assertEquals(1, s.savingsJob.runAll())

        matt.delete("/v1/connections/${item.id}")
        val orphan = matt.goals().single()
        assertNull(orphan.accountId)
        assertEquals(20_000, orphan.savedCents)
        clock.set("2027-01-01T12:00:00Z")
        assertEquals(0, s.savingsJob.runAll())
    }

    @Test fun `a sync sets aside what's due, and still commits when the savings job fails`() {
        var failing = false
        val job = { db: com.qualityspend.db.Db, c: java.time.Clock ->
            object : SavingsJob(db, c) {
                override fun runGoal(tx: Tx, goalId: UUID): Int = if (failing) error("boom") else super.runGoal(tx, goalId)
            }
        }
        apiTest(plaid, clock, savingsJobFactory = job) { s ->
            val matt = clientFor("matt")
            val item = matt.link()
            val goal = matt.create(couch(item.accounts.first { it.type == "depository" }.id, day = 1))
            clock.set("2026-12-01T12:00:00Z")
            matt.post("/v1/connections/${item.id}/sync")
            assertEquals(20_000, matt.goals().single().savedCents)

            failing = true
            clock.set("2027-01-01T12:00:00Z")
            plaid.page(added = listOf(txn("t1", "Target", 12.0)))
            val r = matt.post("/v1/connections/${item.id}/sync")
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals(1, r.body<SyncResultDto>().added)
            assertEquals(1, s.db.tx { one("SELECT count(*) AS n FROM transactions") { it.getInt("n") } })
            assertEquals(20_000, matt.goals().single().savedCents)
            assertEquals(1, matt.entries(goal.id).size)
        }
    }

    @Test fun `showing a hidden account again resumes saving from today, without catching up`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        val goal = matt.create(couch(checking, day = 1))
        clock.set("2026-12-01T12:00:00Z")
        assertEquals(1, s.savingsJob.runAll())
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }
        for (month in listOf("2027-01-01", "2027-02-01", "2027-03-01")) {
            clock.set("${month}T12:00:00Z")
            assertEquals(0, s.savingsJob.runAll())
        }
        clock.set("2027-03-15T12:00:00Z")
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = true)) }
        assertEquals(0, s.savingsJob.runAll()) // Jan, Feb and Mar aren't caught up
        clock.set("2027-04-01T12:00:00Z")
        assertEquals(1, s.savingsJob.runAll())
        assertEquals(listOf("2027-04-01", "2026-12-01"), matt.entries(goal.id).map { it.onDate })
    }

    @Test fun `picking a new account after the bank was removed resumes saving from today`() = services { s ->
        val matt = clientFor("matt")
        val item = matt.link()
        val goal = matt.create(couch(item.accounts.first { it.type == "depository" }.id, day = 1))
        matt.delete("/v1/connections/${item.id}")
        clock.set("2027-02-10T12:00:00Z")
        assertEquals(0, s.savingsJob.runAll())
        // Link the bank again (new account rows) and pick its checking account.
        val again: ConnectionDto = matt.post("/v1/plaid/exchange") { setBody(ExchangeRequest("pub2", institutionName = "BCU")) }.body()
        matt.post("/v1/connections/${again.id}/sync")
        val newChecking = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.type == "depository" }.id
        assertEquals("2027-02-10", matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(accountId = newChecking)) }.body<SavingsGoalDto>().scheduleStart)
        assertEquals(0, s.savingsJob.runAll()) // Dec, Jan and Feb 1 aren't caught up
        clock.set("2027-03-01T12:00:00Z")
        assertEquals(1, s.savingsJob.runAll())
        assertEquals(listOf("2027-03-01"), matt.entries(goal.id).map { it.onDate })
    }

    @Test fun `one goal failing doesn't stop the others, and its own writes roll back`() {
        var failFor: UUID? = null
        val job = { db: com.qualityspend.db.Db, c: java.time.Clock ->
            object : SavingsJob(db, c) {
                override fun runGoal(tx: Tx, goalId: UUID): Int {
                    val added = super.runGoal(tx, goalId)
                    if (goalId == failFor) error("boom after writing")
                    return added
                }
            }
        }
        apiTest(plaid, clock, savingsJobFactory = job) { s ->
            val matt = clientFor("matt")
            val checking = matt.checking()
            val a = matt.create(couch(checking, day = 1))
            val b = matt.create(couch(checking, day = 1).copy(name = "Trip"))
            failFor = UUID.fromString(minOf(a.id, b.id)) // the first one the job runs (ordered by id)
            clock.set("2026-12-01T12:00:00Z")
            assertEquals(1, s.savingsJob.runAll())
            val byId = matt.goals().associateBy { it.id }
            assertEquals(0, byId.getValue(failFor.toString()).savedCents)
            assertNull(byId.getValue(failFor.toString()).scheduledThrough)
            assertEquals(20_000, byId.getValue(maxOf(a.id, b.id)).savedCents)
        }
    }

    @Test fun `requests without X-Time-Zone use the one remembered from earlier`() = services { s ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        matt.get("/v1/goals") { header("X-Time-Zone", "America/Chicago") }
        assertEquals("America/Chicago", s.db.tx { one("SELECT time_zone FROM users") { it.getString("time_zone") } })
        // 11:30 pm Nov 30 in Minneapolis, already Dec 1 in UTC: a goal made now, without the header, starts Nov 30.
        clock.set("2026-12-01T05:30:00Z")
        assertEquals("2026-11-30", matt.create(couch(checking)).scheduleStart)
    }

    @Test fun `restoring a paid entry whose purchase was paid again is refused`() = services { s ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("t-sofa", "IKEA", 900.0)))
        val goal = matt.create(couch(matt.checking()))
        // Enough saved that restoring wouldn't go below $0: the purchase being paid twice is what's refused.
        matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("one_time", 200_000)) }
        val (gid, tid) = s.db.tx {
            UUID.fromString(goal.id) to one("SELECT id FROM transactions WHERE plaid_txn_id = 't-sofa'") { it.getObject("id", UUID::class.java) }!!
        }
        // Phase 3 writes "paid" entries; set one up by hand: paid, removed, then paid again.
        val first = s.db.tx {
            one("INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, transaction_id) VALUES (?, 'paid', -90000, ?, ?) RETURNING id", gid, LocalDate.of(2026, 11, 28), tid) {
                it.getObject("id", UUID::class.java)
            }!!
        }
        matt.delete("/v1/goals/${goal.id}/entries/$first")
        s.db.tx { update("INSERT INTO savings_entries (goal_id, kind, amount_cents, on_date, transaction_id) VALUES (?, 'paid', -90000, ?, ?)", gid, LocalDate.of(2026, 11, 28), tid) }
        val saved = matt.goals().single().savedCents

        val r = matt.post("/v1/goals/${goal.id}/entries/$first/restore")
        assertEquals(HttpStatusCode.Conflict, r.status)
        assertEquals("already_paid", r.body<ErrorResponse>().code)
        assertEquals(saved, matt.goals().single().savedCents)
    }

    private suspend fun HttpClient.txns(): List<TransactionDto> = get("/v1/transactions").body<TransactionPage>().items
    private suspend fun HttpClient.byMerchant(m: String) = txns().single { it.merchant == m }
    private suspend fun HttpClient.spentInNovember() = get("/v1/budgets/2026-11").body<BudgetMonthDto>().totalSpentCents
    private suspend fun HttpClient.pay(txnId: String, goalId: String) = post("/v1/transactions/$txnId/paid-from-goal") { setBody(PayFromGoalRequest(goalId)) }
    private suspend fun HttpClient.add(goalId: String, cents: Long) = post("/v1/goals/$goalId/entries") { setBody(AddEntryRequest("one_time", cents)) }

    @Test fun `a purchase paid from savings leaves budgets in full, and removing that puts it back`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("t-sofa", "IKEA", 900.0), txn("t-lamp", "Target", 40.0), txn("t-refund", "Costco", -20.0)))
        val goal = matt.create(couch(matt.checking()))
        val sofa = matt.byMerchant("IKEA")
        val before = matt.spentInNovember()

        // Nothing saved yet: refused.
        assertEquals(HttpStatusCode.BadRequest, matt.pay(sofa.id, goal.id).status)
        matt.add(goal.id, 60_000)

        // $900 purchase, $600 saved: the goal gives what it has and is closed; the purchase leaves the budget in full.
        val paid = matt.pay(sofa.id, goal.id).also { assertEquals(HttpStatusCode.OK, it.status) }.body<PaidFromGoalResult>()
        assertEquals("paid", paid.goal.status)
        assertEquals(0, paid.goal.savedCents)
        assertEquals(60_000, paid.transaction.paidFromGoal?.amountCents)
        assertEquals("Couch", paid.transaction.paidFromGoal?.goalName)
        assertEquals(before - 90_000, matt.spentInNovember())
        assertNotNull(matt.byMerchant("IKEA").paidFromGoal) // still in Transactions
        matt.pay(sofa.id, goal.id).also {
            assertEquals(HttpStatusCode.Conflict, it.status)
            assertEquals("already_paid", it.body<ErrorResponse>().code)
        }

        // Undo: back in the budget, and the goal reopens with its money.
        val undone = matt.delete("/v1/transactions/${sofa.id}/paid-from-goal").body<PaidFromGoalResult>()
        assertNull(undone.transaction.paidFromGoal)
        assertEquals("active", undone.goal.status)
        assertEquals(60_000, undone.goal.savedCents)
        assertEquals(before, matt.spentInNovember())
        assertEquals(HttpStatusCode.NotFound, matt.delete("/v1/transactions/${sofa.id}/paid-from-goal").status)

        // Money left: the goal keeps it until "Release it" (status paid), which can be undone (reopen).
        matt.add(goal.id, 100_000)
        val partial = matt.pay(sofa.id, goal.id).body<PaidFromGoalResult>()
        assertEquals("active", partial.goal.status)
        assertEquals(70_000, partial.goal.savedCents)
        val lamp = matt.byMerchant("Target")
        assertEquals(HttpStatusCode.OK, matt.pay(lamp.id, goal.id).status) // several purchases, one goal
        assertEquals(66_000, matt.goals().single().savedCents)
        val released: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "paid")) }.body()
        assertEquals("paid", released.status)
        assertEquals("goal_closed", matt.add(goal.id, 100).body<ErrorResponse>().code)
        val reopened: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "active")) }.body()
        assertEquals("active", reopened.status)

        // Not spending: refunds and excluded rows. Someone else's purchase or goal: 404.
        assertEquals(HttpStatusCode.BadRequest, matt.pay(matt.byMerchant("Costco").id, goal.id).status)
        matt.delete("/v1/transactions/${lamp.id}/paid-from-goal")
        matt.patch("/v1/transactions/${lamp.id}") { setBody(TransactionUpdate(excluded = true)) }
        assertEquals(HttpStatusCode.BadRequest, matt.pay(lamp.id, goal.id).status)
        val ana = clientFor("ana")
        assertEquals(HttpStatusCode.NotFound, ana.pay(sofa.id, goal.id).status)
        assertEquals(HttpStatusCode.NotFound, ana.delete("/v1/transactions/${sofa.id}/paid-from-goal").status)
        assertEquals(HttpStatusCode.NotFound, matt.pay(sofa.id, UUID.randomUUID().toString()).status)
    }

    @Test fun `a reached goal paid from keeps what's left and stays reached until it's met or raised`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("t-sofa", "IKEA", 850.0)))
        val goal = matt.create(couch(matt.checking(), goal = 100_000))
        assertEquals("reached", matt.add(goal.id, 100_000).body<GoalEntryResult>().goal.status)
        val sofa = matt.byMerchant("IKEA")

        // $850 from a reached $1,000 goal: $150 kept, still reached (saves nothing more).
        val paid = matt.pay(sofa.id, goal.id).body<PaidFromGoalResult>().goal
        assertEquals(15_000, paid.savedCents)
        assertEquals("reached" to true, paid.status to paid.kept)

        // A rename, a smaller goal amount and a take-out don't restart saving.
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(name = "Sofa", goalCents = 90_000)) }.body<SavingsGoalDto>()
            .also { assertEquals("reached" to true, it.status to it.kept) }
        matt.post("/v1/goals/${goal.id}/entries") { setBody(AddEntryRequest("withdrawal", 5_000)) }.body<GoalEntryResult>().goal
            .also { assertEquals("reached" to true, it.status to it.kept) }

        // Undo: met again ($950 of $900), an ordinary reached goal.
        val undone = matt.unpay(sofa.id).body<PaidFromGoalResult>().goal
        assertEquals(95_000, undone.savedCents)
        assertEquals("reached" to false, undone.status to undone.kept)

        // Paid again, then a bigger goal amount: saving restarts from today.
        matt.pay(sofa.id, goal.id).body<PaidFromGoalResult>().goal.also { assertEquals(true, it.kept) }
        val raised: SavingsGoalDto = matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(goalCents = 120_000)) }.body()
        assertEquals("active" to false, raised.status to raised.kept)
    }

    @Test fun `paid from savings moves to the posted purchase when a pending one posts`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("sofa-p", "IKEA", 900.0, pending = true)))
        val connection = matt.link()
        val checking = connection.accounts.first { it.type == "depository" }.id
        val goal = matt.create(couch(checking))
        matt.add(goal.id, 100_000)
        val pending = matt.byMerchant("IKEA")
        assertEquals(HttpStatusCode.OK, matt.pay(pending.id, goal.id).status)
        val before = matt.spentInNovember()

        plaid.page(added = listOf(txn("sofa", "IKEA", 900.0, pendingId = "sofa-p")), removed = listOf("sofa-p"))
        matt.post("/v1/connections/${connection.id}/sync")

        val posted = matt.byMerchant("IKEA")
        assertEquals(false, posted.pending)
        assertEquals(goal.id, posted.paidFromGoal?.goalId)
        assertEquals(90_000, posted.paidFromGoal?.amountCents)
        assertEquals(posted.id, matt.entries(goal.id).first { it.kind == "paid" }.transactionId)
        assertEquals(10_000, matt.goals().single().savedCents)
        assertEquals(before, matt.spentInNovember()) // still out of the budget
    }

    private suspend fun HttpClient.budgetLine(name: String) =
        get("/v1/budgets/2026-11").body<BudgetMonthDto>().lines.first { it.categoryName == name }.spentCents
    private suspend fun HttpClient.unpay(txnId: String) = delete("/v1/transactions/$txnId/paid-from-goal")

    @Test fun `a charge that posts for less takes only that from the goal`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("sofa-p", "IKEA", 900.0, pending = true)))
        val connection = matt.link()
        val goal = matt.create(couch(connection.accounts.first { it.type == "depository" }.id))
        matt.add(goal.id, 100_000)
        matt.pay(matt.byMerchant("IKEA").id, goal.id)
        assertEquals(10_000, matt.goals().single().savedCents)

        plaid.page(added = listOf(txn("sofa", "IKEA", 850.0, pendingId = "sofa-p")), removed = listOf("sofa-p"))
        matt.post("/v1/connections/${connection.id}/sync")
        assertEquals(85_000, matt.byMerchant("IKEA").paidFromGoal?.amountCents)
        assertEquals(15_000, matt.goals().single().savedCents)
    }

    @Test fun `a paid purchase the bank removes gives the goal its money back`() = services { s ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("sofa-p", "IKEA", 900.0, pending = true)))
        val connection = matt.link()
        val goal = matt.create(couch(connection.accounts.first { it.type == "depository" }.id))
        matt.add(goal.id, 90_000)
        assertEquals("paid", matt.pay(matt.byMerchant("IKEA").id, goal.id).body<PaidFromGoalResult>().goal.status)

        // The hold is dropped: removed, nothing posted in its place.
        plaid.page(removed = listOf("sofa-p"))
        matt.post("/v1/connections/${connection.id}/sync")
        val after = matt.goals().single()
        assertEquals("active", after.status)
        assertEquals(90_000, after.savedCents)
        // Its "Paid" line can't come back: the purchase is gone.
        val entry = s.db.tx { one("SELECT id FROM savings_entries WHERE kind = 'paid'") { it.getObject("id", UUID::class.java) }!! }
        matt.post("/v1/goals/${goal.id}/entries/$entry/restore").also {
            assertEquals(HttpStatusCode.Conflict, it.status)
            assertEquals("purchase_removed", it.body<ErrorResponse>().code)
        }
    }

    @Test fun `split, hidden, excluded, completed and uncategorized purchases paid from savings`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("t-target", "Target", 100.0), txn("t-odd", "Odd shop", 30.0, primary = null)))
        val checking = matt.checking()
        val goal = matt.create(couch(checking))
        matt.add(goal.id, 500_000)
        val categories: List<CategoryDto> = matt.get("/v1/categories").body()
        fun cat(name: String) = categories.first { it.name == name }.id

        // Split: every line leaves the budget.
        val target = matt.byMerchant("Target")
        matt.put("/v1/transactions/${target.id}/splits") { setBody(SplitsRequest(listOf(SplitDto(cat("Household"), 6_000), SplitDto(cat("Kids & school"), 4_000)))) }
        val household = matt.budgetLine("Household")
        val kids = matt.budgetLine("Kids & school")
        matt.pay(target.id, goal.id)
        assertEquals(household - 6_000, matt.budgetLine("Household"))
        assertEquals(kids - 4_000, matt.budgetLine("Kids & school"))

        // Excluding a paid purchase is refused (excluded rows aren't spending).
        matt.patch("/v1/transactions/${target.id}") { setBody(TransactionUpdate(excluded = true)) }.also {
            assertEquals(HttpStatusCode.Conflict, it.status)
            assertEquals("paid_from_savings", it.body<ErrorResponse>().code)
        }

        // Uncategorized: left out of Overview's uncategorized count too.
        suspend fun uncategorized() = matt.get("/v1/overview?month=2026-11").body<OverviewDto>().uncategorizedCount
        val odd = matt.byMerchant("Odd shop")
        val before = uncategorized()
        matt.pay(odd.id, goal.id)
        assertEquals(before - 1, uncategorized())

        // A completed goal stays completed when a payment is undone; the purchase counts again.
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "completed")) }
        val undone = matt.unpay(odd.id).body<PaidFromGoalResult>()
        assertEquals("completed", undone.goal.status)
        assertEquals(before, uncategorized())

        // Hidden account: 404 both ways.
        val visa = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.type == "credit" }.id
        matt.patch("/v1/accounts/$visa") { setBody(AccountUpdate(shown = false)) }
        assertEquals(HttpStatusCode.NotFound, matt.unpay(target.id).status)
        val other = matt.create(couch(checking).copy(name = "Rug"))
        matt.add(other.id, 10_000)
        assertEquals(HttpStatusCode.NotFound, matt.pay(odd.id, other.id).status)
    }

    @Test fun `the bank changing an amount caps the payment, and unlinking the bank undoes it`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("t-sofa", "IKEA", 900.0)))
        val connection = matt.link()
        val goal = matt.create(couch(connection.accounts.first { it.type == "depository" }.id))
        matt.add(goal.id, 100_000)
        matt.pay(matt.byMerchant("IKEA").id, goal.id)

        plaid.page(modified = listOf(txn("t-sofa", "IKEA", 850.0)))
        matt.post("/v1/connections/${connection.id}/sync")
        assertEquals(85_000, matt.byMerchant("IKEA").paidFromGoal?.amountCents)
        assertEquals(15_000, matt.goals().single().savedCents)

        assertEquals(true, matt.delete("/v1/connections/${connection.id}").status.isSuccess())
        assertEquals(100_000, matt.goals().single().savedCents)
    }

    @Test fun `a removed purchase gives a completed goal its money back, and it stays completed`() = services { _ ->
        val matt = clientFor("matt")
        plaid.page(added = listOf(txn("sofa-p", "IKEA", 300.0, pending = true)))
        val connection = matt.link()
        val goal = matt.create(couch(connection.accounts.first { it.type == "depository" }.id))
        matt.add(goal.id, 100_000)
        matt.pay(matt.byMerchant("IKEA").id, goal.id)
        matt.patch("/v1/goals/${goal.id}") { setBody(UpdateGoalRequest(status = "completed")) }

        plaid.page(removed = listOf("sofa-p"))
        matt.post("/v1/connections/${connection.id}/sync")
        val after = matt.goals().single()
        assertEquals("completed", after.status)
        assertEquals(100_000, after.savedCents)
    }

    @Test fun `accounts report what's set aside`() = services { _ ->
        val matt = clientFor("matt")
        val checking = matt.checking()
        suspend fun setAside() = matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.id == checking }.setAsideCents
        suspend fun add(id: String, cents: Long) = matt.post("/v1/goals/$id/entries") { setBody(AddEntryRequest("one_time", cents)) }.body<GoalEntryResult>()

        val couch = matt.create(couch(checking))
        val trip = matt.create(couch(checking, goal = 10_000).copy(name = "Trip"))
        val bike = matt.create(couch(checking).copy(name = "Bike"))
        val removed = add(couch.id, 50_000).entry
        add(couch.id, 120_000)
        matt.delete("/v1/goals/${couch.id}/entries/${removed.id}") // removed entries don't count
        add(trip.id, 10_000) // reached: still set aside
        add(bike.id, 30_000)
        matt.patch("/v1/goals/${bike.id}") { setBody(UpdateGoalRequest(status = "completed")) } // completed: released
        assertEquals(130_000, setAside())
        assertEquals(0, matt.get("/v1/connections").body<List<ConnectionDto>>().single().accounts.first { it.type == "credit" }.setAsideCents)

        // Hidden account: saving pauses, but the money is still set aside.
        matt.patch("/v1/accounts/$checking") { setBody(AccountUpdate(shown = false)) }
        assertEquals(130_000, setAside())
    }

    @Test fun `the SQL list of statuses that hold money matches the shared rule`() {
        val shared = com.qualityspend.shared.model.GoalStatus.entries.filter { it.holdsMoney }.joinToString(", ", "(", ")") { "'${it.wire}'" }
        assertEquals(shared, com.qualityspend.service.HOLDS_MONEY_SQL)
    }
}
