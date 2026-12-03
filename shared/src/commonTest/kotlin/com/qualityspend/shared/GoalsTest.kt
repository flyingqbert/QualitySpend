package com.qualityspend.shared

import kotlin.test.assertTrue
import com.qualityspend.shared.model.withSavingPaused
import kotlin.test.assertNotNull
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.newGoal
import com.qualityspend.shared.repo.problem
import com.qualityspend.shared.repo.changesFrom
import com.qualityspend.shared.api.GoalEntryResult
import com.qualityspend.shared.api.PaidFromGoalDto
import com.qualityspend.shared.api.PaidFromGoalResult
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.moneyLeftDisplay
import com.qualityspend.shared.display.pickerSubtitle
import com.qualityspend.shared.display.text
import com.qualityspend.shared.display.nextContribution
import com.qualityspend.shared.display.ordinal
import com.qualityspend.shared.display.projectionText
import com.qualityspend.shared.display.scheduleText
import com.qualityspend.shared.fake.FakeAppClock
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.afterPaying
import com.qualityspend.shared.model.afterUnpaying
import com.qualityspend.shared.model.canPayFrom
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.repo.TransactionStore
import kotlinx.datetime.yearMonth
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.withSaved
import com.qualityspend.shared.model.reopened
import com.qualityspend.shared.model.edited
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.GoalsRepositoryImpl
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class GoalsTest {
    private val data = FakeQualitySpendData()
    private val today = data.today

    private fun goal(saved: Long = 170_000, goal: Long = 500_000, day: Int = 1, through: LocalDate? = LocalDate(2026, 11, 1), status: GoalStatus = GoalStatus.Active) =
        SavingsGoal("g1", "Couch", 0, Money(goal), "acc", Money(20_000), day, status, Money(saved), LocalDate(2026, 5, 20), through)

    // ---------- maths ----------

    @Test fun `scheduled dates clamp the last day and keep one per month`() {
        assertEquals(LocalDate(2027, 2, 28), GoalMath.scheduledDate(YearMonth(2027, 2), GoalMath.LAST_DAY))
        assertEquals(LocalDate(2028, 2, 29), GoalMath.scheduledDate(YearMonth(2028, 2), GoalMath.LAST_DAY))
        // Before the first one: the first date on or after the start.
        assertEquals(LocalDate(2026, 12, 1), GoalMath.nextScheduledDate(1, LocalDate(2026, 11, 2), null))
        assertEquals(LocalDate(2026, 11, 2), GoalMath.nextScheduledDate(2, LocalDate(2026, 11, 2), null))
        // After one: next month, even if the day moved later in the same month.
        assertEquals(LocalDate(2027, 1, 15), GoalMath.nextScheduledDate(15, LocalDate(2026, 5, 1), LocalDate(2026, 12, 1)))
        // Back to saving on Jun 10 after reaching in January: no catch-up.
        assertEquals(LocalDate(2027, 7, 1), GoalMath.nextScheduledDate(1, LocalDate(2027, 6, 10), LocalDate(2027, 1, 1)))
        assertEquals("2026-03", GoalMath.periodKey(LocalDate(2026, 3, 1)))
    }

    @Test fun `contributions cap at the goal and status follows the saved amount`() {
        assertEquals(Money(10_000), GoalMath.cappedContribution(Money(20_000), Money(40_000), Money(50_000)))
        assertEquals(Money.ZERO, GoalMath.cappedContribution(Money(20_000), Money(60_000), Money(50_000)))
        assertEquals(GoalStatus.Reached, GoalMath.statusFor(GoalStatus.Active, Money(50_000), Money(50_000)))
        assertEquals(GoalStatus.Active, GoalMath.statusFor(GoalStatus.Reached, Money(49_999), Money(50_000)))
        assertEquals(GoalStatus.Completed, GoalMath.statusFor(GoalStatus.Completed, Money(0), Money(50_000)))
        assertEquals(false, GoalMath.canWithdraw(Money(170_001), Money(170_000)))

        val reached = goal(saved = 500_000, status = GoalStatus.Reached)
        val back = reached.withSaved(Money(-1), today)
        assertEquals(GoalStatus.Active, back.status)
        assertEquals(today, back.scheduleStart)
        assertEquals(LocalDate(2026, 11, 1), back.scheduledThrough)
    }

    // ---------- display ----------

    @Test fun `schedule and next contribution text`() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "28th"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 28).map(::ordinal))
        assertEquals("\$200 on the 1st", goal().scheduleText())
        assertEquals("\$200 on the last day", goal(day = 31).scheduleText())
        assertEquals("Next: \$200 on Dec 1", goal().nextContribution(today)!!.text)
        assertEquals("Next: \$50.50 on Dec 1", goal(saved = 494_950).nextContribution(today)!!.text)
        assertNull(goal(saved = 500_000, status = GoalStatus.Reached).nextContribution(today))
        assertNull(goal().nextContribution(today, accounts = emptyList()))
        assertNull(goal().copy(accountId = null).nextContribution(today))
        // 17 more monthly contributions from Dec 1 (the last cut to $100) reach $5,000 on Apr 1, 2028.
        assertEquals("Reaches \$5,000 by Apr 2028", goal().projectionText(today))
        assertEquals(LocalDate(2026, 12, 1), GoalMath.projectedReachDate(goal(saved = 480_000), today))
        assertNull(goal(saved = 500_000, status = GoalStatus.Reached).projectionText(today))
    }

    @Test fun `goal row display`() {
        val d = goal().display(today)
        assertEquals("\$1,700", d.savedText)
        assertEquals("of \$5,000", d.ofText)
        assertEquals(34, d.percent)
        assertEquals("\$3,300 to go · next \$200 on Dec 1", d.progressLine)
        assertEquals("Couch, \$1,700 of \$5,000 saved, 34%, \$200 on the 1st", d.accessibilityText)
        assertEquals("Goal reached", goal(saved = 520_000, status = GoalStatus.Reached).display(today).statusText)
        assertEquals(100, goal(saved = 520_000, status = GoalStatus.Reached).display(today).percent)
        val paused = goal().display(today, accounts = emptyList())
        assertEquals("Paused: pick an account", paused.statusText)
        assertEquals("\$3,300 to go", paused.progressLine)
        assertEquals("Monthly", data.couchEntries.first().display(today).title)
        val entry = data.couchEntries.first { it.note != null }.display(today)
        assertEquals("Added", entry.title)
        assertEquals("+\$500.00", entry.amountText)
        assertEquals("Aug 14", entry.dateText)
    }

    // ---------- fake ----------

    @Test fun `fake goals add, take out, reach and undo`() = runTest {
        val b = FakeBackend()
        val repo = b.goals
        assertEquals(listOf("Couch", "Summer trip"), repo.goals.value.value!!.map { it.name })
        assertEquals(Money(170_000), repo.goal(FakeQualitySpendData.GOAL_COUCH)!!.saved)
        val tooMuch = repo.takeOut(FakeQualitySpendData.GOAL_COUCH, Money(170_001))
        assertEquals("You can take out up to \$1,700.", (tooMuch as ApiResult.Err).error.message)
        val add = repo.addMoney(FakeQualitySpendData.GOAL_COUCH, Money(330_000)) as ApiResult.Ok
        assertEquals(GoalStatus.Reached, repo.goal(FakeQualitySpendData.GOAL_COUCH)!!.status)
        repo.removeEntry(FakeQualitySpendData.GOAL_COUCH, add.value.id)
        assertEquals(GoalStatus.Active, repo.goal(FakeQualitySpendData.GOAL_COUCH)!!.status)
        assertEquals(Money(170_000), repo.goal(FakeQualitySpendData.GOAL_COUCH)!!.saved)
        repo.restoreEntry(FakeQualitySpendData.GOAL_COUCH, add.value)
        assertEquals(Money(500_000), repo.goal(FakeQualitySpendData.GOAL_COUCH)!!.saved)
        // Closed goals refuse ledger changes.
        repo.setStatus(FakeQualitySpendData.GOAL_COUCH, GoalStatus.Completed)
        assertIs<ApiResult.Err>(repo.addMoney(FakeQualitySpendData.GOAL_COUCH, Money(100)))
    }

    // ---------- real repository ----------

    private suspend fun <T> StateFlow<T>.await(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(predicate) } }

    private fun goalDto(saved: Long, status: String = "active") = SavingsGoalDto(
        "g1", "Couch", 0, 500_000, "acc", 20_000, "day_of_month", 1, status = status, savedCents = saved,
        scheduleStart = "2026-05-20", scheduledThrough = "2026-11-01",
    )

    private fun entryDto(id: String, cents: Long, kind: String = "one_time") =
        SavingsEntryDto(id, "g1", kind, cents, "2026-11-28", createdAt = "2026-11-28T21:00:00Z")

    @Test fun `adding money is instant and the server's entry replaces the pending one`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        server.on("GET /v1/goals/g1/entries") { ok(json(SavingsEntryPage(listOf(entryDto("e1", 20_000, "scheduled")), null))) }
        repo.refresh(); repo.refreshEntries("g1")
        val gate = CompletableDeferred<Unit>()
        server.on("POST /v1/goals/g1/entries") {
            gate.await()
            ok(json(GoalEntryResult(goalDto(220_000), entryDto("e2", 50_000))), HttpStatusCode.Created)
        }
        val call = async { repo.addMoney("g1", Money(50_000), "bonus") }
        repo.goals.await { it.value!!.single().saved == Money(220_000) }
        assertEquals(2, repo.entries("g1").value.value!!.size)
        gate.complete(Unit)
        assertIs<ApiResult.Ok<*>>(call.await())
        assertEquals(listOf("e2", "e1"), repo.entries("g1").value.value!!.map { it.id })
    }

    @Test fun `the ledger loads a page at a time, and a refresh starts over`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        server.on("GET /v1/goals/g1/entries") { req ->
            when (req.url.parameters["cursor"]) {
                null -> ok(json(SavingsEntryPage(listOf(entryDto("e3", 100), entryDto("e2", 100)), "c1")))
                "c1" -> ok(json(SavingsEntryPage(listOf(entryDto("e1", 100)), null)))
                else -> error(HttpStatusCode.BadRequest, "bad_request")
            }
        }
        repo.refresh(); repo.refreshEntries("g1")
        assertEquals("50", server.requests.last().url.parameters["limit"])
        assertEquals(listOf("e3", "e2"), repo.entries("g1").value.value!!.map { it.id })
        assertTrue(repo.entriesPaging("g1").value.hasMore)

        assertIs<ApiResult.Ok<*>>(repo.loadMoreEntries("g1"))
        assertEquals(listOf("e3", "e2", "e1"), repo.entries("g1").value.value!!.map { it.id })
        assertEquals(com.qualityspend.shared.repo.EntriesPaging(), repo.entriesPaging("g1").value)
        // Nothing left: no request.
        val before = server.requests.size
        repo.loadMoreEntries("g1")
        assertEquals(before, server.requests.size)

        // A refresh goes back to the first page.
        repo.refreshEntries("g1")
        assertEquals(listOf("e3", "e2"), repo.entries("g1").value.value!!.map { it.id })
        assertTrue(repo.entriesPaging("g1").value.hasMore)

        // A failed page keeps what's loaded and says so.
        server.on("GET /v1/goals/g1/entries") { req ->
            if (req.url.parameters["cursor"] == null) ok(json(SavingsEntryPage(listOf(entryDto("e3", 100)), "c1")))
            else error(HttpStatusCode.ServiceUnavailable, "internal")
        }
        repo.refreshEntries("g1")
        assertIs<ApiResult.Err>(repo.loadMoreEntries("g1"))
        assertEquals(listOf("e3"), repo.entries("g1").value.value!!.map { it.id })
        val paging = repo.entriesPaging("g1").value
        assertTrue(paging.hasMore && !paging.loadingMore && paging.error != null)
    }

    @Test fun `a failed take-out rolls back, and too much fails without a request`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        server.on("GET /v1/goals/g1/entries") { ok(json(SavingsEntryPage(listOf(entryDto("e1", 170_000)), null))) }
        repo.refresh(); repo.refreshEntries("g1")
        val before = server.requests.size
        assertIs<AppError.Validation>((repo.takeOut("g1", Money(170_001)) as ApiResult.Err).error)
        assertEquals(before, server.requests.size)

        server.on("POST /v1/goals/g1/entries") { error(HttpStatusCode.ServiceUnavailable, "internal") }
        assertIs<ApiResult.Err>(repo.takeOut("g1", Money(10_000)))
        assertEquals(Money(170_000), repo.goal("g1")!!.saved)
        assertEquals(listOf("e1"), repo.entries("g1").value.value!!.map { it.id })

        // Mark complete rolls back too.
        server.on("PATCH /v1/goals/g1") { error(HttpStatusCode.ServiceUnavailable, "internal") }
        assertIs<ApiResult.Err>(repo.setStatus("g1", GoalStatus.Completed))
        assertEquals(GoalStatus.Active, repo.goal("g1")!!.status)
    }

    @Test fun `edits send only what changed, and a failed add reverses only its own amount`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        repo.refresh()
        server.on("PATCH /v1/goals/g1") { ok(json(goalDto(170_000).copy(name = "Sofa"))) }
        repo.update("g1", com.qualityspend.shared.model.GoalDraft("Sofa", Money(500_000), "acc", Money(20_000), 1))
        assertEquals("""{"name":"Sofa","goalCents":null,"accountId":null,"contributionCents":null,"schedule":null,"scheduleDay":null,"status":null,"paycheckPayer":null,"paycheckEvery":null,"autoIncrease":null,"autoSave":null,"paused":null}""", server.bodyOf(server.requests.last()))

        // Two adds in flight, each answered when the test says so (one handler, registered before either starts).
        val gateA = CompletableDeferred<Unit>()
        val gateB = CompletableDeferred<Unit>()
        server.on("POST /v1/goals/g1/entries") { req ->
            if ("\"amountCents\":10000" in server.bodyOf(req)) {
                gateA.await()
                error(HttpStatusCode.ServiceUnavailable, "internal")
            } else {
                gateB.await()
                ok(json(GoalEntryResult(goalDto(175_000), entryDto("e5", 5_000))), HttpStatusCode.Created)
            }
        }
        val a = async { repo.addMoney("g1", Money(10_000)) }
        repo.goals.await { it.value!!.single().saved == Money(180_000) }
        val b = async { repo.addMoney("g1", Money(5_000)) }
        repo.goals.await { it.value!!.single().saved == Money(185_000) }
        // The first fails: only its own $100 comes off; the second's $50 stays.
        gateA.complete(Unit)
        assertIs<ApiResult.Err>(a.await())
        assertEquals(Money(175_000), repo.goal("g1")!!.saved)
        gateB.complete(Unit)
        assertIs<ApiResult.Ok<*>>(b.await())
        assertEquals(Money(175_000), repo.goal("g1")!!.saved)
    }

    @Test fun `a restore the server refuses rolls back`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        server.on("GET /v1/goals/g1/entries") { ok(json(SavingsEntryPage(listOf(entryDto("e1", 170_000)), null))) }
        repo.refresh(); repo.refreshEntries("g1")
        val removed = entryDto("e9", 5_000).let { SavingsEntryDto(it.id, it.goalId, it.kind, it.amountCents, it.onDate, createdAt = it.createdAt) }
        server.on("POST /v1/goals/g1/entries/e9/restore") { error(HttpStatusCode.Conflict, "goal_closed", "This goal is complete.") }
        val r = repo.restoreEntry("g1", com.qualityspend.shared.model.SavingsEntry(removed.id, "g1", com.qualityspend.shared.model.EntryKind.OneTime, Money(5_000), today, createdAt = Instant.parse("2026-11-28T21:00:00Z")))
        assertIs<AppError.Validation>((r as ApiResult.Err).error)
        assertEquals(Money(170_000), repo.goal("g1")!!.saved)
        assertEquals(listOf("e1"), repo.entries("g1").value.value!!.map { it.id })
    }

    @Test fun `two refreshes at once send one request`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator(), TransactionStore())
        val gate = CompletableDeferred<Unit>()
        server.on("GET /v1/goals") { gate.await(); ok(json(listOf(goalDto(170_000)))) }
        val a = async { repo.refresh() }
        val b = async { repo.refresh() }
        gate.complete(Unit)
        assertIs<ApiResult.Ok<*>>(a.await())
        assertIs<ApiResult.Ok<*>>(b.await())
        assertEquals(1, server.requests.count { it.url.encodedPath == "/v1/goals" })
        // Once it's done, the next refresh sends a new request.
        repo.refresh()
        assertEquals(2, server.requests.count { it.url.encodedPath == "/v1/goals" })
    }

    // ---------- Paid from savings ----------

    @Test fun `a paused goal shows Paused, has no next contribution, and resumes from today`() {
        val couch = data.goals.first { it.name == "Couch" }
        assertTrue(couch.canPause)
        val paused = couch.copy(scheduleStart = kotlinx.datetime.LocalDate(2026, 8, 1)).withSavingPaused(true, today)
        assertEquals("Paused", paused.display(today).statusText)
        assertEquals(true, paused.display(today).savingPaused)
        assertEquals(null, paused.nextContribution(today))
        assertEquals(null, paused.projectionText(today))
        val resumed = paused.withSavingPaused(false, today)
        assertEquals(false to today, resumed.savingPaused to resumed.scheduleStart)
        assertEquals(false, data.goals.first { it.status == GoalStatus.Reached }.canPause)
    }

    @Test fun `with Auto save off a goal saves nothing on its own, and turning it on saves from today`() {
        val couch = data.goals.first { it.name == "Couch" }
        val draft = com.qualityspend.shared.model.GoalDraft(couch.name, couch.goal, couch.accountId, Money.ZERO, couch.scheduleDay, autoSave = false)
        val off = couch.edited(draft, today)
        assertEquals(false, off.autoSave)
        assertEquals(couch.contribution, off.contribution) // kept for turning it back on
        assertEquals(null, off.nextContribution(today))
        assertEquals(null, off.projectionText(today))
        assertEquals("Auto save off", off.display(today).statusText)
        assertEquals("${off.left.formatShort()} to go", off.display(today).progressLine)
        // Adding a bonus that meets the goal still reaches it.
        assertEquals(GoalStatus.Reached, off.withSaved(off.left, today).status)
        // Back on: saves from today, no catch-up.
        val on = off.copy(scheduleStart = kotlinx.datetime.LocalDate(2026, 8, 1))
            .edited(draft.copy(contribution = Money(20_000), autoSave = true), today)
        assertEquals(true to today, on.autoSave to on.scheduleStart)
        // A new goal without Auto save: no amount needed; with it off, a paycheck or increase isn't allowed.
        assertEquals(false, draft.newGoal(today).autoSave)
        assertEquals(null, draft.problem())
        assertNotNull(draft.copy(increase = IncreasePlan(IncreaseKind.Percent, 500, 12)).problem())
        assertNotNull(draft.copy(autoSave = true).problem())
        val req = draft.changesFrom(couch)
        assertEquals(false to null, req.autoSave to req.contributionCents)
    }

    @Test fun `a kept goal stays reached until it's met again, its goal is raised, or it's reopened`() {
        val trip = data.goals.first { it.status == GoalStatus.Reached }
        val kept = trip.afterPaying(Money(10_000), today)
        assertEquals("Kept · not saving", kept.display(today).statusText)
        // Taking out more or adding some back (still below the goal) doesn't restart saving.
        assertEquals(GoalStatus.Reached to true, kept.withSaved(Money(-100), today).let { it.status to it.kept })
        assertEquals(GoalStatus.Reached to true, kept.withSaved(Money(100), today).let { it.status to it.kept })
        // Met again: an ordinary reached goal (a later take-out restarts saving as usual).
        val met = kept.withSaved(Money(10_000), today)
        assertEquals(GoalStatus.Reached to false, met.status to met.kept)
        assertEquals(GoalStatus.Active, met.withSaved(Money(-1), today).status)
        // A bigger goal amount restarts saving from today; a rename or a smaller one doesn't.
        val draft = com.qualityspend.shared.model.GoalDraft(kept.name, kept.goal, kept.accountId, kept.contribution, kept.scheduleDay)
        assertEquals(GoalStatus.Active to false, kept.edited(draft.copy(goal = kept.goal + Money(1)), today).let { it.status to it.kept })
        assertEquals(GoalStatus.Reached to true, kept.edited(draft.copy(name = "Trip 2", goal = kept.goal - Money(1)), today).let { it.status to it.kept })
        // Reopened after Mark complete: no longer kept.
        assertEquals(false, kept.copy(status = GoalStatus.Completed).reopened(today).kept)
    }

    @Test fun `paying from a goal takes at most what's saved and closes an emptied goal`() {
        val couch = data.goals.first { it.name == "Couch" } // $1,700 saved, active
        assertEquals(Money(170_000), GoalMath.paidAmount(Money(250_000), couch.saved))
        assertEquals(Money(50_000), GoalMath.paidAmount(Money(50_000), couch.saved))
        val emptied = couch.afterPaying(Money(170_000), today)
        assertEquals(GoalStatus.Paid, emptied.status)
        assertEquals(Money.ZERO, emptied.saved)
        val partial = couch.afterPaying(Money(50_000), today)
        assertEquals(GoalStatus.Active, partial.status)
        assertEquals(Money(120_000), partial.saved)
        // Undo: a paid goal reopens with its money.
        assertEquals(GoalStatus.Active, emptied.afterUnpaying(Money(170_000), today).status)
        // A reached goal keeps what's left and stays reached; undone, it's an ordinary reached goal again.
        val trip = data.goals.first { it.status == GoalStatus.Reached }
        val kept = trip.afterPaying(Money(10_000), today)
        assertEquals(GoalStatus.Reached to true, kept.status to kept.kept)
        val undone = kept.afterUnpaying(Money(10_000), today)
        assertEquals(GoalStatus.Reached to false, undone.status to undone.kept)
        assertEquals(false, emptied.canPayFrom)
        assertEquals(true, couch.canPayFrom)
        val left = GoalPayment(sampleTxnDto("t1").toDomain(), partial).moneyLeftDisplay()
        assertEquals("\$1,200 left in Couch", left.title)
        assertEquals("Keep \$1,200 in Couch", left.keepText)
        assertEquals("Take \$1,200 out", left.takeOutText)
        assertEquals("\$1,200 still in Couch", left.stillInText)
        assertEquals(false, GoalPayment(sampleTxnDto("t1").toDomain(), partial).asksKeepOrTakeOut) // still saving: no question
        assertEquals(true, GoalPayment(sampleTxnDto("t1").toDomain(), partial, reachedBefore = true).asksKeepOrTakeOut)
        assertEquals("Paid from Couch", PaidFromGoal("g", "Couch", "e", Money(1)).text)
        assertEquals("\$1,700 saved", couch.pickerSubtitle(Money(21_263)))
        assertEquals("\$1,700 saved · covers \$1,700 of \$2,500", couch.pickerSubtitle(Money(250_000)))
    }

    @Test fun `paying from a goal is instant on the purchase and the goal, and rolls back on failure`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val store = TransactionStore()
        var changed = 0
        val coordinator = CacheCoordinator().apply { onDataChanged { changed++ } }
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), coordinator, store)
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(170_000)))) }
        repo.refresh()
        val sofa = sampleTxnDto("t1", "IKEA", cents = 90_000)
        store.putAll(listOf(sofa.toDomain()))

        // Refused locally: refunds, and a goal with nothing in it.
        store.putAll(listOf(sampleTxnDto("t2", cents = -500).toDomain()))
        assertIs<AppError.Validation>((repo.payFromGoal("t2", "g1") as ApiResult.Err).error)

        val gate = CompletableDeferred<Unit>()
        val paidDto = sofa.copy(paidFromGoal = PaidFromGoalDto("g1", "Couch", "e7", 90_000))
        server.on("POST /v1/transactions/t1/paid-from-goal") {
            gate.await()
            ok(json(PaidFromGoalResult(paidDto, goalDto(80_000))))
        }
        val call = async { repo.payFromGoal("t1", "g1") }
        repo.goals.await { it.value!!.single().saved == Money(80_000) }
        assertEquals(true, store["t1"]!!.paidFromGoal!!.isPending)
        gate.complete(Unit)
        val payment = (call.await() as ApiResult.Ok).value
        assertEquals("e7", store["t1"]!!.paidFromGoal!!.entryId)
        assertEquals(true, payment.moneyLeft)
        assertEquals(1, changed) // budgets refresh
        assertEquals("""{"goalId":"g1"}""", server.bodyOf(server.requests.last()))

        // Undo fails: the purchase stays paid and the goal keeps what it had.
        server.on("DELETE /v1/transactions/t1/paid-from-goal") { error(HttpStatusCode.ServiceUnavailable, "internal") }
        assertIs<ApiResult.Err>(repo.removePaidFromGoal("t1"))
        assertEquals("e7", store["t1"]!!.paidFromGoal?.entryId)
        assertEquals(Money(80_000), repo.goal("g1")!!.saved)
        // Paying again fails locally (already paid).
        assertIs<AppError.Validation>((repo.payFromGoal("t1", "g1") as ApiResult.Err).error)
    }

    @Test fun `the fake leaves a paid purchase out of the budget and puts it back on undo`() = runTest(UnconfinedTestDispatcher()) {
        val b = FakeBackend()
        val m = b.data.month
        val t = b.txns.value.first { it.amount.cents > 0 && !it.excluded && it.categoryId != null && !it.isSplit && it.date.yearMonth == m }
        val spent = b.budgets.refresh(m).let { (it as ApiResult.Ok).value.totalSpent }
        val couch = b.goals.goals.value.value!!.first { it.name == "Couch" }
        val paid = (b.goals.payFromGoal(t.id, couch.id) as ApiResult.Ok).value
        assertEquals(spent - t.amount, (b.budgets.refresh(m) as ApiResult.Ok).value.totalSpent)
        assertEquals(couch.saved - GoalMath.paidAmount(t.amount, couch.saved), paid.goal.saved)
        assertEquals("Couch", paid.transaction.paidFromGoal?.goalName)
        b.goals.removePaidFromGoal(t.id)
        assertEquals(spent, (b.budgets.refresh(m) as ApiResult.Ok).value.totalSpent)
        assertEquals(couch.saved, b.goals.goal(couch.id)!!.saved)
        assertNull(b.txns.value.first { it.id == t.id }.paidFromGoal)
    }

    @Test fun `removing or restoring a Paid history line, or deleting the goal, updates its purchase`() = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        val store = TransactionStore()
        var changed = 0
        val repo = GoalsRepositoryImpl(testApi(server), FakeAppClock(Instant.parse("2026-11-28T21:00:00Z"), today), CacheCoordinator().apply { onDataChanged { changed++ } }, store)
        server.on("GET /v1/goals") { ok(json(listOf(goalDto(80_000)))) }
        val paidEntry = SavingsEntryDto("e7", "g1", "paid", -90_000, "2026-11-20", transactionId = "t1", createdAt = "2026-11-28T21:00:00Z")
        server.on("GET /v1/goals/g1/entries") { ok(json(SavingsEntryPage(listOf(paidEntry, entryDto("e1", 170_000)), null))) }
        repo.refresh(); repo.refreshEntries("g1")
        store.putAll(listOf(sampleTxnDto("t1", "IKEA", cents = 90_000).copy(paidFromGoal = PaidFromGoalDto("g1", "Couch", "e7", 90_000)).toDomain()))

        server.on("DELETE /v1/goals/g1/entries/e7") { ok(json(goalDto(170_000))) }
        val removed = repo.entries("g1").value.value!!.first { it.id == "e7" }
        assertIs<ApiResult.Ok<*>>(repo.removeEntry("g1", "e7"))
        assertNull(store["t1"]!!.paidFromGoal)

        server.on("POST /v1/goals/g1/entries/e7/restore") { ok(json(GoalEntryResult(goalDto(80_000), paidEntry))) }
        assertIs<ApiResult.Ok<*>>(repo.restoreEntry("g1", removed))
        assertEquals("e7", store["t1"]!!.paidFromGoal?.entryId)

        val before = changed
        server.on("DELETE /v1/goals/g1") { ok(json(Unit), HttpStatusCode.NoContent) }
        assertIs<ApiResult.Ok<*>>(repo.delete("g1"))
        assertNull(store["t1"]!!.paidFromGoal)
        assertEquals(before + 1, changed) // budgets refresh
    }
}
